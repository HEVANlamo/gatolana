package app.gatolana.mobile.solana.review

import app.gatolana.mobile.data.AssetChangeDirection
import app.gatolana.mobile.data.AssetChangeItem
import app.gatolana.mobile.data.GatolanaContract
import app.gatolana.mobile.data.MarketQualityInfo
import app.gatolana.mobile.data.SolanaCluster
import app.gatolana.mobile.data.TransactionCategory
import app.gatolana.mobile.solana.squads.BorshReader
import app.gatolana.mobile.solana.squads.SquadsConstants
import java.math.BigDecimal
import java.math.BigInteger

/**
 * Known metadata for an SPL / Token-2022 token account resolved off-chain via RPC (optional).
 */
data class TokenAccountContext(
    val accountAddress: String,
    val mint: String,
    val owner: String,
    val decimals: Int,
    val symbol: String? = null,
)

/**
 * Optional swap quote / slippage expectation decoded or supplied by caller for a swap leg.
 */
data class SwapExpectation(
    val outputMint: String,
    val minimumReceivedUi: String,
)

/**
 * Optional verified simulation delta from Squads-context RPC simulation.
 * Must remain null/empty whenever simulation was not executed in a valid Squads context.
 */
data class VerifiedSimulationDelta(
    val mint: String,
    val simulatedReceivedUi: String,
)

/**
 * Optional confirmed post-execution delta populated ONLY after on-chain confirmation.
 */
data class ConfirmedExecutionDelta(
    val mint: String,
    val confirmedReceivedUi: String,
)

/**
 * Output of [AssetChangeAnalyzer.analyze].
 */
data class AssetAnalysisResult(
    val assetChanges: List<AssetChangeItem>,
    val detectedSwapInstruction: Boolean,
    val recognizedInstructionIndices: Set<Int>,
    val referencedMints: Set<String>,
    val warnings: List<String>,
)

/**
 * Decodes SPL Token, Token-2022, System Program, and Jupiter swap instructions into
 * [AssetChangeItem] records while strictly preserving the 5 independent value measurements
 * required by Amendment v1.1 & API_CONTRACT.md:
 * 1. `requestedAmountUi`
 * 2. `minimumReceivedUi`
 * 3. `simulatedReceivedUi`
 * 4. `referenceUsdValue` (CoinGecko reference; NEVER coerced to 0.0 when missing)
 * 5. `confirmedReceivedUi`
 *
 * Also enforces Amendment v1.1 rule: NEVER compute `-100%` loss for ordinary outgoing transfers.
 */
object AssetChangeAnalyzer {
    private const val SOL_DECIMALS = 9

    // System Program instruction tags (u32 LE)
    private const val SYS_CREATE_ACCOUNT = 0L
    private const val SYS_TRANSFER = 2L
    private const val SYS_TRANSFER_WITH_SEED = 11L

    // SPL Token / Token-2022 instruction tags (u8)
    private const val SPL_TRANSFER = 3
    private const val SPL_MINT_TO = 7
    private const val SPL_BURN = 8
    private const val SPL_CLOSE_ACCOUNT = 9
    private const val SPL_TRANSFER_CHECKED = 12
    private const val SPL_MINT_TO_CHECKED = 14
    private const val SPL_BURN_CHECKED = 15
    private const val SPL_TRANSFER_FEE_EXTENSION = 26
    private const val SPL_TRANSFER_CHECKED_WITH_FEE_SUBTAG = 1

    // Jupiter v6 Anchor discriminators (verified via sha256("global:<name>"))
    private val JUP_V6_ROUTE = byteArrayOf(
        0xe5.toByte(), 0x17, 0xcb.toByte(), 0x97.toByte(), 0x7a, 0xe3.toByte(), 0xad.toByte(), 0x2a,
    )
    private val JUP_V6_SHARED_ACCOUNTS_ROUTE = byteArrayOf(
        0xc1.toByte(), 0x20, 0x9b.toByte(), 0x33, 0x41, 0xd6.toByte(), 0x9c.toByte(), 0x81.toByte(),
    )
    private val JUP_V6_EXACT_OUT_ROUTE = byteArrayOf(
        0xd0.toByte(), 0x33, 0xef.toByte(), 0x97.toByte(), 0x7b, 0x2b, 0xed.toByte(), 0x5c,
    )
    private val JUP_V6_ROUTE_WITH_TOKEN_LEDGER = byteArrayOf(
        0x96.toByte(), 0x56, 0x47, 0x74, 0xa7.toByte(), 0x5d, 0x0e, 0x68,
    )

    fun analyze(
        instructions: List<ResolvedInstruction>,
        vaultPda: String,
        cluster: SolanaCluster,
        tokenAccountsByAddress: Map<String, TokenAccountContext> = emptyMap(),
        mintDecimalsByMint: Map<String, Int> = emptyMap(),
        mintSymbolsByMint: Map<String, String> = emptyMap(),
        marketQualityByMint: Map<String, MarketQualityInfo> = emptyMap(),
        devnetDemoMints: Set<String> = emptySet(),
        swapExpectationsByMint: Map<String, SwapExpectation> = emptyMap(),
        verifiedSimulationDeltasByMint: Map<String, VerifiedSimulationDelta> = emptyMap(),
        confirmedDeltasByMint: Map<String, ConfirmedExecutionDelta> = emptyMap(),
    ): AssetAnalysisResult {
        val vaultOwnedTokenAccounts = tokenAccountsByAddress.values
            .filter { it.owner == vaultPda }
            .map { it.accountAddress }
            .toSet()

        val items = mutableListOf<AssetChangeItem>()
        val recognized = mutableSetOf<Int>()
        val referencedMints = mutableSetOf<String>()
        val warnings = mutableListOf<String>()
        var detectedSwapInstruction = false

        for (ix in instructions) {
            when (ix.programId) {
                SquadsConstants.SYSTEM_PROGRAM_ID -> {
                    val decoded = decodeSystemAssetInstruction(ix, vaultPda)
                    if (decoded != null) {
                        recognized.add(ix.index)
                        referencedMints.add(decoded.mint)
                        items.add(
                            enrichAssetItem(
                                raw = decoded,
                                cluster = cluster,
                                mintSymbolsByMint = mintSymbolsByMint,
                                marketQualityByMint = marketQualityByMint,
                                devnetDemoMints = devnetDemoMints,
                                swapExpectationsByMint = swapExpectationsByMint,
                                verifiedSimulationDeltasByMint = verifiedSimulationDeltasByMint,
                                confirmedDeltasByMint = confirmedDeltasByMint,
                            )
                        )
                    }
                }

                SquadsConstants.SPL_TOKEN_PROGRAM_ID,
                SquadsConstants.TOKEN_2022_PROGRAM_ID -> {
                    val decoded = decodeSplTokenAssetInstruction(
                        ix = ix,
                        vaultPda = vaultPda,
                        vaultOwnedTokenAccounts = vaultOwnedTokenAccounts,
                        tokenAccountsByAddress = tokenAccountsByAddress,
                        mintDecimalsByMint = mintDecimalsByMint,
                        warnings = warnings,
                    )
                    if (decoded != null) {
                        recognized.add(ix.index)
                        if (decoded.mint != UNKNOWN_MINT) {
                            referencedMints.add(decoded.mint)
                        }
                        items.add(
                            enrichAssetItem(
                                raw = decoded,
                                cluster = cluster,
                                mintSymbolsByMint = mintSymbolsByMint,
                                marketQualityByMint = marketQualityByMint,
                                devnetDemoMints = devnetDemoMints,
                                swapExpectationsByMint = swapExpectationsByMint,
                                verifiedSimulationDeltasByMint = verifiedSimulationDeltasByMint,
                                confirmedDeltasByMint = confirmedDeltasByMint,
                            )
                        )
                    }
                }

                SquadsConstants.JUPITER_V6_PROGRAM_ID,
                SquadsConstants.JUPITER_V4_PROGRAM_ID -> {
                    if (isJupiterSwapInstruction(ix)) {
                        detectedSwapInstruction = true
                        recognized.add(ix.index)
                        decodeJupiterSwapHints(
                            ix = ix,
                            vaultPda = vaultPda,
                            cluster = cluster,
                            tokenAccountsByAddress = tokenAccountsByAddress,
                            mintDecimalsByMint = mintDecimalsByMint,
                            mintSymbolsByMint = mintSymbolsByMint,
                            marketQualityByMint = marketQualityByMint,
                            devnetDemoMints = devnetDemoMints,
                            swapExpectationsByMint = swapExpectationsByMint,
                            verifiedSimulationDeltasByMint = verifiedSimulationDeltasByMint,
                            confirmedDeltasByMint = confirmedDeltasByMint,
                            outItems = items,
                            referencedMints = referencedMints,
                            warnings = warnings,
                        )
                    }
                }
            }
        }

        return AssetAnalysisResult(
            assetChanges = items,
            detectedSwapInstruction = detectedSwapInstruction,
            recognizedInstructionIndices = recognized,
            referencedMints = referencedMints,
            warnings = warnings.distinct(),
        )
    }

    /**
     * Computes a net USD value discrepancy percentage ONLY for genuine swaps where BOTH outgoing
     * and incoming sides have valid CoinGecko reference prices.
     *
     * Amendment v1.1 rule:
     * - NEVER return `-100%` for an ordinary outgoing transfer (`TRANSFER`), `PERMISSION_CHANGE`,
     *   `UNKNOWN`, or any transaction without priced both-sides swap legs.
     * - Returns `null` whenever a swap comparison is not applicable or price data is missing.
     */
    fun computeSwapValueDeltaPct(
        category: TransactionCategory,
        assetChanges: List<AssetChangeItem>,
    ): Double? {
        if (category != TransactionCategory.SWAP) return null

        val outgoing = assetChanges.filter { it.direction == AssetChangeDirection.OUTGOING }
        val incoming = assetChanges.filter { it.direction == AssetChangeDirection.INCOMING }
        if (outgoing.isEmpty() || incoming.isEmpty()) return null

        // Require every outgoing and incoming leg to have an honest reference price.
        if (outgoing.any { it.referenceUsdValue == null } || incoming.any { it.referenceUsdValue == null }) {
            return null
        }

        val totalOutUsd = outgoing.sumOf { it.referenceUsdValue!! }
        val totalInUsd = incoming.sumOf { it.referenceUsdValue!! }
        if (totalOutUsd <= 0.0) return null

        return ((totalInUsd - totalOutUsd) / totalOutUsd) * 100.0
    }

    /**
     * Formats an unsigned raw integer amount with [decimals] into a plain non-scientific string.
     */
    fun formatRawAmountUi(rawAmount: ULong, decimals: Int): String {
        val bigInt = BigInteger(rawAmount.toString())
        if (decimals <= 0) return bigInt.toString()
        val scaled = BigDecimal(bigInt).movePointLeft(decimals).stripTrailingZeros()
        return if (scaled.compareTo(BigDecimal.ZERO) == 0) "0" else scaled.toPlainString()
    }

    private data class RawAssetChange(
        val mint: String,
        val defaultSymbol: String?,
        val decimals: Int,
        val direction: AssetChangeDirection,
        val sourceAccount: String?,
        val destinationAccount: String?,
        val requestedAmountUi: String,
        val minimumReceivedUi: String? = null,
    )

    private fun decodeSystemAssetInstruction(
        ix: ResolvedInstruction,
        vaultPda: String,
    ): RawAssetChange? {
        if (ix.data.size < 4) return null
        val reader = BorshReader(ix.data)
        return when (reader.readU32()) {
            SYS_TRANSFER -> {
                if (ix.data.size < 12 || ix.accounts.size < 2) return null
                val lamports = reader.readU64()
                val from = ix.accounts[0].pubkey
                val to = ix.accounts[1].pubkey
                val direction = when {
                    from == vaultPda && to != vaultPda -> AssetChangeDirection.OUTGOING
                    to == vaultPda && from != vaultPda -> AssetChangeDirection.INCOMING
                    from == vaultPda && to == vaultPda -> AssetChangeDirection.OUTGOING
                    else -> AssetChangeDirection.UNKNOWN
                }
                RawAssetChange(
                    mint = SquadsConstants.NATIVE_SOL_MINT,
                    defaultSymbol = "SOL",
                    decimals = SOL_DECIMALS,
                    direction = direction,
                    sourceAccount = from,
                    destinationAccount = to,
                    requestedAmountUi = formatRawAmountUi(lamports, SOL_DECIMALS),
                )
            }

            SYS_TRANSFER_WITH_SEED -> {
                if (ix.data.size < 12 || ix.accounts.size < 3) return null
                val lamports = reader.readU64()
                val from = ix.accounts[0].pubkey
                val to = ix.accounts[2].pubkey
                val direction = when {
                    from == vaultPda && to != vaultPda -> AssetChangeDirection.OUTGOING
                    to == vaultPda && from != vaultPda -> AssetChangeDirection.INCOMING
                    else -> AssetChangeDirection.UNKNOWN
                }
                RawAssetChange(
                    mint = SquadsConstants.NATIVE_SOL_MINT,
                    defaultSymbol = "SOL",
                    decimals = SOL_DECIMALS,
                    direction = direction,
                    sourceAccount = from,
                    destinationAccount = to,
                    requestedAmountUi = formatRawAmountUi(lamports, SOL_DECIMALS),
                )
            }

            SYS_CREATE_ACCOUNT -> {
                if (ix.data.size < 20 || ix.accounts.size < 2) return null
                val lamports = reader.readU64()
                val from = ix.accounts[0].pubkey
                val newAccount = ix.accounts[1].pubkey
                RawAssetChange(
                    mint = SquadsConstants.NATIVE_SOL_MINT,
                    defaultSymbol = "SOL",
                    decimals = SOL_DECIMALS,
                    direction = if (from == vaultPda) AssetChangeDirection.OUTGOING else AssetChangeDirection.UNKNOWN,
                    sourceAccount = from,
                    destinationAccount = newAccount,
                    requestedAmountUi = formatRawAmountUi(lamports, SOL_DECIMALS),
                )
            }

            else -> null
        }
    }

    private fun decodeSplTokenAssetInstruction(
        ix: ResolvedInstruction,
        vaultPda: String,
        vaultOwnedTokenAccounts: Set<String>,
        tokenAccountsByAddress: Map<String, TokenAccountContext>,
        mintDecimalsByMint: Map<String, Int>,
        warnings: MutableList<String>,
    ): RawAssetChange? {
        if (ix.data.isEmpty()) return null
        val reader = BorshReader(ix.data)
        val tag = reader.readU8()

        return when (tag) {
            SPL_TRANSFER -> {
                if (ix.data.size < 9 || ix.accounts.size < 3) return null
                val amount = reader.readU64()
                val source = ix.accounts[0].pubkey
                val destination = ix.accounts[1].pubkey
                val authority = ix.accounts[2].pubkey

                val ctx = tokenAccountsByAddress[source] ?: tokenAccountsByAddress[destination]
                val mint = ctx?.mint ?: UNKNOWN_MINT
                val decimals = ctx?.decimals ?: mintDecimalsByMint[mint] ?: 0
                if (ctx == null) {
                    warnings.add(
                        "SPL Transfer on ${InstructionResolver.abbreviateAddress(source)} lacks on-chain mint/decimals context; displaying raw units."
                    )
                }
                val direction = inferTokenDirection(
                    source = source,
                    destination = destination,
                    authority = authority,
                    vaultPda = vaultPda,
                    vaultOwnedTokenAccounts = vaultOwnedTokenAccounts,
                )
                RawAssetChange(
                    mint = mint,
                    defaultSymbol = ctx?.symbol,
                    decimals = decimals,
                    direction = direction,
                    sourceAccount = source,
                    destinationAccount = destination,
                    requestedAmountUi = formatRawAmountUi(amount, decimals),
                )
            }

            SPL_TRANSFER_CHECKED -> {
                if (ix.data.size < 10 || ix.accounts.size < 4) return null
                val amount = reader.readU64()
                val decimals = reader.readU8()
                val source = ix.accounts[0].pubkey
                val mint = ix.accounts[1].pubkey
                val destination = ix.accounts[2].pubkey
                val authority = ix.accounts[3].pubkey
                val direction = inferTokenDirection(
                    source = source,
                    destination = destination,
                    authority = authority,
                    vaultPda = vaultPda,
                    vaultOwnedTokenAccounts = vaultOwnedTokenAccounts,
                )
                RawAssetChange(
                    mint = mint,
                    defaultSymbol = tokenAccountsByAddress[source]?.symbol,
                    decimals = decimals,
                    direction = direction,
                    sourceAccount = source,
                    destinationAccount = destination,
                    requestedAmountUi = formatRawAmountUi(amount, decimals),
                )
            }

            SPL_TRANSFER_FEE_EXTENSION -> {
                if (ix.data.size < 19 || ix.accounts.size < 4) return null
                val subTag = reader.readU8()
                if (subTag != SPL_TRANSFER_CHECKED_WITH_FEE_SUBTAG) return null
                val amount = reader.readU64()
                val decimals = reader.readU8()
                val feeRaw = reader.readU64()
                val source = ix.accounts[0].pubkey
                val mint = ix.accounts[1].pubkey
                val destination = ix.accounts[2].pubkey
                val authority = ix.accounts[3].pubkey
                val direction = inferTokenDirection(
                    source = source,
                    destination = destination,
                    authority = authority,
                    vaultPda = vaultPda,
                    vaultOwnedTokenAccounts = vaultOwnedTokenAccounts,
                )
                if (feeRaw > 0UL) {
                    warnings.add(
                        "Token-2022 TransferCheckedWithFee includes explicit transfer fee of ${formatRawAmountUi(feeRaw, decimals)} tokens."
                    )
                }
                RawAssetChange(
                    mint = mint,
                    defaultSymbol = tokenAccountsByAddress[source]?.symbol,
                    decimals = decimals,
                    direction = direction,
                    sourceAccount = source,
                    destinationAccount = destination,
                    requestedAmountUi = formatRawAmountUi(amount, decimals),
                )
            }

            SPL_BURN -> {
                if (ix.data.size < 9 || ix.accounts.size < 3) return null
                val amount = reader.readU64()
                val account = ix.accounts[0].pubkey
                val mint = ix.accounts[1].pubkey
                val decimals = tokenAccountsByAddress[account]?.decimals
                    ?: mintDecimalsByMint[mint]
                    ?: 0
                RawAssetChange(
                    mint = mint,
                    defaultSymbol = tokenAccountsByAddress[account]?.symbol,
                    decimals = decimals,
                    direction = AssetChangeDirection.BURN,
                    sourceAccount = account,
                    destinationAccount = null,
                    requestedAmountUi = formatRawAmountUi(amount, decimals),
                )
            }

            SPL_BURN_CHECKED -> {
                if (ix.data.size < 10 || ix.accounts.size < 3) return null
                val amount = reader.readU64()
                val decimals = reader.readU8()
                val account = ix.accounts[0].pubkey
                val mint = ix.accounts[1].pubkey
                RawAssetChange(
                    mint = mint,
                    defaultSymbol = tokenAccountsByAddress[account]?.symbol,
                    decimals = decimals,
                    direction = AssetChangeDirection.BURN,
                    sourceAccount = account,
                    destinationAccount = null,
                    requestedAmountUi = formatRawAmountUi(amount, decimals),
                )
            }

            SPL_CLOSE_ACCOUNT -> {
                if (ix.accounts.size < 3) return null
                val account = ix.accounts[0].pubkey
                val destination = ix.accounts[1].pubkey
                val ctx = tokenAccountsByAddress[account]
                val mint = ctx?.mint ?: SquadsConstants.NATIVE_SOL_MINT
                val decimals = ctx?.decimals ?: SOL_DECIMALS
                RawAssetChange(
                    mint = mint,
                    defaultSymbol = ctx?.symbol ?: if (ctx == null) "SOL" else null,
                    decimals = decimals,
                    direction = AssetChangeDirection.CLOSE_ACCOUNT,
                    sourceAccount = account,
                    destinationAccount = destination,
                    requestedAmountUi = "0",
                )
            }

            SPL_MINT_TO -> {
                if (ix.data.size < 9 || ix.accounts.size < 3) return null
                val amount = reader.readU64()
                val mint = ix.accounts[0].pubkey
                val destination = ix.accounts[1].pubkey
                val decimals = tokenAccountsByAddress[destination]?.decimals
                    ?: mintDecimalsByMint[mint]
                    ?: 0
                val direction = if (destination == vaultPda || destination in vaultOwnedTokenAccounts) {
                    AssetChangeDirection.INCOMING
                } else {
                    AssetChangeDirection.UNKNOWN
                }
                RawAssetChange(
                    mint = mint,
                    defaultSymbol = tokenAccountsByAddress[destination]?.symbol,
                    decimals = decimals,
                    direction = direction,
                    sourceAccount = null,
                    destinationAccount = destination,
                    requestedAmountUi = formatRawAmountUi(amount, decimals),
                )
            }

            SPL_MINT_TO_CHECKED -> {
                if (ix.data.size < 10 || ix.accounts.size < 3) return null
                val amount = reader.readU64()
                val decimals = reader.readU8()
                val mint = ix.accounts[0].pubkey
                val destination = ix.accounts[1].pubkey
                val direction = if (destination == vaultPda || destination in vaultOwnedTokenAccounts) {
                    AssetChangeDirection.INCOMING
                } else {
                    AssetChangeDirection.UNKNOWN
                }
                RawAssetChange(
                    mint = mint,
                    defaultSymbol = tokenAccountsByAddress[destination]?.symbol,
                    decimals = decimals,
                    direction = direction,
                    sourceAccount = null,
                    destinationAccount = destination,
                    requestedAmountUi = formatRawAmountUi(amount, decimals),
                )
            }

            else -> null
        }
    }

    private fun isJupiterSwapInstruction(ix: ResolvedInstruction): Boolean {
        if (ix.data.size < SquadsConstants.DISCRIMINATOR_LENGTH) return false
        val disc = ix.data.copyOfRange(0, SquadsConstants.DISCRIMINATOR_LENGTH)
        return disc.contentEquals(JUP_V6_ROUTE) ||
            disc.contentEquals(JUP_V6_SHARED_ACCOUNTS_ROUTE) ||
            disc.contentEquals(JUP_V6_EXACT_OUT_ROUTE) ||
            disc.contentEquals(JUP_V6_ROUTE_WITH_TOKEN_LEDGER)
    }

    /**
     * Best-effort bounded extraction of Jupiter v6 `route` / `shared_accounts_route` parameters
     * when accounts are available, keeping `minimumReceivedUi` strictly distinct from
     * `simulatedReceivedUi` and `confirmedReceivedUi`.
     */
    private fun decodeJupiterSwapHints(
        ix: ResolvedInstruction,
        vaultPda: String,
        cluster: SolanaCluster,
        tokenAccountsByAddress: Map<String, TokenAccountContext>,
        mintDecimalsByMint: Map<String, Int>,
        mintSymbolsByMint: Map<String, String>,
        marketQualityByMint: Map<String, MarketQualityInfo>,
        devnetDemoMints: Set<String>,
        swapExpectationsByMint: Map<String, SwapExpectation>,
        verifiedSimulationDeltasByMint: Map<String, VerifiedSimulationDelta>,
        confirmedDeltasByMint: Map<String, ConfirmedExecutionDelta>,
        outItems: MutableList<AssetChangeItem>,
        referencedMints: MutableSet<String>,
        warnings: MutableList<String>,
    ) {
        val disc = ix.data.copyOfRange(0, SquadsConstants.DISCRIMINATOR_LENGTH)
        // Jupiter v6 `route` accounts:
        // [0] tokenProgram, [1] userTransferAuthority, [2] userSourceTokenAccount,
        // [3] userDestinationTokenAccount, [4] destinationTokenAccount, [5] destinationMint
        if (disc.contentEquals(JUP_V6_ROUTE) && ix.accounts.size >= 6) {
            val sourceTokenAcc = ix.accounts[2].pubkey
            val destTokenAcc = ix.accounts[3].pubkey
            val destMint = ix.accounts[5].pubkey
            val sourceCtx = tokenAccountsByAddress[sourceTokenAcc]
            val destDecimals = mintDecimalsByMint[destMint]
                ?: tokenAccountsByAddress[destTokenAcc]?.decimals
                ?: 0

            // Trailing fixed fields of Jupiter v6 RouteArgs:
            // in_amount: u64 (8) + quoted_out_amount: u64 (8) + slippage_bps: u16 (2) + platform_fee_bps: u8 (1) = 19 bytes at end
            if (ix.data.size >= SquadsConstants.DISCRIMINATOR_LENGTH + 4 + 19) {
                val tailReader = BorshReader(ix.data, ix.data.size - 19)
                val inAmount = tailReader.readU64()
                val quotedOutAmount = tailReader.readU64()
                val slippageBps = tailReader.readU16()
                val minOutRaw = computeMinOutWithSlippage(quotedOutAmount, slippageBps)

                val sourceMint = sourceCtx?.mint ?: UNKNOWN_MINT
                val sourceDecimals = sourceCtx?.decimals ?: mintDecimalsByMint[sourceMint] ?: 0
                if (sourceMint != UNKNOWN_MINT) referencedMints.add(sourceMint)
                referencedMints.add(destMint)

                outItems.add(
                    enrichAssetItem(
                        raw = RawAssetChange(
                            mint = sourceMint,
                            defaultSymbol = sourceCtx?.symbol,
                            decimals = sourceDecimals,
                            direction = AssetChangeDirection.OUTGOING,
                            sourceAccount = sourceTokenAcc,
                            destinationAccount = null,
                            requestedAmountUi = formatRawAmountUi(inAmount, sourceDecimals),
                        ),
                        cluster = cluster,
                        mintSymbolsByMint = mintSymbolsByMint,
                        marketQualityByMint = marketQualityByMint,
                        devnetDemoMints = devnetDemoMints,
                        swapExpectationsByMint = swapExpectationsByMint,
                        verifiedSimulationDeltasByMint = verifiedSimulationDeltasByMint,
                        confirmedDeltasByMint = confirmedDeltasByMint,
                    )
                )
                outItems.add(
                    enrichAssetItem(
                        raw = RawAssetChange(
                            mint = destMint,
                            defaultSymbol = tokenAccountsByAddress[destTokenAcc]?.symbol,
                            decimals = destDecimals,
                            direction = AssetChangeDirection.INCOMING,
                            sourceAccount = null,
                            destinationAccount = destTokenAcc,
                            requestedAmountUi = formatRawAmountUi(quotedOutAmount, destDecimals),
                            minimumReceivedUi = formatRawAmountUi(minOutRaw, destDecimals),
                        ),
                        cluster = cluster,
                        mintSymbolsByMint = mintSymbolsByMint,
                        marketQualityByMint = marketQualityByMint,
                        devnetDemoMints = devnetDemoMints,
                        swapExpectationsByMint = swapExpectationsByMint,
                        verifiedSimulationDeltasByMint = verifiedSimulationDeltasByMint,
                        confirmedDeltasByMint = confirmedDeltasByMint,
                    )
                )
            } else {
                warnings.add("Jupiter swap instruction payload could not be fully unpacked; verify minimum output carefully.")
            }
        } else {
            warnings.add("Detected Jupiter aggregator swap (${ix.programLabel}); review route parameters and minimum received amount.")
        }
    }

    private fun computeMinOutWithSlippage(quotedOut: ULong, slippageBps: Int): ULong {
        if (slippageBps <= 0) return quotedOut
        val clampedBps = slippageBps.coerceAtMost(10_000)
        val q = BigInteger(quotedOut.toString())
        val minOut = q.multiply(BigInteger.valueOf((10_000 - clampedBps).toLong()))
            .divide(BigInteger.valueOf(10_000L))
        return minOut.toString().toULong()
    }

    private fun inferTokenDirection(
        source: String,
        destination: String,
        authority: String,
        vaultPda: String,
        vaultOwnedTokenAccounts: Set<String>,
    ): AssetChangeDirection {
        val sourceIsVault = source == vaultPda || source in vaultOwnedTokenAccounts || authority == vaultPda
        val destIsVault = destination == vaultPda || destination in vaultOwnedTokenAccounts
        return when {
            sourceIsVault && !destIsVault -> AssetChangeDirection.OUTGOING
            destIsVault && !sourceIsVault -> AssetChangeDirection.INCOMING
            sourceIsVault && destIsVault -> AssetChangeDirection.OUTGOING
            else -> AssetChangeDirection.UNKNOWN
        }
    }

    private fun enrichAssetItem(
        raw: RawAssetChange,
        cluster: SolanaCluster,
        mintSymbolsByMint: Map<String, String>,
        marketQualityByMint: Map<String, MarketQualityInfo>,
        devnetDemoMints: Set<String>,
        swapExpectationsByMint: Map<String, SwapExpectation>,
        verifiedSimulationDeltasByMint: Map<String, VerifiedSimulationDelta>,
        confirmedDeltasByMint: Map<String, ConfirmedExecutionDelta>,
    ): AssetChangeItem {
        val market = marketQualityByMint[raw.mint]
        val symbol = mintSymbolsByMint[raw.mint] ?: market?.symbol ?: raw.defaultSymbol
        val isDevnetDemoAsset = cluster == SolanaCluster.DEVNET && (
            raw.mint in devnetDemoMints ||
                (raw.mint != SquadsConstants.NATIVE_SOL_MINT && market?.referencePriceUsd == null)
            )

        val amountDouble = raw.requestedAmountUi.toDoubleOrNull()
        val refPrice = market?.referencePriceUsd
        val referenceUsdValue: Double? = if (refPrice != null && amountDouble != null && !isDevnetDemoAsset) {
            amountDouble * refPrice
        } else if (refPrice != null && amountDouble != null && raw.mint == SquadsConstants.NATIVE_SOL_MINT) {
            // Mainnet SOL price reference shown transparently alongside Devnet SOL transfers
            amountDouble * refPrice
        } else {
            null
        }

        val priceUnavailableReason: String? = if (referenceUsdValue == null) {
            GatolanaContract.PRICE_UNAVAILABLE_MESSAGE
        } else {
            null
        }

        val marketReferenceCluster: SolanaCluster? = if (referenceUsdValue != null) {
            market?.sourceCluster ?: SolanaCluster.MAINNET_BETA
        } else {
            null
        }

        val minReceived = raw.minimumReceivedUi
            ?: if (raw.direction == AssetChangeDirection.INCOMING) {
                swapExpectationsByMint[raw.mint]?.minimumReceivedUi
            } else {
                null
            }

        val simulatedReceived = if (raw.direction == AssetChangeDirection.INCOMING) {
            verifiedSimulationDeltasByMint[raw.mint]?.simulatedReceivedUi
        } else {
            null
        }

        val confirmedReceived = if (raw.direction == AssetChangeDirection.INCOMING) {
            confirmedDeltasByMint[raw.mint]?.confirmedReceivedUi
        } else {
            null
        }

        return AssetChangeItem(
            mint = raw.mint,
            symbol = symbol,
            decimals = raw.decimals,
            direction = raw.direction,
            sourceAccount = raw.sourceAccount,
            destinationAccount = raw.destinationAccount,
            requestedAmountUi = raw.requestedAmountUi,
            minimumReceivedUi = minReceived,
            simulatedReceivedUi = simulatedReceived,
            referenceUsdValue = referenceUsdValue,
            confirmedReceivedUi = confirmedReceived,
            isDevnetDemoAsset = isDevnetDemoAsset,
            marketReferenceCluster = marketReferenceCluster,
            priceUnavailableReason = priceUnavailableReason,
        )
    }

    private const val UNKNOWN_MINT = "unknown"
}

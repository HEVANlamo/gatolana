package app.gatolana.mobile.security

import app.gatolana.mobile.browser.EconomicImpactLine
import app.gatolana.mobile.browser.TokenIdentityMismatchInfo
import app.gatolana.mobile.data.AssetChangeDirection
import app.gatolana.mobile.data.AssetChangeItem
import app.gatolana.mobile.data.CoinGeckoAttribution
import app.gatolana.mobile.data.GatolanaContract
import app.gatolana.mobile.data.MarketQualityInfo
import app.gatolana.mobile.data.PermissionItem
import app.gatolana.mobile.data.RiskSeverity
import app.gatolana.mobile.data.SimulationResult
import app.gatolana.mobile.data.SolanaCluster
import app.gatolana.mobile.solana.review.ResolvedInstruction
import app.gatolana.mobile.solana.review.TokenAccountContext
import app.gatolana.mobile.solana.squads.SquadsConstants
import app.gatolana.mobile.wallet.IndependentVerificationGate
import app.gatolana.mobile.wallet.LocalSolanaPrimitives
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale
import kotlin.math.abs

enum class SkrActionKind {
    NONE,
    TRANSFER,
    DELEGATE_APPROVAL,
    AUTHORITY_CHANGE,
    TRANSFER_AND_APPROVAL,
}

data class SkrTransactionImpact(
    val actionKind: SkrActionKind,
    val isTransfer: Boolean,
    val isApprovalOrAuthority: Boolean,
    val transferDirection: AssetChangeDirection? = null,
    val transferAmountUi: String? = null,
    val transferUsdValue: Double? = null,
    val approvalKind: String? = null,
    val approvalScopeLabel: String? = null,
    val approvalExposedAmountUi: String? = null,
    val approvalExposedUsd: Double? = null,
    val isUnlimitedApproval: Boolean = false,
    val delegateOrAuthority: String? = null,
    val summaryLabel: String,
    val isPriceUnavailable: Boolean = false,
)

data class TokenBalanceContext(
    val mint: String,
    val tokenAccount: String? = null,
    val balanceRaw: ULong,
    val decimals: Int,
    val symbol: String? = null,
    val name: String? = null,
)

data class EconomicExposureDetail(
    val kind: String,
    val mint: String?,
    val tokenAccount: String?,
    val delegateOrAuthority: String?,
    val symbol: String?,
    val scopeLabel: String,
    val isUnlimited: Boolean,
    val exposedRaw: ULong?,
    val exposedUi: String?,
    val balanceExposedUsd: Double?,
    val priceUnavailable: Boolean,
)

data class TransactionEconomicImpactResult(
    val cluster: SolanaCluster,
    val sendItems: List<EconomicImpactLine>,
    val receiveItems: List<EconomicImpactLine>,
    /** Immediate net USD value change (negative for net outflow). `null` if any active leg lacks CoinGecko price. */
    val estimatedValueChangeUsd: Double?,
    /** Distinct USD balance exposed via `Approve`, `SetAuthority`, or `CloseAccount`. `null` if price missing. */
    val balanceExposedUsd: Double?,
    /** Populated only after on-chain confirmation (never guessed pre-sign). */
    val confirmedOutcomeSummary: String? = null,
    val exposureScopeLabel: String? = null,
    val exposureTokenSymbol: String? = null,
    val delegateAddress: String? = null,
    val exposureDetails: List<EconomicExposureDetail> = emptyList(),
    val primaryPoolLiquidityUsd: Double? = null,
    val priceImpactPct: Double? = null,
    val lowLiquidityWarning: Boolean = false,
    val highPriceImpactWarning: Boolean = false,
    val tokenMismatches: List<TokenIdentityMismatchInfo> = emptyList(),
    val warnings: List<String> = emptyList(),
    val isPriceUnavailable: Boolean = false,
    val attribution: CoinGeckoAttribution = CoinGeckoAttribution(),
    val skrImpact: SkrTransactionImpact? = null,
)

/**
 * Quantifies transaction economic impact at signing time using CoinGecko market data:
 * 1. `estimatedValueChangeUsd` — immediate net transfer/swap value change (never coerced to `$0.00` when unpriced)
 * 2. `balanceExposedUsd` — maximum balance put at risk by `Approve` (`min(allowance, balance) * priceUsd`),
 *    `SetAuthority`, or `CloseAccount`
 * 3. `confirmedOutcomeSummary` — strictly reserved for post-confirmation outcomes
 *
 * Also evaluates `sendUsd / poolLiquidityUsd` impact, separates official SKR transfers from SKR
 * delegate/authority approvals, and runs [FakeTokenDetector.inspect] on every referenced mint.
 */
object TransactionEconomicImpactAnalyzer {

    const val OFFICIAL_SKR_MINT = FakeTokenDetector.OFFICIAL_SKR_MINT
    const val OFFICIAL_SKR_DECIMALS = FakeTokenDetector.OFFICIAL_SKR_DECIMALS
    const val LOW_POOL_LIQUIDITY_THRESHOLD_USD = 10_000.0
    const val LOW_LIQUIDITY_IMPACT_RATIO_PCT = 5.0
    const val HIGH_PRICE_IMPACT_RATIO_PCT = 10.0

    fun analyze(
        cluster: SolanaCluster,
        assetChanges: List<AssetChangeItem> = emptyList(),
        permissionChanges: List<PermissionItem> = emptyList(),
        instructions: List<ResolvedInstruction> = emptyList(),
        marketByMint: Map<String, MarketQualityInfo> = emptyMap(),
        walletBalancesByMint: Map<String, TokenBalanceContext> = emptyMap(),
        walletBalancesByAccount: Map<String, TokenBalanceContext> = emptyMap(),
        tokenAccountsByAddress: Map<String, TokenAccountContext> = emptyMap(),
        simulationResult: SimulationResult? = null,
        confirmedOutcomeSummary: String? = null,
    ): TransactionEconomicImpactResult {
        val sendItems = ArrayList<EconomicImpactLine>()
        val receiveItems = ArrayList<EconomicImpactLine>()
        val warnings = ArrayList<String>()
        val mismatches = ArrayList<TokenIdentityMismatchInfo>()
        var missingPriceOnActiveLeg = false

        for (change in assetChanges) {
            val market = marketByMint[change.mint]
            val canonical = FakeTokenDetector.canonicalForMint(change.mint)
            val priceUsd = market?.referencePriceUsd?.takeIf { it.isFinite() && it > 0.0 }
            val qty = change.requestedAmountUi.toDoubleOrNull()
            val computedUsd = when {
                change.referenceUsdValue != null && change.referenceUsdValue.isFinite() -> change.referenceUsdValue
                priceUsd != null && qty != null && qty.isFinite() -> qty * priceUsd
                else -> null
            }
            val symbol = change.symbol?.takeIf { it.isNotBlank() }
                ?: market?.symbol?.takeIf { it.isNotBlank() }
                ?: canonical?.symbol
                ?: abbreviate(change.mint)

            FakeTokenDetector.inspect(
                mint = change.mint,
                symbol = change.symbol?.takeIf { it.isNotBlank() } ?: market?.symbol,
                name = market?.name,
                cluster = cluster,
                marketQuality = market,
            )?.let { mismatch ->
                mismatches.add(mismatch)
                warnings.add(
                    "Token identity mismatch for ${mismatch.claimedSymbol}: expected ${abbreviate(mismatch.expectedMint)}, received ${abbreviate(mismatch.receivedMint)}.",
                )
            }

            when (change.direction) {
                AssetChangeDirection.OUTGOING,
                AssetChangeDirection.BURN,
                AssetChangeDirection.CLOSE_ACCOUNT -> {
                    if (computedUsd == null && (qty ?: 0.0) > 0.0) {
                        missingPriceOnActiveLeg = true
                    }
                    sendItems.add(
                        EconomicImpactLine(
                            symbol = symbol,
                            amountUi = change.requestedAmountUi,
                            usdValue = computedUsd,
                            mint = change.mint,
                            isOutgoing = true,
                        ),
                    )
                }

                AssetChangeDirection.INCOMING -> {
                    if (computedUsd == null && (qty ?: 0.0) > 0.0) {
                        missingPriceOnActiveLeg = true
                    }
                    receiveItems.add(
                        EconomicImpactLine(
                            symbol = symbol,
                            amountUi = change.requestedAmountUi,
                            usdValue = computedUsd,
                            mint = change.mint,
                            isOutgoing = false,
                        ),
                    )
                }

                AssetChangeDirection.UNKNOWN -> {
                    if (computedUsd == null) missingPriceOnActiveLeg = true
                }
            }
        }

        // Evaluate balance exposed from decoded SPL/Token-2022 instructions first, then fallback to PermissionItems
        val exposureDetails = ArrayList<EconomicExposureDetail>()
        val coveredPermissionKeys = HashSet<String>()

        for (ix in instructions) {
            if (ix.programId != SquadsConstants.SPL_TOKEN_PROGRAM_ID &&
                ix.programId != SquadsConstants.TOKEN_2022_PROGRAM_ID
            ) {
                continue
            }
            val opcode = ix.data.firstOrNull()?.toInt()?.and(0xFF) ?: continue
            when (opcode) {
                3, 12 -> { // Transfer / TransferChecked (fallback when caller supplies raw instructions without assetChanges)
                    if (assetChanges.isEmpty()) {
                        val sourceAccount = ix.accounts.getOrNull(0)?.pubkey
                        val mintFromIx = if (opcode == 12) ix.accounts.getOrNull(1)?.pubkey else null
                        val rawAmount = if (ix.data.size >= 9) LocalSolanaPrimitives.readU64Le(ix.data, 1) else null
                        val acctCtx = sourceAccount?.let { tokenAccountsByAddress[it] }
                        val balCtx = sourceAccount?.let { walletBalancesByAccount[it] }
                            ?: (mintFromIx ?: acctCtx?.mint)?.let { walletBalancesByMint[it] }
                        val resolvedMint = mintFromIx ?: acctCtx?.mint ?: balCtx?.mint
                        if (rawAmount != null && resolvedMint != null) {
                            val market = marketByMint[resolvedMint]
                            val canonical = FakeTokenDetector.canonicalForMint(resolvedMint)
                            val decimals = balCtx?.decimals
                                ?: acctCtx?.decimals
                                ?: if (opcode == 12 && ix.data.size >= 10) (ix.data[9].toInt() and 0xFF) else null
                                ?: canonical?.decimals
                                ?: 6
                            val symbol = balCtx?.symbol?.takeIf { it.isNotBlank() }
                                ?: acctCtx?.symbol?.takeIf { it.isNotBlank() }
                                ?: market?.symbol?.takeIf { it.isNotBlank() }
                                ?: canonical?.symbol
                                ?: abbreviate(resolvedMint)
                            val priceUsd = market?.referencePriceUsd?.takeIf { it.isFinite() && it > 0.0 }
                            val computedUsd = if (priceUsd != null) computeUsd(rawAmount, decimals, priceUsd) else null
                            if (computedUsd == null && rawAmount > 0UL) {
                                missingPriceOnActiveLeg = true
                            }
                            sendItems.add(
                                EconomicImpactLine(
                                    symbol = symbol,
                                    amountUi = IndependentVerificationGate.formatUnits(rawAmount, decimals),
                                    usdValue = computedUsd,
                                    mint = resolvedMint,
                                    isOutgoing = true,
                                ),
                            )
                            if (mismatches.none { it.receivedMint == resolvedMint }) {
                                FakeTokenDetector.inspect(
                                    mint = resolvedMint,
                                    symbol = balCtx?.symbol ?: acctCtx?.symbol ?: market?.symbol,
                                    name = balCtx?.name ?: market?.name,
                                    cluster = cluster,
                                    marketQuality = market,
                                )?.let { mismatch ->
                                    mismatches.add(mismatch)
                                    warnings.add(
                                        "Token identity mismatch for ${mismatch.claimedSymbol}: expected ${abbreviate(mismatch.expectedMint)}, received ${abbreviate(mismatch.receivedMint)}.",
                                    )
                                }
                            }
                        }
                    }
                }

                4, 13 -> { // Approve / ApproveChecked
                    val tokenAccount = ix.accounts.getOrNull(0)?.pubkey
                    val mintFromIx = if (opcode == 13) ix.accounts.getOrNull(1)?.pubkey else null
                    val delegate = if (opcode == 13) ix.accounts.getOrNull(2)?.pubkey else ix.accounts.getOrNull(1)?.pubkey
                    val rawAllowance = if (ix.data.size >= 9) LocalSolanaPrimitives.readU64Le(ix.data, 1) else ULong.MAX_VALUE
                    val isUnlimited = rawAllowance == ULong.MAX_VALUE

                    val acctCtx = tokenAccount?.let { tokenAccountsByAddress[it] }
                    val balCtx = tokenAccount?.let { walletBalancesByAccount[it] }
                        ?: (mintFromIx ?: acctCtx?.mint)?.let { walletBalancesByMint[it] }

                    val resolvedMint = mintFromIx ?: acctCtx?.mint ?: balCtx?.mint
                    val market = resolvedMint?.let { marketByMint[it] }
                    val decimals = balCtx?.decimals
                        ?: acctCtx?.decimals
                        ?: if (opcode == 13 && ix.data.size >= 10) (ix.data[9].toInt() and 0xFF) else null
                        ?: resolvedMint?.let { FakeTokenDetector.canonicalForMint(it)?.decimals }
                        ?: 6
                    val symbol = balCtx?.symbol
                        ?: acctCtx?.symbol
                        ?: market?.symbol
                        ?: resolvedMint?.let { FakeTokenDetector.canonicalForMint(it)?.symbol }

                    val priceUsd = market?.referencePriceUsd?.takeIf { it.isFinite() && it > 0.0 }
                    val effectiveRaw = when {
                        balCtx != null -> minOf(rawAllowance, balCtx.balanceRaw)
                        !isUnlimited -> rawAllowance
                        else -> null
                    }
                    val exposedUsd = if (effectiveRaw != null && priceUsd != null) {
                        computeUsd(effectiveRaw, decimals, priceUsd)
                    } else {
                        null
                    }
                    if (exposedUsd == null) missingPriceOnActiveLeg = true

                    val scopeLabel = if (isUnlimited) "Unlimited" else "Delegate allowance"
                    exposureDetails.add(
                        EconomicExposureDetail(
                            kind = if (isUnlimited) "SPL_APPROVE_UNLIMITED" else "SPL_APPROVE",
                            mint = resolvedMint,
                            tokenAccount = tokenAccount,
                            delegateOrAuthority = delegate,
                            symbol = symbol,
                            scopeLabel = scopeLabel,
                            isUnlimited = isUnlimited,
                            exposedRaw = effectiveRaw,
                            exposedUi = effectiveRaw?.let { IndependentVerificationGate.formatUnits(it, decimals) },
                            balanceExposedUsd = exposedUsd,
                            priceUnavailable = priceUsd == null,
                        ),
                    )
                    coveredPermissionKeys.add("DELEGATE:${resolvedMint.orEmpty()}:${delegate.orEmpty()}")
                }

                6 -> { // SetAuthority
                    val targetAccount = ix.accounts.getOrNull(0)?.pubkey
                    val newAuthority = if (ix.data.size >= 35 && (ix.data[2].toInt() and 0xFF) == 1) {
                        runCatching { LocalSolanaPrimitives.decodePubkey32ToBase58(ix.data, 3) }.getOrNull()
                    } else {
                        null
                    }
                    val acctCtx = targetAccount?.let { tokenAccountsByAddress[it] }
                    val balCtx = targetAccount?.let { walletBalancesByAccount[it] }
                        ?: acctCtx?.mint?.let { walletBalancesByMint[it] }
                    val resolvedMint = acctCtx?.mint ?: balCtx?.mint
                    val canonical = resolvedMint?.let { FakeTokenDetector.canonicalForMint(it) }
                    val market = resolvedMint?.let { marketByMint[it] }
                    val decimals = balCtx?.decimals ?: acctCtx?.decimals ?: canonical?.decimals ?: 6
                    val symbol = balCtx?.symbol ?: acctCtx?.symbol ?: market?.symbol ?: canonical?.symbol
                    val priceUsd = market?.referencePriceUsd?.takeIf { it.isFinite() && it > 0.0 }
                    val exposedRaw = balCtx?.balanceRaw
                    val exposedUsd = if (exposedRaw != null && priceUsd != null) {
                        computeUsd(exposedRaw, decimals, priceUsd)
                    } else {
                        null
                    }
                    if (exposedUsd == null && balCtx != null) missingPriceOnActiveLeg = true

                    exposureDetails.add(
                        EconomicExposureDetail(
                            kind = "SET_AUTHORITY",
                            mint = resolvedMint,
                            tokenAccount = targetAccount,
                            delegateOrAuthority = newAuthority,
                            symbol = symbol,
                            scopeLabel = "Full account authority",
                            isUnlimited = true,
                            exposedRaw = exposedRaw,
                            exposedUi = exposedRaw?.let { IndependentVerificationGate.formatUnits(it, decimals) },
                            balanceExposedUsd = exposedUsd,
                            priceUnavailable = priceUsd == null,
                        ),
                    )
                    coveredPermissionKeys.add("SET_AUTHORITY:${resolvedMint.orEmpty()}")
                }
            }
        }

        for (perm in permissionChanges) {
            if (perm.kind == "DELEGATE_APPROVAL" || perm.kind == "SPL_APPROVE_UNLIMITED") {
                val key = "DELEGATE:${perm.mint.orEmpty()}:${perm.authorityAddress.orEmpty()}"
                if (key in coveredPermissionKeys) continue
                val balCtx = perm.mint?.let { walletBalancesByMint[it] }
                val canonical = perm.mint?.let { FakeTokenDetector.canonicalForMint(it) }
                val market = perm.mint?.let { marketByMint[it] }
                val priceUsd = market?.referencePriceUsd?.takeIf { it.isFinite() && it > 0.0 }
                val isUnlimited = perm.title.contains("Unlimited", ignoreCase = true) ||
                    perm.detail.contains("unlimited", ignoreCase = true) ||
                    perm.kind == "SPL_APPROVE_UNLIMITED"
                val decimals = balCtx?.decimals ?: canonical?.decimals ?: 6
                val exposedRaw = balCtx?.balanceRaw
                val exposedUsd = if (exposedRaw != null && priceUsd != null) {
                    computeUsd(exposedRaw, decimals, priceUsd)
                } else {
                    null
                }
                if (exposedUsd == null) missingPriceOnActiveLeg = true
                exposureDetails.add(
                    EconomicExposureDetail(
                        kind = perm.kind,
                        mint = perm.mint,
                        tokenAccount = balCtx?.tokenAccount,
                        delegateOrAuthority = perm.authorityAddress,
                        symbol = balCtx?.symbol ?: market?.symbol ?: canonical?.symbol,
                        scopeLabel = if (isUnlimited) "Unlimited" else "Delegate allowance",
                        isUnlimited = isUnlimited,
                        exposedRaw = exposedRaw,
                        exposedUi = exposedRaw?.let { IndependentVerificationGate.formatUnits(it, decimals) },
                        balanceExposedUsd = exposedUsd,
                        priceUnavailable = priceUsd == null,
                    ),
                )
            } else if (perm.kind == "SET_AUTHORITY") {
                val key = "SET_AUTHORITY:${perm.mint.orEmpty()}"
                if (key in coveredPermissionKeys) continue
                val balCtx = perm.mint?.let { walletBalancesByMint[it] }
                val canonical = perm.mint?.let { FakeTokenDetector.canonicalForMint(it) }
                val market = perm.mint?.let { marketByMint[it] }
                val priceUsd = market?.referencePriceUsd?.takeIf { it.isFinite() && it > 0.0 }
                val decimals = balCtx?.decimals ?: canonical?.decimals ?: 6
                val exposedRaw = balCtx?.balanceRaw
                val exposedUsd = if (exposedRaw != null && priceUsd != null) {
                    computeUsd(exposedRaw, decimals, priceUsd)
                } else {
                    null
                }
                if (exposedUsd == null) missingPriceOnActiveLeg = true
                exposureDetails.add(
                    EconomicExposureDetail(
                        kind = perm.kind,
                        mint = perm.mint,
                        tokenAccount = balCtx?.tokenAccount,
                        delegateOrAuthority = perm.authorityAddress,
                        symbol = balCtx?.symbol ?: market?.symbol ?: canonical?.symbol,
                        scopeLabel = "Full account authority",
                        isUnlimited = true,
                        exposedRaw = exposedRaw,
                        exposedUi = exposedRaw?.let { IndependentVerificationGate.formatUnits(it, decimals) },
                        balanceExposedUsd = exposedUsd,
                        priceUnavailable = priceUsd == null,
                    ),
                )
            }
        }

        // Check additional mints in market map, wallet balances, or token accounts for token identity spoofing
        for ((mint, market) in marketByMint) {
            if (mismatches.any { it.receivedMint == mint }) continue
            FakeTokenDetector.inspect(
                mint = mint,
                symbol = market.symbol,
                name = market.name,
                cluster = cluster,
                marketQuality = market,
            )?.let { mismatch ->
                mismatches.add(mismatch)
                warnings.add(
                    "Token identity mismatch for ${mismatch.claimedSymbol}: expected ${abbreviate(mismatch.expectedMint)}, received ${abbreviate(mismatch.receivedMint)}.",
                )
            }
        }
        val extraBalances = walletBalancesByMint.values + walletBalancesByAccount.values
        for (bal in extraBalances) {
            if (mismatches.any { it.receivedMint == bal.mint }) continue
            val market = marketByMint[bal.mint]
            FakeTokenDetector.inspect(
                mint = bal.mint,
                symbol = bal.symbol ?: market?.symbol,
                name = bal.name ?: market?.name,
                cluster = cluster,
                marketQuality = market,
            )?.let { mismatch ->
                mismatches.add(mismatch)
                warnings.add(
                    "Token identity mismatch for ${mismatch.claimedSymbol}: expected ${abbreviate(mismatch.expectedMint)}, received ${abbreviate(mismatch.receivedMint)}.",
                )
            }
        }
        for (acct in tokenAccountsByAddress.values) {
            if (mismatches.any { it.receivedMint == acct.mint }) continue
            val market = marketByMint[acct.mint]
            FakeTokenDetector.inspect(
                mint = acct.mint,
                symbol = acct.symbol ?: market?.symbol,
                name = market?.name,
                cluster = cluster,
                marketQuality = market,
            )?.let { mismatch ->
                mismatches.add(mismatch)
                warnings.add(
                    "Token identity mismatch for ${mismatch.claimedSymbol}: expected ${abbreviate(mismatch.expectedMint)}, received ${abbreviate(mismatch.receivedMint)}.",
                )
            }
        }

        val totalSendUsd = if (sendItems.isNotEmpty() && sendItems.all { it.usdValue != null }) {
            sendItems.sumOf { it.usdValue ?: 0.0 }
        } else {
            null
        }
        val totalReceiveUsd = if (receiveItems.isNotEmpty() && receiveItems.all { it.usdValue != null }) {
            receiveItems.sumOf { it.usdValue ?: 0.0 }
        } else {
            null
        }
        val estimatedValueChangeUsd = when {
            sendItems.isEmpty() && receiveItems.isEmpty() -> null
            sendItems.isNotEmpty() && totalSendUsd == null -> null
            receiveItems.isNotEmpty() && totalReceiveUsd == null -> null
            else -> (totalReceiveUsd ?: 0.0) - (totalSendUsd ?: 0.0)
        }

        val pricedExposures = exposureDetails.mapNotNull { it.balanceExposedUsd }
        val totalBalanceExposedUsd = if (pricedExposures.isNotEmpty()) pricedExposures.sum() else null

        // Pool liquidity & sendUsd / poolLiquidityUsd impact ratio
        val primaryMarket = (receiveItems.mapNotNull { it.mint } + sendItems.mapNotNull { it.mint } +
            exposureDetails.mapNotNull { it.mint })
            .distinct()
            .mapNotNull { marketByMint[it] }
            .minByOrNull { it.largestPoolLiquidityUsd ?: Double.MAX_VALUE }

        val primaryPoolLiquidityUsd = primaryMarket?.largestPoolLiquidityUsd?.takeIf { it.isFinite() && it > 0.0 }
        val activeTradeUsd = totalSendUsd ?: totalReceiveUsd
        val impactPct = if (activeTradeUsd != null && activeTradeUsd > 0.0 && primaryPoolLiquidityUsd != null) {
            (activeTradeUsd / primaryPoolLiquidityUsd) * 100.0
        } else {
            null
        }

        val lowLiquidityWarning = (primaryPoolLiquidityUsd != null && primaryPoolLiquidityUsd < LOW_POOL_LIQUIDITY_THRESHOLD_USD) ||
            (impactPct != null && impactPct >= LOW_LIQUIDITY_IMPACT_RATIO_PCT)
        val highPriceImpactWarning = impactPct != null && impactPct >= HIGH_PRICE_IMPACT_RATIO_PCT

        if (lowLiquidityWarning && primaryPoolLiquidityUsd != null) {
            warnings.add(
                "Low pool liquidity (${formatCompactUsd(primaryPoolLiquidityUsd)}) relative to transaction size.",
            )
        }
        if (highPriceImpactWarning && impactPct != null) {
            warnings.add(
                String.format(Locale.US, "High estimated liquidity impact (%.1f%% of pool depth).", impactPct),
            )
        }

        if (simulationResult != null && !simulationResult.succeeded) {
            warnings.add(
                "RPC simulation failed: ${simulationResult.errJson ?: "execution error"}",
            )
        }

        val skrImpact = buildSkrImpact(
            sendItems = sendItems,
            receiveItems = receiveItems,
            exposureDetails = exposureDetails,
            warnings = warnings,
        )

        val primaryExposure = exposureDetails.maxByOrNull { it.balanceExposedUsd ?: -1.0 }
        val firstAttribution = marketByMint.values.firstOrNull()?.attribution
            ?.let { CoinGeckoAttribution(it.text.ifBlank { GatolanaContract.COINGECKO_ATTRIBUTION_TEXT }, it.url.ifBlank { GatolanaContract.COINGECKO_ATTRIBUTION_URL }) }
            ?: CoinGeckoAttribution()

        return TransactionEconomicImpactResult(
            cluster = cluster,
            sendItems = sendItems,
            receiveItems = receiveItems,
            estimatedValueChangeUsd = estimatedValueChangeUsd,
            balanceExposedUsd = totalBalanceExposedUsd,
            confirmedOutcomeSummary = confirmedOutcomeSummary?.takeIf { it.isNotBlank() },
            exposureScopeLabel = primaryExposure?.scopeLabel,
            exposureTokenSymbol = primaryExposure?.symbol,
            delegateAddress = primaryExposure?.delegateOrAuthority,
            exposureDetails = exposureDetails,
            primaryPoolLiquidityUsd = primaryPoolLiquidityUsd,
            priceImpactPct = impactPct,
            lowLiquidityWarning = lowLiquidityWarning,
            highPriceImpactWarning = highPriceImpactWarning,
            tokenMismatches = mismatches.distinctBy { it.receivedMint },
            warnings = warnings.distinct(),
            isPriceUnavailable = missingPriceOnActiveLeg,
            attribution = firstAttribution,
            skrImpact = skrImpact,
        )
    }

    private fun buildSkrImpact(
        sendItems: List<EconomicImpactLine>,
        receiveItems: List<EconomicImpactLine>,
        exposureDetails: List<EconomicExposureDetail>,
        warnings: MutableList<String>,
    ): SkrTransactionImpact? {
        val skrSend = sendItems.filter { it.mint == OFFICIAL_SKR_MINT }
        val skrReceive = receiveItems.filter { it.mint == OFFICIAL_SKR_MINT }
        val skrExposures = exposureDetails.filter { it.mint == OFFICIAL_SKR_MINT }
        if (skrSend.isEmpty() && skrReceive.isEmpty() && skrExposures.isEmpty()) return null

        val hasTransfer = skrSend.isNotEmpty() || skrReceive.isNotEmpty()
        val hasApproval = skrExposures.isNotEmpty()

        val transferLines = if (skrSend.isNotEmpty()) skrSend else skrReceive
        val transferDirection = when {
            skrSend.isNotEmpty() -> AssetChangeDirection.OUTGOING
            skrReceive.isNotEmpty() -> AssetChangeDirection.INCOMING
            else -> null
        }
        val transferAmountUi = when {
            transferLines.isEmpty() -> null
            transferLines.size == 1 -> transferLines.single().amountUi
            else -> {
                val parsed = transferLines.mapNotNull { it.amountUi.toBigDecimalOrNull() }
                if (parsed.size == transferLines.size) {
                    parsed.fold(BigDecimal.ZERO) { acc, v -> acc.add(v) }
                        .stripTrailingZeros()
                        .toPlainString()
                } else {
                    transferLines.first().amountUi
                }
            }
        }
        val transferUsdValue = when {
            transferLines.isEmpty() -> null
            transferLines.all { it.usdValue != null } -> transferLines.sumOf { it.usdValue ?: 0.0 }
            else -> null
        }

        val primarySkrExposure = skrExposures.maxByOrNull { it.balanceExposedUsd ?: -1.0 }
        val isAuthorityChangeOnly = hasApproval && skrExposures.all { it.kind == "SET_AUTHORITY" }
        val approvalExposedUsd = when {
            skrExposures.isEmpty() -> null
            skrExposures.any { it.balanceExposedUsd == null } -> null
            else -> skrExposures.sumOf { it.balanceExposedUsd ?: 0.0 }
        }
        val isUnlimitedApproval = skrExposures.any { it.isUnlimited }

        val actionKind = when {
            hasTransfer && hasApproval -> SkrActionKind.TRANSFER_AND_APPROVAL
            hasTransfer -> SkrActionKind.TRANSFER
            isAuthorityChangeOnly -> SkrActionKind.AUTHORITY_CHANGE
            else -> SkrActionKind.DELEGATE_APPROVAL
        }

        val summaryParts = ArrayList<String>(2)
        if (hasTransfer && transferAmountUi != null) {
            val sign = if (transferDirection == AssetChangeDirection.INCOMING) "+" else "-"
            val usdText = transferUsdValue?.let(::formatReferenceUsd)
                ?: WalletExposureScanner.PRICE_UNAVAILABLE_LABEL
            summaryParts.add("SKR transfer: $sign$transferAmountUi SKR ($usdText)")
        }
        if (hasApproval && primarySkrExposure != null) {
            val usdText = approvalExposedUsd?.let(::formatReferenceUsd)
                ?: WalletExposureScanner.PRICE_UNAVAILABLE_LABEL
            val qtyText = primarySkrExposure.exposedUi
            if (primarySkrExposure.kind == "SET_AUTHORITY") {
                val label = if (qtyText != null) {
                    "SKR authority change: $qtyText SKR exposed ($usdText)"
                } else {
                    "SKR authority change: full account authority ($usdText)"
                }
                summaryParts.add(label)
                warnings.add(
                    "SKR account authority change (not a transfer): transfers full control of ${qtyText?.let { "$it SKR" } ?: "your SKR account"} ($usdText).",
                )
            } else {
                val scopeTag = if (isUnlimitedApproval) " (Unlimited)" else ""
                val label = if (qtyText != null) {
                    "SKR delegate approval$scopeTag: $qtyText SKR exposed ($usdText)"
                } else {
                    "SKR delegate approval$scopeTag: balance exposure ($usdText)"
                }
                summaryParts.add(label)
                val exposurePhrase = if (qtyText != null) "up to $qtyText SKR ($usdText)" else "your SKR balance ($usdText)"
                val warningMsg = if (isUnlimitedApproval) {
                    "SKR spender approval (not a transfer): delegate can move $exposurePhrase without another signature."
                } else {
                    "SKR spender approval (not a transfer): delegate can move $exposurePhrase."
                }
                warnings.add(warningMsg)
            }
        }

        val priceUnavailable = (hasTransfer && transferUsdValue == null) ||
            (hasApproval && (approvalExposedUsd == null || skrExposures.any { it.priceUnavailable }))

        return SkrTransactionImpact(
            actionKind = actionKind,
            isTransfer = hasTransfer,
            isApprovalOrAuthority = hasApproval,
            transferDirection = transferDirection,
            transferAmountUi = transferAmountUi,
            transferUsdValue = transferUsdValue,
            approvalKind = primarySkrExposure?.kind,
            approvalScopeLabel = primarySkrExposure?.scopeLabel,
            approvalExposedAmountUi = primarySkrExposure?.exposedUi,
            approvalExposedUsd = approvalExposedUsd,
            isUnlimitedApproval = isUnlimitedApproval,
            delegateOrAuthority = primarySkrExposure?.delegateOrAuthority,
            summaryLabel = summaryParts.joinToString(" · "),
            isPriceUnavailable = priceUnavailable,
        )
    }

    private fun formatReferenceUsd(usd: Double): String {
        val absVal = abs(usd)
        return when {
            absVal >= 1_000.0 -> String.format(Locale.US, "$%,.2f", usd)
            absVal >= 0.01 -> String.format(Locale.US, "$%.2f", usd)
            absVal >= 0.0001 -> String.format(Locale.US, "$%.4f", usd)
            else -> String.format(Locale.US, "$%.6f", usd)
        }
    }

    private fun computeUsd(rawAmount: ULong, decimals: Int, priceUsd: Double): Double? {
        if (!priceUsd.isFinite() || priceUsd <= 0.0) return null
        if (rawAmount == 0UL) return 0.0
        val ui = BigDecimal(rawAmount.toString()).movePointLeft(decimals.coerceIn(0, 18))
        return ui.multiply(BigDecimal.valueOf(priceUsd))
            .setScale(6, RoundingMode.HALF_UP)
            .toDouble()
    }

    private fun abbreviate(address: String): String =
        if (address.length > 12) "${address.take(4)}...${address.takeLast(4)}" else address

    private fun formatCompactUsd(usd: Double): String = when {
        usd >= 1_000_000.0 -> String.format(Locale.US, "$%.2fM", usd / 1_000_000.0)
        usd >= 1_000.0 -> String.format(Locale.US, "$%.1fK", usd / 1_000.0)
        else -> String.format(Locale.US, "$%.2f", usd)
    }
}

private fun LocalSolanaPrimitives.decodePubkey32ToBase58(data: ByteArray, offset: Int): String {
    require(offset + 32 <= data.size) { "Pubkey slice out of bounds" }
    return com.funkatronics.encoders.Base58.encodeToString(data.copyOfRange(offset, offset + 32))
}

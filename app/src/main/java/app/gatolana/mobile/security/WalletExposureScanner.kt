package app.gatolana.mobile.security

import app.gatolana.mobile.data.ApiResult
import app.gatolana.mobile.data.CoinGeckoAttribution
import app.gatolana.mobile.data.GatolanaContract
import app.gatolana.mobile.data.MarketQualityInfo
import app.gatolana.mobile.data.PermissionItem
import app.gatolana.mobile.data.ProxyApiClient
import app.gatolana.mobile.data.RiskSeverity
import app.gatolana.mobile.data.SeekerVerifyResponse
import app.gatolana.mobile.data.SgtVerificationStatus
import app.gatolana.mobile.data.SolanaAccountInfo
import app.gatolana.mobile.data.SolanaCluster
import app.gatolana.mobile.data.SolanaRpcClient
import app.gatolana.mobile.solana.squads.BorshReader
import app.gatolana.mobile.solana.token2022.Token2022Extension
import app.gatolana.mobile.solana.token2022.Token2022Inspector
import app.gatolana.mobile.wallet.IndependentVerificationGate
import app.gatolana.mobile.wallet.LocalSolanaPrimitives
import java.math.BigDecimal
import java.math.BigInteger

enum class ExposureKind {
    SPL_DELEGATE,
    PERMANENT_DELEGATE,
}

data class DecodedSplTokenAccount(
    val tokenAccountAddress: String,
    val tokenProgramId: String,
    val mint: String,
    val owner: String,
    val amount: ULong,
    val delegateOption: Long,
    val delegate: String?,
    val state: Int,
    val isNativeOption: Long,
    val isNativeReserve: ULong,
    val delegatedAmount: ULong,
    val closeAuthorityOption: Long,
    val closeAuthority: String?,
) {
    val isToken2022: Boolean
        get() = tokenProgramId == SolanaRpcClient.TOKEN_2022_PROGRAM_ID

    val isFrozen: Boolean
        get() = state == WalletExposureScanner.ACCOUNT_STATE_FROZEN

    val hasDelegate: Boolean
        get() = delegateOption == 1L && !delegate.isNullOrBlank()

    val hasActiveDelegate: Boolean
        get() = hasDelegate && delegatedAmount > 0UL

    val isUnlimitedDelegation: Boolean
        get() = hasActiveDelegate && delegatedAmount == ULong.MAX_VALUE

    val exposedRawAmount: ULong
        get() = if (!hasActiveDelegate) 0UL else minOf(delegatedAmount, amount)
}

data class WalletExposureItem(
    val tokenAccountAddress: String,
    val owner: String,
    val tokenProgramId: String,
    val mint: String,
    val symbol: String?,
    val name: String?,
    val decimals: Int,
    val kind: ExposureKind,
    val delegateAddress: String?,
    val balanceRaw: ULong,
    val balanceUi: String,
    val delegatedRawAmount: ULong,
    val exposedRawAmount: ULong,
    val exposedAmountUi: String,
    val priceUsd: Double?,
    val balanceUsd: Double?,
    val balanceExposedUsd: Double?,
    val isUnlimitedDelegation: Boolean,
    val canRevoke: Boolean,
    val severity: RiskSeverity,
    val isPriceUnavailable: Boolean,
    val priceUnavailableReason: String?,
    val existingMintPermissions: List<PermissionItem> = emptyList(),
    val isToken2022: Boolean,
) {
    val isOfficialSkr: Boolean
        get() = mint == WalletExposureScanner.OFFICIAL_SKR_MINT
}

data class WalletTokenHolding(
    val tokenAccountAddress: String,
    val owner: String,
    val tokenProgramId: String,
    val mint: String,
    val symbol: String,
    val name: String?,
    val decimals: Int,
    val balanceRaw: ULong,
    val balanceUi: String,
    val priceUsd: Double?,
    val balanceUsd: Double?,
    val balanceExposedUsd: Double?,
    val delegateAddress: String?,
    val delegatedAmountUi: String?,
    val isUnlimitedDelegate: Boolean,
    val hasPermanentDelegate: Boolean,
    val permanentDelegateAddress: String?,
    val isToken2022: Boolean,
    val canRevoke: Boolean,
    val isPriceUnavailable: Boolean,
) {
    val isOfficialSkr: Boolean
        get() = mint == WalletExposureScanner.OFFICIAL_SKR_MINT
}

data class WalletExposureSummary(
    val cluster: SolanaCluster,
    val owner: String,
    val solLamports: Long,
    val solBalanceUi: String,
    val solUsd: Double?,
    val portfolioUsd: Double?,
    val balanceExposedUsd: Double?,
    val activeDelegateCount: Int,
    val splDelegateCount: Int,
    val permanentDelegateCount: Int,
    val revocableDelegateCount: Int,
    val priceUnavailableCount: Int,
    val holdings: List<WalletTokenHolding>,
    val exposedItems: List<WalletExposureItem>,
    val attribution: CoinGeckoAttribution,
    val dataTier: String? = null,
    val skrHolding: WalletTokenHolding? = holdings.firstOrNull { it.mint == WalletExposureScanner.OFFICIAL_SKR_MINT },
    val skrBalanceUi: String? = skrHolding?.balanceUi,
    val skrUsdValue: Double? = skrHolding?.balanceUsd,
    val skrExposedUsd: Double? = when {
        skrHolding == null -> null
        !skrHolding.delegateAddress.isNullOrBlank() || skrHolding.hasPermanentDelegate -> skrHolding.balanceExposedUsd
        else -> 0.0
    },
    val skrHasActiveDelegate: Boolean = skrHolding?.let {
        !it.delegateAddress.isNullOrBlank() || it.hasPermanentDelegate
    } ?: false,
)

/**
 * Scans a wallet's SPL Token and Token-2022 accounts (`getTokenAccountsByOwner`),
 * decodes the 165-byte SPL Token Account layout, inspects mints via [Token2022Inspector]
 * for Token-2022 `PermanentDelegate` authorities, and values portfolio and exposed
 * balances with CoinGecko reference prices without ever collapsing missing prices to `$0.00`.
 */
class WalletExposureScanner(
    private val rpcClient: SolanaRpcClient,
    private val proxyApiClient: ProxyApiClient,
) {

    companion object {
        const val SPL_TOKEN_ACCOUNT_MIN_SIZE = 165
        const val ACCOUNT_STATE_UNINITIALIZED = 0
        const val ACCOUNT_STATE_INITIALIZED = 1
        const val ACCOUNT_STATE_FROZEN = 2
        const val PRICE_UNAVAILABLE_LABEL = "Price unavailable"
        const val OFFICIAL_SKR_MINT = FakeTokenDetector.OFFICIAL_SKR_MINT
        const val OFFICIAL_SKR_DECIMALS = FakeTokenDetector.OFFICIAL_SKR_DECIMALS
        const val OFFICIAL_SGT_GROUP_ADDRESS = FakeTokenDetector.OFFICIAL_SGT_GROUP_ADDRESS
        const val HARDWARE_ORIGIN_LABEL = "Not verifiable via RPC"

        /**
         * Resolves the 4-state Seeker Genesis Token (SGT) verification status honestly against
         * [OFFICIAL_SGT_GROUP_ADDRESS]. Never marks unverified, mismatched-group, or missing-mint
         * payloads as [SgtVerificationStatus.VERIFIED].
         */
        fun resolveSgtVerificationStatus(
            verification: SeekerVerifyResponse?,
            mainnetDataUnavailable: Boolean = false,
            hasVerificationError: Boolean = false,
        ): SgtVerificationStatus = when {
            mainnetDataUnavailable -> SgtVerificationStatus.MAINNET_DATA_UNAVAILABLE
            hasVerificationError -> SgtVerificationStatus.UNABLE_TO_VERIFY
            verification == null || !verification.ok -> SgtVerificationStatus.UNABLE_TO_VERIFY
            verification.sgtGroupAddress.trim() != OFFICIAL_SGT_GROUP_ADDRESS -> SgtVerificationStatus.UNABLE_TO_VERIFY
            verification.ownsValidSgt && !verification.sgtMint.isNullOrBlank() -> SgtVerificationStatus.VERIFIED
            verification.ownsValidSgt -> SgtVerificationStatus.UNABLE_TO_VERIFY
            else -> SgtVerificationStatus.NO_SGT_FOUND
        }

        fun sgtStatusDisplayLabel(status: SgtVerificationStatus): String = when (status) {
            SgtVerificationStatus.VERIFIED -> "Verified"
            SgtVerificationStatus.NO_SGT_FOUND -> "No SGT found"
            SgtVerificationStatus.UNABLE_TO_VERIFY -> "Unable to verify"
            SgtVerificationStatus.MAINNET_DATA_UNAVAILABLE -> "Mainnet data unavailable"
        }

        /**
         * Decodes the 165-byte SPL Token / Token-2022 Token Account layout:
         * - `0..32`: mint (Pubkey)
         * - `32..64`: owner (Pubkey)
         * - `64..72`: amount (u64 LE)
         * - `72..76`: delegateOption (COption tag u32 LE)
         * - `76..108`: delegate (Pubkey)
         * - `108`: state (u8)
         * - `109..113`: isNativeOption (COption tag u32 LE)
         * - `113..121`: isNative (u64 LE)
         * - `121..129`: delegatedAmount (u64 LE)
         * - `129..133`: closeAuthorityOption (COption tag u32 LE)
         * - `133..165`: closeAuthority (Pubkey)
         */
        fun decodeTokenAccount(
            tokenAccountAddress: String,
            tokenProgramId: String,
            data: ByteArray,
        ): DecodedSplTokenAccount {
            require(data.size >= SPL_TOKEN_ACCOUNT_MIN_SIZE) {
                "SPL Token account data too short (${data.size} bytes, minimum $SPL_TOKEN_ACCOUNT_MIN_SIZE)"
            }
            val reader = BorshReader(data, 0)
            val mint = reader.readPubkey()
            val owner = reader.readPubkey()
            val amount = reader.readU64()
            val delegateOption = reader.readU32()
            val rawDelegate = reader.readPubkey()
            val state = reader.readU8()
            val isNativeOption = reader.readU32()
            val isNativeReserve = reader.readU64()
            val rawDelegatedAmount = reader.readU64()
            val closeAuthorityOption = reader.readU32()
            val rawCloseAuthority = reader.readPubkey()

            val hasDelegate = delegateOption == 1L
            return DecodedSplTokenAccount(
                tokenAccountAddress = tokenAccountAddress,
                tokenProgramId = tokenProgramId,
                mint = mint,
                owner = owner,
                amount = amount,
                delegateOption = delegateOption,
                delegate = if (hasDelegate) rawDelegate else null,
                state = state,
                isNativeOption = isNativeOption,
                isNativeReserve = isNativeReserve,
                delegatedAmount = if (hasDelegate) rawDelegatedAmount else 0UL,
                closeAuthorityOption = closeAuthorityOption,
                closeAuthority = if (closeAuthorityOption == 1L) rawCloseAuthority else null,
            )
        }

        /**
         * Computes `min(delegatedAmount, balance) * priceUsd` safely for unsigned `u64::MAX`
         * values without signed-Long overflow. Returns `null` when [priceUsd] is unavailable.
         */
        fun computeBalanceExposedUsd(
            delegatedAmount: ULong,
            balance: ULong,
            decimals: Int,
            priceUsd: Double?,
        ): Double? {
            if (priceUsd == null || !priceUsd.isFinite() || priceUsd <= 0.0) return null
            val exposedRaw = minOf(delegatedAmount, balance)
            if (exposedRaw == 0UL) return 0.0
            val ui = BigDecimal(exposedRaw.toString()).movePointLeft(decimals.coerceIn(0, 18))
            return ui.multiply(BigDecimal.valueOf(priceUsd)).toDouble()
        }

        private fun computeAmountUsd(
            rawAmount: ULong,
            decimals: Int,
            priceUsd: Double?,
        ): Double? {
            if (priceUsd == null || !priceUsd.isFinite() || priceUsd <= 0.0) return null
            if (rawAmount == 0UL) return 0.0
            val ui = BigDecimal(rawAmount.toString()).movePointLeft(decimals.coerceIn(0, 18))
            return ui.multiply(BigDecimal.valueOf(priceUsd)).toDouble()
        }

        private fun formatBigIntegerUnits(rawAmount: BigInteger, decimals: Int): String {
            if (rawAmount == BigInteger.ZERO) return "0"
            if (decimals <= 0) return rawAmount.toString()
            return BigDecimal(rawAmount)
                .movePointLeft(decimals.coerceIn(0, 18))
                .stripTrailingZeros()
                .toPlainString()
        }
    }

    suspend fun scanWallet(
        cluster: SolanaCluster,
        owner: String,
    ): WalletExposureSummary {
        val cleanOwner = owner.trim()
        val solLamports = runCatching {
            rpcClient.getBalanceLamports(cluster, cleanOwner)
        }.getOrDefault(0L).coerceAtLeast(0L)

        val rawTokenAccounts = rpcClient.getAllOwnerTokenAccounts(cluster, cleanOwner)
        val decodedAccounts = rawTokenAccounts.mapNotNull { account ->
            if (account.data.size < SPL_TOKEN_ACCOUNT_MIN_SIZE) return@mapNotNull null
            runCatching {
                decodeTokenAccount(
                    tokenAccountAddress = account.address,
                    tokenProgramId = account.owner,
                    data = account.data,
                )
            }.getOrNull()
        }

        val distinctMints = decodedAccounts.map { it.mint }.distinct()
        val mintAccountsByMint = HashMap<String, SolanaAccountInfo>()
        for (chunk in distinctMints.chunked(100)) {
            val fetched = runCatching { rpcClient.getMultipleAccounts(cluster, chunk) }.getOrNull().orEmpty()
            chunk.forEachIndexed { idx, mint ->
                fetched.getOrNull(idx)?.let { mintAccountsByMint[mint] = it }
            }
        }

        val inspectedMints = HashMap<String, InspectedMintInfo>()
        for (mint in distinctMints) {
            val account = mintAccountsByMint[mint]
            if (account != null && account.data.size >= 82) {
                val parsed = runCatching { Token2022Inspector.inspectMint(account.data) }.getOrNull()
                if (parsed != null) {
                    val permDelegate = parsed.extensions
                        .filterIsInstance<Token2022Extension.PermanentDelegate>()
                        .firstOrNull()
                        ?.delegate
                    inspectedMints[mint] = InspectedMintInfo(
                        decimals = parsed.decimals,
                        permanentDelegate = permDelegate,
                        existingPermissions = parsed.toExistingPermissionItems(mint),
                    )
                }
            }
        }

        val marketByMint = HashMap<String, MarketQualityInfo>()
        var dataTier: String? = null
        var attribution = CoinGeckoAttribution()
        val mintsToPrice = (listOf(LocalSolanaPrimitives.WRAPPED_SOL_MINT) + distinctMints).distinct()
        for (chunk in mintsToPrice.chunked(ProxyApiClient.MAX_MARKET_BATCH_SIZE)) {
            val res = proxyApiClient.getMarketTokens(chunk)
            if (res is ApiResult.Success) {
                marketByMint.putAll(res.data.tokens)
                dataTier = res.data.tier
                attribution = CoinGeckoAttribution(
                    text = res.data.attribution.text.ifBlank { GatolanaContract.COINGECKO_ATTRIBUTION_TEXT },
                    url = res.data.attribution.url.ifBlank { GatolanaContract.COINGECKO_ATTRIBUTION_URL },
                )
            }
        }

        val solPrice = marketByMint[LocalSolanaPrimitives.WRAPPED_SOL_MINT]
            ?.referencePriceUsd
            ?.takeIf { it.isFinite() && it > 0.0 }
        val solBalanceUi = IndependentVerificationGate.formatUnits(solLamports.toULong(), 9)
        val solUsd = if (solLamports > 0L) {
            computeAmountUsd(solLamports.toULong(), 9, solPrice)
        } else {
            null
        }

        var portfolioSum = 0.0
        var hasAnyPricedHolding = false
        if (solUsd != null) {
            portfolioSum += solUsd
            hasAnyPricedHolding = true
        }

        var exposedSum = 0.0
        var hasAnyPricedExposure = false
        var splDelegateCount = 0
        var permanentDelegateCount = 0
        var priceUnavailableCount = 0

        val holdings = ArrayList<WalletTokenHolding>(decodedAccounts.size)
        val exposedItems = ArrayList<WalletExposureItem>()

        for (acc in decodedAccounts) {
            val mintMeta = inspectedMints[acc.mint]
            val canonical = FakeTokenDetector.canonicalForMint(acc.mint)
            val decimals = mintMeta?.decimals ?: canonical?.decimals ?: 6
            val market = marketByMint[acc.mint]
            val priceUsd = market?.referencePriceUsd?.takeIf { it.isFinite() && it > 0.0 }
            val resolvedItemSymbol = market?.symbol?.takeIf { it.isNotBlank() }
                ?: canonical?.symbol
            val symbol = resolvedItemSymbol ?: acc.mint.take(6)
            val name = market?.name?.takeIf { it.isNotBlank() }
                ?: canonical?.name
            val balanceUi = IndependentVerificationGate.formatUnits(acc.amount, decimals)
            val balanceUsd = computeAmountUsd(acc.amount, decimals, priceUsd)

            if (acc.amount > 0UL && balanceUsd != null) {
                portfolioSum += balanceUsd
                hasAnyPricedHolding = true
            }

            val hasSplDelegate = acc.hasActiveDelegate
            val permDelegate = mintMeta?.permanentDelegate?.takeIf { it.isNotBlank() }
            val hasPermDelegate = permDelegate != null
            val existingPerms = mintMeta?.existingPermissions ?: emptyList()

            val splExposedUsd = if (hasSplDelegate) {
                computeBalanceExposedUsd(
                    delegatedAmount = acc.delegatedAmount,
                    balance = acc.amount,
                    decimals = decimals,
                    priceUsd = priceUsd,
                )
            } else {
                null
            }
            val permExposedUsd = if (hasPermDelegate) {
                computeBalanceExposedUsd(
                    delegatedAmount = acc.amount,
                    balance = acc.amount,
                    decimals = decimals,
                    priceUsd = priceUsd,
                )
            } else {
                null
            }

            if (hasSplDelegate) {
                splDelegateCount++
                val isPriceUnavailable = priceUsd == null
                if (isPriceUnavailable) priceUnavailableCount++
                val severity = if (acc.isUnlimitedDelegation || (splExposedUsd ?: 0.0) >= 1_000.0) {
                    RiskSeverity.CRITICAL
                } else {
                    RiskSeverity.HIGH
                }
                exposedItems.add(
                    WalletExposureItem(
                        tokenAccountAddress = acc.tokenAccountAddress,
                        owner = acc.owner,
                        tokenProgramId = acc.tokenProgramId,
                        mint = acc.mint,
                        symbol = resolvedItemSymbol,
                        name = name,
                        decimals = decimals,
                        kind = ExposureKind.SPL_DELEGATE,
                        delegateAddress = acc.delegate,
                        balanceRaw = acc.amount,
                        balanceUi = balanceUi,
                        delegatedRawAmount = acc.delegatedAmount,
                        exposedRawAmount = acc.exposedRawAmount,
                        exposedAmountUi = IndependentVerificationGate.formatUnits(acc.exposedRawAmount, decimals),
                        priceUsd = priceUsd,
                        balanceUsd = balanceUsd,
                        balanceExposedUsd = splExposedUsd,
                        isUnlimitedDelegation = acc.isUnlimitedDelegation,
                        canRevoke = true,
                        severity = severity,
                        isPriceUnavailable = isPriceUnavailable,
                        priceUnavailableReason = if (isPriceUnavailable) PRICE_UNAVAILABLE_LABEL else null,
                        existingMintPermissions = existingPerms,
                        isToken2022 = acc.isToken2022,
                    ),
                )
            }

            if (hasPermDelegate) {
                permanentDelegateCount++
                val isPriceUnavailable = priceUsd == null
                if (isPriceUnavailable && !hasSplDelegate) {
                    priceUnavailableCount++
                }
                exposedItems.add(
                    WalletExposureItem(
                        tokenAccountAddress = acc.tokenAccountAddress,
                        owner = acc.owner,
                        tokenProgramId = acc.tokenProgramId,
                        mint = acc.mint,
                        symbol = resolvedItemSymbol,
                        name = name,
                        decimals = decimals,
                        kind = ExposureKind.PERMANENT_DELEGATE,
                        delegateAddress = permDelegate,
                        balanceRaw = acc.amount,
                        balanceUi = balanceUi,
                        delegatedRawAmount = acc.amount,
                        exposedRawAmount = acc.amount,
                        exposedAmountUi = balanceUi,
                        priceUsd = priceUsd,
                        balanceUsd = balanceUsd,
                        balanceExposedUsd = permExposedUsd,
                        isUnlimitedDelegation = true,
                        canRevoke = false,
                        severity = RiskSeverity.CRITICAL,
                        isPriceUnavailable = isPriceUnavailable,
                        priceUnavailableReason = if (isPriceUnavailable) PRICE_UNAVAILABLE_LABEL else null,
                        existingMintPermissions = existingPerms,
                        isToken2022 = acc.isToken2022,
                    ),
                )
            }

            // Never double-count the same token account when both SPL delegate and PermanentDelegate exist.
            val accountExposedUsd = listOfNotNull(splExposedUsd, permExposedUsd).maxOrNull()
            if (accountExposedUsd != null) {
                exposedSum += accountExposedUsd
                hasAnyPricedExposure = true
            }

            val delegatedAmountUi = when {
                !hasSplDelegate -> null
                acc.isUnlimitedDelegation -> "Unlimited"
                else -> IndependentVerificationGate.formatUnits(acc.delegatedAmount, decimals)
            }

            holdings.add(
                WalletTokenHolding(
                    tokenAccountAddress = acc.tokenAccountAddress,
                    owner = acc.owner,
                    tokenProgramId = acc.tokenProgramId,
                    mint = acc.mint,
                    symbol = symbol,
                    name = name,
                    decimals = decimals,
                    balanceRaw = acc.amount,
                    balanceUi = balanceUi,
                    priceUsd = priceUsd,
                    balanceUsd = balanceUsd,
                    balanceExposedUsd = accountExposedUsd,
                    delegateAddress = acc.delegate.takeIf { hasSplDelegate },
                    delegatedAmountUi = delegatedAmountUi,
                    isUnlimitedDelegate = acc.isUnlimitedDelegation,
                    hasPermanentDelegate = hasPermDelegate,
                    permanentDelegateAddress = permDelegate,
                    isToken2022 = acc.isToken2022,
                    canRevoke = hasSplDelegate,
                    isPriceUnavailable = priceUsd == null,
                ),
            )
        }

        val sortedExposed = exposedItems.sortedWith(
            compareByDescending<WalletExposureItem> { it.balanceExposedUsd ?: -1.0 }
                .thenByDescending { it.severity.ordinal }
                .thenByDescending { it.canRevoke },
        )

        val sortedHoldings = holdings.sortedWith(
            compareByDescending<WalletTokenHolding> { it.delegateAddress != null }
                .thenByDescending { it.hasPermanentDelegate }
                .thenByDescending { it.balanceExposedUsd ?: -1.0 }
                .thenByDescending { it.balanceUsd ?: -1.0 },
        )

        val skrHoldings = sortedHoldings.filter { it.mint == OFFICIAL_SKR_MINT }
        val primarySkrHolding = skrHoldings.firstOrNull()
        val skrHasActiveDelegate = skrHoldings.any { !it.delegateAddress.isNullOrBlank() || it.hasPermanentDelegate }
        val skrBalanceUi = when {
            skrHoldings.isEmpty() -> null
            skrHoldings.size == 1 -> primarySkrHolding?.balanceUi
            else -> {
                val totalSkrRaw = skrHoldings.fold(BigInteger.ZERO) { accRaw, holding ->
                    accRaw.add(BigInteger(holding.balanceRaw.toString()))
                }
                formatBigIntegerUnits(totalSkrRaw, primarySkrHolding?.decimals ?: OFFICIAL_SKR_DECIMALS)
            }
        }
        val skrUsdValue = when {
            skrHoldings.isEmpty() -> null
            skrHoldings.size == 1 -> primarySkrHolding?.balanceUsd
            skrHoldings.any { it.balanceRaw > 0UL && it.balanceUsd == null } -> null
            else -> skrHoldings.mapNotNull { it.balanceUsd }.takeIf { it.isNotEmpty() }?.sum()
        }
        val delegatedSkrHoldings = skrHoldings.filter { !it.delegateAddress.isNullOrBlank() || it.hasPermanentDelegate }
        val skrExposedUsd = when {
            skrHoldings.isEmpty() -> null
            !skrHasActiveDelegate -> 0.0
            delegatedSkrHoldings.any { it.balanceExposedUsd == null } -> null
            else -> delegatedSkrHoldings.sumOf { it.balanceExposedUsd ?: 0.0 }
        }

        val totalActiveDelegates = splDelegateCount + permanentDelegateCount
        return WalletExposureSummary(
            cluster = cluster,
            owner = cleanOwner,
            solLamports = solLamports,
            solBalanceUi = solBalanceUi,
            solUsd = solUsd,
            portfolioUsd = if (hasAnyPricedHolding) portfolioSum else null,
            balanceExposedUsd = when {
                totalActiveDelegates == 0 -> 0.0
                hasAnyPricedExposure -> exposedSum
                else -> null
            },
            activeDelegateCount = totalActiveDelegates,
            splDelegateCount = splDelegateCount,
            permanentDelegateCount = permanentDelegateCount,
            revocableDelegateCount = splDelegateCount,
            priceUnavailableCount = priceUnavailableCount,
            holdings = sortedHoldings,
            exposedItems = sortedExposed,
            attribution = attribution,
            dataTier = dataTier,
            skrHolding = primarySkrHolding,
            skrBalanceUi = skrBalanceUi,
            skrUsdValue = skrUsdValue,
            skrExposedUsd = skrExposedUsd,
            skrHasActiveDelegate = skrHasActiveDelegate,
        )
    }

    private data class InspectedMintInfo(
        val decimals: Int,
        val permanentDelegate: String?,
        val existingPermissions: List<PermissionItem>,
    )
}

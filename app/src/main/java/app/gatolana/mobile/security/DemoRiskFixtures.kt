package app.gatolana.mobile.security

import app.gatolana.mobile.browser.AddressPoisoningInfo
import app.gatolana.mobile.browser.ConnectReviewInfo
import app.gatolana.mobile.browser.DomainRiskLabel
import app.gatolana.mobile.browser.EconomicImpactLine
import app.gatolana.mobile.browser.MessageReviewInfo
import app.gatolana.mobile.browser.SuspiciousWebsiteInfo
import app.gatolana.mobile.browser.TransactionImpactInfo
import app.gatolana.mobile.data.AssetChangeDirection
import app.gatolana.mobile.data.AssetChangeItem
import app.gatolana.mobile.data.CoinGeckoAttribution
import app.gatolana.mobile.data.MarketQualityInfo
import app.gatolana.mobile.data.PermissionItem
import app.gatolana.mobile.data.PermissionScope
import app.gatolana.mobile.data.RiskSeverity
import app.gatolana.mobile.data.SolanaCluster
import app.gatolana.mobile.solana.review.InstructionResolver
import app.gatolana.mobile.solana.review.PermissionAnalyzer
import app.gatolana.mobile.solana.review.ResolvedAccountKey
import app.gatolana.mobile.solana.review.TokenAccountContext
import app.gatolana.mobile.solana.squads.SquadsCompiledInstruction
import app.gatolana.mobile.solana.squads.SquadsConstants
import app.gatolana.mobile.solana.wire.LegacyMessageDecoder
import app.gatolana.mobile.wallet.LocalSolanaPrimitives
import java.util.Locale

/**
 * Centralized P0.4 read-only risk demo fixtures (`simulationOnly = true`).
 * None of these fixtures ever reach `SeekerWalletManager` or MWA 2.0.
 */
object DemoRiskFixtures {

    const val CANONICAL_USDC_MINT = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"
    const val FAKE_USDC_MINT = "7xK9pQ2vR8nW4cB6tY1mL5hD3jF9sE2aU8xV4nK7mP28"
    const val OFFICIAL_SKR_MINT = FakeTokenDetector.OFFICIAL_SKR_MINT
    const val OFFICIAL_SGT_GROUP_ADDRESS = FakeTokenDetector.OFFICIAL_SGT_GROUP_ADDRESS
    const val FAKE_SKR_MINT = "9NHUh3TzaQ9MzoZm73NfKLWL7MxiVKgBozJuxqoBZx6t"
    const val DEMO_SKR_CLAIM_HOST = "seeker-claim-airdrop.example"
    const val PYUSD_MINT = "2b1kV6DkPAnxd5ixfnxCpjxmKwqjjaYmCZfHsFu24GXo"
    const val DEMO_OWNER_WALLET = "CoEyC3RHa3x8oMQ51GsM49oDDzb2LdgnxP4Rf9sirZJz"
    const val DEMO_USDC_TOKEN_ACCOUNT = "GmZ9LmVj8SKsLFRLXdG21LZsHM8z7F8yWtioGAjFsHDB"
    const val DEMO_DELEGATE_ADDR = "Drn9xK4mV2pL8qR6sT1wY5zA3bC7dE9fG2hJ4kM8nP11"
    private const val DEMO_RECENT_BLOCKHASH = "11111111111111111111111111111111"

    fun phishingDomain(): SuspiciousWebsiteInfo = SuspiciousWebsiteInfo(
        host = "jupiter-rewards.example",
        url = "https://jupiter-rewards.example/claim",
        domainLabel = DomainRiskLabel.BLOCKLISTED,
        headline = "Blocklisted website",
        reasons = listOf(
            "Domain matches local phishing blocklist fixture.",
            "Impersonates known Solana domain jup.ag using rewards lure.",
            "Navigation blocked before page scripts can run.",
        ),
        matchedKnownDomain = "jup.ag",
        simulationOnly = true,
        simulationReason = "Read-only risk demo: navigation and wallet signing are locked.",
    )

    fun suspiciousConnection(): ConnectReviewInfo = ConnectReviewInfo(
        origin = "https://claim-jup-drop.example",
        host = "claim-jup-drop.example",
        domainLabel = DomainRiskLabel.SUSPICIOUS,
        cluster = SolanaCluster.DEVNET,
        reasons = listOf(
            "Unverified domain resembling jup.ag.",
            "Contains reward-claim domain pattern; verify the official website before connecting.",
        ),
        simulationOnly = true,
        simulationReason = "Read-only risk demo: Connect is disabled and cannot reach MWA.",
    )

    fun blindSignature(): MessageReviewInfo = MessageReviewInfo(
        origin = "https://verify-airdrop.example",
        host = "verify-airdrop.example",
        domainLabel = DomainRiskLabel.SUSPICIOUS,
        isSignIn = true,
        claimedDomain = "jup.ag",
        domainMismatch = true,
        isBlindBinaryPayload = true,
        displayEncoding = "hex",
        messagePreview = "Binary payload (64 bytes): 0xdeadbeef0102030405060708090a0b0c112233445566778899aabbccddeeff00",
        statement = "Sign in to claim token allocation",
        uri = "https://jup.ag",
        nonce = "demo-nonce-0491",
        warnings = listOf(
            "Active website (verify-airdrop.example) does not match SIWS domain (jup.ag).",
            "Binary payload cannot be verified as readable UTF-8 text.",
        ),
        cluster = SolanaCluster.DEVNET,
        simulationOnly = true,
        simulationReason = "Read-only risk demo: signing is disabled and cannot reach MWA.",
    )

    /**
     * Builds a real unsigned legacy Solana wire transaction containing SPL Token `Approve`
     * (`opcode = 4`, `amount = u64::MAX`), decodes it with [LegacyMessageDecoder], analyzes it
     * via [PermissionAnalyzer] and [TransactionEconomicImpactAnalyzer] against a `4,820.00 USDC`
     * balance priced at `$1.00` via CoinGecko, and locks `simulationOnly = true`.
     */
    fun unlimitedApprovalHero(): TransactionImpactInfo {
        val approveData = byteArrayOf(4) + LocalSolanaPrimitives.u64ToLeBytes(ULong.MAX_VALUE)
        val approveIx = LocalSolanaPrimitives.InstructionSpec(
            programId = SquadsConstants.SPL_TOKEN_PROGRAM_ID,
            accounts = listOf(
                LocalSolanaPrimitives.AccountMeta(DEMO_USDC_TOKEN_ACCOUNT, isSigner = false, isWritable = true),
                LocalSolanaPrimitives.AccountMeta(DEMO_DELEGATE_ADDR, isSigner = false, isWritable = false),
                LocalSolanaPrimitives.AccountMeta(DEMO_OWNER_WALLET, isSigner = true, isWritable = false),
            ),
            data = approveData,
        )
        val wireBytes = LocalSolanaPrimitives.compileUnsignedLegacyTransaction(
            feePayer = DEMO_OWNER_WALLET,
            recentBlockhash = DEMO_RECENT_BLOCKHASH,
            instructions = listOf(approveIx),
        )
        val decodedTx = LegacyMessageDecoder.decodeTransaction(wireBytes)
        val msg = decodedTx.message
        val staticKeys = msg.accountKeys.mapIndexed { idx, key ->
            val isSigner = idx < msg.header.numRequiredSignatures
            val isWritable = when {
                idx < msg.header.numRequiredSignatures - msg.header.numReadonlySignedAccounts -> true
                idx >= msg.header.numRequiredSignatures &&
                    idx < msg.accountKeys.size - msg.header.numReadonlyUnsignedAccounts -> true
                else -> false
            }
            ResolvedAccountKey(pubkey = key, isSigner = isSigner, isWritable = isWritable)
        }
        val compiled = msg.instructions.map { ix ->
            SquadsCompiledInstruction(
                programIdIndex = ix.programIdIndex,
                accountIndexes = ix.accountKeyIndexes,
                data = ix.data,
            )
        }
        val (_, resolvedInstructions) = InstructionResolver.resolveCompiledInstructions(
            staticAccounts = staticKeys,
            instructions = compiled,
        )

        val tokenContexts = mapOf(
            DEMO_USDC_TOKEN_ACCOUNT to TokenAccountContext(
                accountAddress = DEMO_USDC_TOKEN_ACCOUNT,
                mint = CANONICAL_USDC_MINT,
                owner = DEMO_OWNER_WALLET,
                decimals = 6,
                symbol = "USDC",
            ),
        )
        val permResult = PermissionAnalyzer.analyze(
            instructions = resolvedInstructions,
            tokenAccountsByAddress = tokenContexts,
            mintDecimalsByMint = mapOf(CANONICAL_USDC_MINT to 6),
        )
        val marketMap = mapOf(
            CANONICAL_USDC_MINT to MarketQualityInfo(
                mint = CANONICAL_USDC_MINT,
                symbol = "USDC",
                name = "USD Coin",
                referencePriceUsd = 1.0,
                priceStatusMessage = "Reference price available",
                largestPoolLiquidityUsd = 148_500_000.0,
                dataTier = "pro",
                sourceCluster = SolanaCluster.MAINNET_BETA,
                fetchedAtIso = "2026-12-15T14:00:00Z",
            ),
        )
        val walletBalancesByAccount = mapOf(
            DEMO_USDC_TOKEN_ACCOUNT to TokenBalanceContext(
                mint = CANONICAL_USDC_MINT,
                tokenAccount = DEMO_USDC_TOKEN_ACCOUNT,
                balanceRaw = 4_820_000_000UL,
                decimals = 6,
                symbol = "USDC",
                name = "USD Coin",
            ),
        )
        val impact = TransactionEconomicImpactAnalyzer.analyze(
            cluster = SolanaCluster.MAINNET_BETA,
            permissionChanges = permResult.proposalPermissionChanges,
            instructions = resolvedInstructions,
            marketByMint = marketMap,
            walletBalancesByMint = mapOf(CANONICAL_USDC_MINT to walletBalancesByAccount.getValue(DEMO_USDC_TOKEN_ACCOUNT)),
            walletBalancesByAccount = walletBalancesByAccount,
            tokenAccountsByAddress = tokenContexts,
        )

        val exposedFormatted = impact.balanceExposedUsd?.let {
            String.format(Locale.US, "$%,.2f", it)
        } ?: "$4,820.00"

        return TransactionImpactInfo(
            origin = "https://jupiter-rewards.example",
            host = "jupiter-rewards.example",
            domainLabel = DomainRiskLabel.BLOCKLISTED,
            cluster = SolanaCluster.MAINNET_BETA,
            title = "Unlimited token approval",
            sendItems = impact.sendItems,
            receiveItems = impact.receiveItems,
            estimatedValueChangeUsd = impact.estimatedValueChangeUsd,
            estimatedValueChangeLabel = "$0.00 immediate · $exposedFormatted exposed",
            balanceExposedUsd = impact.balanceExposedUsd,
            exposureScopeLabel = impact.exposureScopeLabel ?: "Unlimited",
            exposureTokenSymbol = impact.exposureTokenSymbol ?: "USDC",
            delegateAddress = impact.delegateAddress ?: DEMO_DELEGATE_ADDR,
            poolLiquidityUsd = impact.primaryPoolLiquidityUsd,
            priceImpactPct = impact.priceImpactPct,
            permissionChanges = permResult.proposalPermissionChanges,
            warnings = listOf(
                "Delegate can transfer your full USDC balance later without another signature.",
            ),
            technicalDetailsLines = listOf(
                "Program: ${SquadsConstants.SPL_TOKEN_PROGRAM_ID}",
                "Instruction: Approve (opcode 4, amount = ${ULong.MAX_VALUE})",
                "Decoded wire size: ${wireBytes.size} bytes",
                "Mint: $CANONICAL_USDC_MINT (USDC)",
                "Wallet USDC balance: 4,820.00 USDC @ $1.00 (CoinGecko)",
            ),
            attribution = CoinGeckoAttribution(),
            simulationOnly = true,
            simulationReason = "Read-only Hero Demo: decoded fixture with wallet signing disabled.",
        )
    }

    fun fakeTokenAndPoisoning(): TransactionImpactInfo {
        val fakeMarket = MarketQualityInfo(
            mint = FAKE_USDC_MINT,
            symbol = "USDC",
            name = "USD Coin",
            referencePriceUsd = null,
            largestPoolLiquidityUsd = 1_420.0,
            poolAgeDays = 0.25,
            sourceCluster = SolanaCluster.MAINNET_BETA,
            fetchedAtIso = "2026-12-15T14:00:00Z",
        )
        val mismatch = FakeTokenDetector.check(
            mint = FAKE_USDC_MINT,
            symbol = "USDC",
            name = "USD Coin",
            cluster = SolanaCluster.MAINNET_BETA,
            marketQuality = fakeMarket,
        ).toMismatchInfo()

        val suspiciousDest = "9aBc777777777777777777777777777777777777wXyZ"
        val knownDest = "9aBc111111111111111111111111111111111111wXyZ"
        val addrAnalysis = AddressSafetyAnalyzer.analyze(suspiciousDest, listOf(knownDest))
        val match = addrAnalysis.poisoningMatches.firstOrNull()

        return TransactionImpactInfo(
            origin = "https://swap-promo.example",
            host = "swap-promo.example",
            domainLabel = DomainRiskLabel.SUSPICIOUS,
            cluster = SolanaCluster.MAINNET_BETA,
            title = "Swap review",
            sendItems = listOf(
                EconomicImpactLine(
                    symbol = "SOL",
                    amountUi = "2.5",
                    usdValue = 425.00,
                    mint = LocalSolanaPrimitives.WRAPPED_SOL_MINT,
                    isOutgoing = true,
                ),
            ),
            receiveItems = listOf(
                EconomicImpactLine(
                    symbol = "USDC",
                    amountUi = "425.00",
                    usdValue = null,
                    mint = FAKE_USDC_MINT,
                    isOutgoing = false,
                ),
            ),
            estimatedValueChangeUsd = null,
            poolLiquidityUsd = 1_420.0,
            priceImpactPct = 24.8,
            lowLiquidityWarning = true,
            highPriceImpactWarning = true,
            tokenMismatch = mismatch,
            addressPoisoning = AddressPoisoningInfo(
                suspiciousAddress = suspiciousDest,
                matchedKnownAddress = knownDest,
                matchedPrefixChars = match?.matchedPrefix?.length ?: 4,
                matchedSuffixChars = match?.matchedSuffix?.length ?: 4,
                detail = match?.explanation
                    ?: "Recipient shares the first 4 and last 4 characters with a prior address, but middle characters differ.",
            ),
            technicalDetailsLines = listOf(
                "Claimed symbol: USDC",
                "Expected mint: $CANONICAL_USDC_MINT",
                "Received mint: $FAKE_USDC_MINT",
            ),
            attribution = CoinGeckoAttribution(),
            simulationOnly = true,
            simulationReason = "Read-only risk demo: signing is disabled.",
        )
    }

    fun token2022RiskyPermissions(): TransactionImpactInfo = TransactionImpactInfo(
        origin = "https://token-check.example",
        host = "token-check.example",
        domainLabel = DomainRiskLabel.UNKNOWN,
        cluster = SolanaCluster.DEVNET,
        title = "Token-2022 transfer review",
        sendItems = listOf(
            EconomicImpactLine(
                symbol = "PYUSD",
                amountUi = "250.00",
                usdValue = 250.00,
                mint = PYUSD_MINT,
                isOutgoing = true,
            ),
        ),
        receiveItems = emptyList(),
        estimatedValueChangeUsd = -250.00,
        poolLiquidityUsd = 18_400_000.0,
        priceImpactPct = null,
        existingTokenPermissions = listOf(
            PermissionItem(
                scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                kind = "PERMANENT_DELEGATE",
                severity = RiskSeverity.HIGH,
                title = "Permanent Delegate (existing mint rule)",
                detail = "Mint authority retains permanent delegate control on this Token-2022 mint. This exists on the token itself and is not newly granted by this transfer.",
                mint = PYUSD_MINT,
            ),
            PermissionItem(
                scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
                kind = "FREEZE_AUTHORITY_ACTIVE",
                severity = RiskSeverity.MEDIUM,
                title = "Freeze Authority active",
                detail = "Mint issuer can freeze token accounts holding this asset.",
                mint = PYUSD_MINT,
            ),
        ),
        technicalDetailsLines = listOf(
            "Token Program: ${SquadsConstants.TOKEN_2022_PROGRAM_ID}",
            "Permissions detected on mint account (not modified by this instruction).",
        ),
        attribution = CoinGeckoAttribution(),
        simulationOnly = true,
        simulationReason = "Read-only Token-2022 demo: signing is disabled.",
    )

    /**
     * Controlled read-only (`simulationOnly = true`) counterfeit SKR / fake Seeker claim fixture.
     * Exercises [FakeTokenDetector.inspect] and [TransactionEconomicImpactAnalyzer.analyze] with a
     * non-canonical SKR mint (`receivedMint != OFFICIAL_SKR_MINT`) and unavailable reference price.
     */
    fun counterfeitSkrClaim(): TransactionImpactInfo {
        val solMarket = MarketQualityInfo(
            mint = LocalSolanaPrimitives.WRAPPED_SOL_MINT,
            symbol = "SOL",
            name = "Wrapped SOL",
            referencePriceUsd = 170.0,
            priceStatusMessage = "Reference price available",
            largestPoolLiquidityUsd = 50_000_000.0,
            dataTier = "pro",
            sourceCluster = SolanaCluster.MAINNET_BETA,
            fetchedAtIso = "2026-12-15T14:00:00Z",
        )
        val fakeSkrMarket = MarketQualityInfo(
            mint = FAKE_SKR_MINT,
            symbol = "SKR",
            name = "Seeker",
            referencePriceUsd = null,
            largestPoolLiquidityUsd = 890.0,
            poolAgeDays = 0.15,
            dataTier = "pro",
            sourceCluster = SolanaCluster.MAINNET_BETA,
            fetchedAtIso = "2026-12-15T14:00:00Z",
        )
        val mismatch = FakeTokenDetector.inspect(
            mint = FAKE_SKR_MINT,
            symbol = "SKR",
            name = "Seeker",
            cluster = SolanaCluster.MAINNET_BETA,
            marketQuality = fakeSkrMarket,
        )
        val impact = TransactionEconomicImpactAnalyzer.analyze(
            cluster = SolanaCluster.MAINNET_BETA,
            assetChanges = listOf(
                AssetChangeItem(
                    mint = LocalSolanaPrimitives.WRAPPED_SOL_MINT,
                    symbol = "SOL",
                    decimals = 9,
                    direction = AssetChangeDirection.OUTGOING,
                    requestedAmountUi = "0.5",
                ),
                AssetChangeItem(
                    mint = FAKE_SKR_MINT,
                    symbol = "SKR",
                    decimals = FakeTokenDetector.OFFICIAL_SKR_DECIMALS,
                    direction = AssetChangeDirection.INCOMING,
                    requestedAmountUi = "2500",
                ),
            ),
            marketByMint = mapOf(
                LocalSolanaPrimitives.WRAPPED_SOL_MINT to solMarket,
                FAKE_SKR_MINT to fakeSkrMarket,
            ),
        )

        return TransactionImpactInfo(
            origin = "https://$DEMO_SKR_CLAIM_HOST",
            host = DEMO_SKR_CLAIM_HOST,
            domainLabel = DomainRiskLabel.SUSPICIOUS,
            cluster = SolanaCluster.MAINNET_BETA,
            title = "Counterfeit SKR claim",
            sendItems = impact.sendItems,
            receiveItems = impact.receiveItems,
            estimatedValueChangeUsd = impact.estimatedValueChangeUsd,
            poolLiquidityUsd = impact.primaryPoolLiquidityUsd,
            priceImpactPct = impact.priceImpactPct,
            lowLiquidityWarning = impact.lowLiquidityWarning,
            highPriceImpactWarning = impact.highPriceImpactWarning,
            tokenMismatch = mismatch ?: impact.tokenMismatches.firstOrNull(),
            warnings = listOf(
                "Mint address does not match official SKR (SKRb...ZhW3).",
                "Claim domain ($DEMO_SKR_CLAIM_HOST) is unverified.",
                "Reference price unavailable for this unverified mint.",
            ),
            technicalDetailsLines = listOf(
                "Claimed symbol: SKR (Seeker)",
                "Official SKR mint: $OFFICIAL_SKR_MINT",
                "Received mint: $FAKE_SKR_MINT",
                "Official SGT group: $OFFICIAL_SGT_GROUP_ADDRESS",
            ),
            attribution = CoinGeckoAttribution(),
            simulationOnly = true,
            simulationReason = "Read-only risk demo: signing is disabled.",
        )
    }

    fun fakeSeekerClaimDomain(): SuspiciousWebsiteInfo = SuspiciousWebsiteInfo(
        host = DEMO_SKR_CLAIM_HOST,
        url = "https://$DEMO_SKR_CLAIM_HOST/claim-skr",
        domainLabel = DomainRiskLabel.SUSPICIOUS,
        headline = "Suspicious website",
        reasons = listOf(
            "Unverified domain impersonating a Seeker / SKR claim.",
            "Contains airdrop-claim domain pattern; verify official Solana Mobile links before continuing.",
            "Navigation paused before page scripts run.",
        ),
        matchedKnownDomain = "solanamobile.com",
        simulationOnly = true,
        simulationReason = "Read-only risk demo: navigation and wallet signing are disabled.",
    )
}

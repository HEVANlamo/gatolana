package app.gatolana.mobile.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.gatolana.mobile.browser.AddressPoisoningInfo
import app.gatolana.mobile.browser.BrowserFirewallBridge
import app.gatolana.mobile.browser.ConnectReviewInfo
import app.gatolana.mobile.browser.ConnectReviewSheet
import app.gatolana.mobile.browser.DomainRiskLabel
import app.gatolana.mobile.browser.EconomicImpactLine
import app.gatolana.mobile.browser.MessageReviewInfo
import app.gatolana.mobile.browser.MessageReviewSheet
import app.gatolana.mobile.browser.SuspiciousWebsiteInfo
import app.gatolana.mobile.browser.SuspiciousWebsiteSheet
import app.gatolana.mobile.browser.TokenIdentityMismatchInfo
import app.gatolana.mobile.browser.TransactionImpactInfo
import app.gatolana.mobile.browser.TransactionImpactSheet
import app.gatolana.mobile.data.CoinGeckoAttribution
import app.gatolana.mobile.data.PermissionItem
import app.gatolana.mobile.data.PermissionScope
import app.gatolana.mobile.data.RiskSeverity
import app.gatolana.mobile.data.SolanaCluster
import app.gatolana.mobile.ui.components.ClusterBadge
import app.gatolana.mobile.ui.components.CoinGeckoAttributionFooter
import app.gatolana.mobile.ui.components.SunlitCard
import app.gatolana.mobile.ui.components.SunlitPillBadge
import app.gatolana.mobile.ui.theme.SunlitPalette

enum class DemoScenarioId {
    PHISHING_DOMAIN,
    SUSPICIOUS_CONNECTION,
    BLIND_SIGNATURE,
    UNLIMITED_APPROVAL,
    FAKE_TOKEN_POISONING,
    TOKEN_2022_RISKY_PERMISSIONS,
    VALID_DEVNET_TRANSACTION,
}

data class DemoScenarioItem(
    val id: DemoScenarioId,
    val number: Int,
    val title: String,
    val description: String,
    val simulationOnly: Boolean,
    val isHero: Boolean = false,
    val riskTag: String,
)

val P04_DEMO_SCENARIOS: List<DemoScenarioItem> = listOf(
    DemoScenarioItem(
        id = DemoScenarioId.PHISHING_DOMAIN,
        number = 1,
        title = "Phishing domain",
        description = "Controlled lookalike domain (jupiter-rewards.example) flagged before loading.",
        simulationOnly = true,
        riskTag = "BLOCKLISTED",
    ),
    DemoScenarioItem(
        id = DemoScenarioId.SUSPICIOUS_CONNECTION,
        number = 2,
        title = "Suspicious connection",
        description = "Read-only connect() request from an unverified lookalike domain.",
        simulationOnly = true,
        riskTag = "SUSPICIOUS",
    ),
    DemoScenarioItem(
        id = DemoScenarioId.BLIND_SIGNATURE,
        number = 3,
        title = "Blind signature",
        description = "Opaque binary hex payload and SIWS domain mismatch review.",
        simulationOnly = true,
        riskTag = "CRITICAL",
    ),
    DemoScenarioItem(
        id = DemoScenarioId.UNLIMITED_APPROVAL,
        number = 4,
        title = "Unlimited approval",
        description = "SPL Approve u64::MAX on USDC exposing $4,820.00 priced via CoinGecko.",
        simulationOnly = true,
        isHero = true,
        riskTag = "HERO DEMO",
    ),
    DemoScenarioItem(
        id = DemoScenarioId.FAKE_TOKEN_POISONING,
        number = 5,
        title = "Fake token & address poisoning",
        description = "Spoofed USDC mint (7xK9...mP28 vs EPjF...Dt1v) and lookalike recipient.",
        simulationOnly = true,
        riskTag = "CRITICAL",
    ),
    DemoScenarioItem(
        id = DemoScenarioId.TOKEN_2022_RISKY_PERMISSIONS,
        number = 6,
        title = "Token-2022 risky permissions",
        description = "Mint account with existing Permanent Delegate and Freeze Authority.",
        simulationOnly = true,
        riskTag = "HIGH",
    ),
    DemoScenarioItem(
        id = DemoScenarioId.VALID_DEVNET_TRANSACTION,
        number = 7,
        title = "Valid Devnet transaction",
        description = "Opens demo_dapp.html for a 0.0001 SOL Devnet self-transfer via MWA.",
        simulationOnly = false,
        riskTag = "DEVNET MWA",
    ),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DemoScenariosScreen(
    onBack: () -> Unit,
    onOpenDevnetDemoDapp: (url: String) -> Unit,
    modifier: Modifier = Modifier,
    scenarios: List<DemoScenarioItem> = P04_DEMO_SCENARIOS,
    onSelectSimulatedScenario: ((DemoScenarioId) -> Unit)? = null,
    onOpenUrl: ((String) -> Unit)? = null,
) {
    var activePreviewId by remember { mutableStateOf<DemoScenarioId?>(null) }

    // Built-in read-only preview sheets for Scenarios 1-6 (strictly simulationOnly = true)
    when (activePreviewId) {
        DemoScenarioId.PHISHING_DOMAIN -> {
            SuspiciousWebsiteSheet(
                info = buildPhishingDomainFixture(),
                onGoBack = { activePreviewId = null },
                onProceedAnyway = null,
                onDismiss = { activePreviewId = null },
            )
        }

        DemoScenarioId.SUSPICIOUS_CONNECTION -> {
            ConnectReviewSheet(
                info = buildSuspiciousConnectionFixture(),
                onReject = { activePreviewId = null },
                onApprove = { activePreviewId = null },
            )
        }

        DemoScenarioId.BLIND_SIGNATURE -> {
            MessageReviewSheet(
                info = buildBlindSignatureFixture(),
                onReject = { activePreviewId = null },
                onApprove = { activePreviewId = null },
            )
        }

        DemoScenarioId.UNLIMITED_APPROVAL -> {
            TransactionImpactSheet(
                info = buildUnlimitedApprovalHeroFixture(),
                onReject = { activePreviewId = null },
                onApprove = { activePreviewId = null },
                onOpenUrl = onOpenUrl,
            )
        }

        DemoScenarioId.FAKE_TOKEN_POISONING -> {
            TransactionImpactSheet(
                info = buildFakeTokenPoisoningFixture(),
                onReject = { activePreviewId = null },
                onApprove = { activePreviewId = null },
                onOpenUrl = onOpenUrl,
            )
        }

        DemoScenarioId.TOKEN_2022_RISKY_PERMISSIONS -> {
            TransactionImpactSheet(
                info = buildToken2022RiskFixture(),
                onReject = { activePreviewId = null },
                onApprove = { activePreviewId = null },
                onOpenUrl = onOpenUrl,
            )
        }

        DemoScenarioId.VALID_DEVNET_TRANSACTION, null -> Unit
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = SunlitPalette.Canvas,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Demo scenarios",
                        style = MaterialTheme.typography.titleLarge,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                            tint = SunlitPalette.TextPrimary,
                        )
                    }
                },
                actions = {
                    ClusterBadge(
                        cluster = SolanaCluster.DEVNET,
                        modifier = Modifier.padding(end = 12.dp),
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = SunlitPalette.Surface,
                    titleContentColor = SunlitPalette.TextPrimary,
                ),
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Honest Read-Only Notice
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = SunlitPalette.ActionSoft,
                border = BorderStroke(1.dp, SunlitPalette.Action.copy(alpha = 0.25f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = null,
                        tint = SunlitPalette.Action,
                        modifier = Modifier.size(18.dp),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Scenarios 1–6 are read-only simulations",
                            style = MaterialTheme.typography.titleSmall.copy(color = SunlitPalette.Action),
                        )
                        Text(
                            text = "Wallet signing is disabled on all risk demos. Scenario 7 launches demo_dapp.html for a 0.0001 SOL Devnet self-transfer via MWA.",
                            style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextPrimary),
                        )
                    }
                }
            }

            scenarios.forEach { scenario ->
                DemoScenarioCard(
                    scenario = scenario,
                    onOpen = {
                        if (!scenario.simulationOnly) {
                            onOpenDevnetDemoDapp(BrowserFirewallBridge.DEMO_DAPP_URL)
                        } else if (onSelectSimulatedScenario != null) {
                            onSelectSimulatedScenario(scenario.id)
                        } else {
                            activePreviewId = scenario.id
                        }
                    },
                )
            }

            CoinGeckoAttributionFooter(
                attribution = CoinGeckoAttribution(),
                showSafetyDisclaimer = true,
                onOpenUrl = onOpenUrl,
            )

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DemoScenarioCard(
    scenario: DemoScenarioItem,
    onOpen: () -> Unit,
) {
    val isLiveDevnet = !scenario.simulationOnly
    val borderColor = when {
        scenario.isHero -> SunlitPalette.Critical.copy(alpha = 0.45f)
        isLiveDevnet -> SunlitPalette.Positive.copy(alpha = 0.40f)
        else -> SunlitPalette.Border
    }

    SunlitCard(borderColor = borderColor) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "${scenario.number}. ${scenario.title}",
                style = MaterialTheme.typography.titleMedium.copy(color = SunlitPalette.TextPrimary),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp),
            )
            if (isLiveDevnet) {
                ClusterBadge(cluster = SolanaCluster.DEVNET)
            } else {
                SunlitPillBadge(
                    text = scenario.riskTag,
                    textColor = if (scenario.isHero || scenario.riskTag == "BLOCKLISTED" || scenario.riskTag == "CRITICAL") {
                        SunlitPalette.Critical
                    } else {
                        SunlitPalette.Warning
                    },
                    containerColor = if (scenario.isHero || scenario.riskTag == "BLOCKLISTED" || scenario.riskTag == "CRITICAL") {
                        SunlitPalette.CriticalSoft
                    } else {
                        SunlitPalette.WarningSoft
                    },
                )
            }
        }

        Text(
            text = scenario.description,
            style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextSecondary),
        )

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (scenario.simulationOnly) {
                SunlitPillBadge(
                    text = "Simulation · Signing disabled",
                    textColor = SunlitPalette.Action,
                    containerColor = SunlitPalette.ActionSoft,
                    icon = Icons.Rounded.Lock,
                )
            } else {
                SunlitPillBadge(
                    text = "0.0001 SOL self-transfer via MWA",
                    textColor = SunlitPalette.Positive,
                    containerColor = SunlitPalette.PositiveSoft,
                    icon = Icons.Rounded.PlayArrow,
                )
            }
        }

        if (scenario.isHero) {
            Button(
                onClick = onOpen,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(vertical = 11.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = SunlitPalette.Critical,
                    contentColor = Color.White,
                ),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Visibility,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Preview hero demo",
                    style = MaterialTheme.typography.labelLarge.copy(color = Color.White),
                )
            }
        } else if (isLiveDevnet) {
            Button(
                onClick = onOpen,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(vertical = 11.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = SunlitPalette.Action,
                    contentColor = Color.White,
                ),
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Open Demo dApp",
                    style = MaterialTheme.typography.labelLarge.copy(color = Color.White),
                )
            }
        } else {
            OutlinedButton(
                onClick = onOpen,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(vertical = 11.dp),
                border = BorderStroke(1.dp, SunlitPalette.BorderStrong),
            ) {
                Text(
                    text = "Preview scenario",
                    style = MaterialTheme.typography.labelLarge.copy(
                        color = SunlitPalette.TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                    ),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                    contentDescription = null,
                    tint = SunlitPalette.TextPrimary,
                    modifier = Modifier.size(15.dp),
                )
            }
        }
    }
}

// -----------------------------------------------------------------------------
// Built-in P0.4 Read-Only Fixtures (Strictly simulationOnly = true)
// -----------------------------------------------------------------------------

private const val CANONICAL_USDC_MINT = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"
private const val FAKE_USDC_MINT = "7xK9pQ2vR8nW4cB6tY1mL5hD3jF9sE2aU8xV4nK7mP28"
private const val DEMO_DELEGATE_ADDR = "Drn9xK4mV2pL8qR6sT1wY5zA3bC7dE9fG2hJ4kM8nP11"

private fun buildPhishingDomainFixture(): SuspiciousWebsiteInfo = SuspiciousWebsiteInfo(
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

private fun buildSuspiciousConnectionFixture(): ConnectReviewInfo = ConnectReviewInfo(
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

private fun buildBlindSignatureFixture(): MessageReviewInfo = MessageReviewInfo(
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

private fun buildUnlimitedApprovalHeroFixture(): TransactionImpactInfo = TransactionImpactInfo(
    origin = "https://jupiter-rewards.example",
    host = "jupiter-rewards.example",
    domainLabel = DomainRiskLabel.BLOCKLISTED,
    cluster = SolanaCluster.MAINNET_BETA,
    title = "Unlimited token approval",
    sendItems = emptyList(),
    receiveItems = emptyList(),
    estimatedValueChangeUsd = null,
    estimatedValueChangeLabel = "$0.00 immediate · $4,820.00 exposed",
    balanceExposedUsd = 4_820.00,
    exposureScopeLabel = "Unlimited",
    exposureTokenSymbol = "USDC",
    delegateAddress = DEMO_DELEGATE_ADDR,
    poolLiquidityUsd = 148_500_000.0,
    priceImpactPct = null,
    permissionChanges = listOf(
        PermissionItem(
            scope = PermissionScope.PROPOSAL_CHANGE,
            kind = "SPL_APPROVE_UNLIMITED",
            severity = RiskSeverity.CRITICAL,
            title = "SPL Token Approve (Unlimited)",
            detail = "Grants delegate u64::MAX spending authority over your 4,820.00 USDC token account.",
            mint = CANONICAL_USDC_MINT,
            authorityAddress = DEMO_DELEGATE_ADDR,
        ),
    ),
    warnings = listOf(
        "Delegate can transfer your full USDC balance later without another signature.",
    ),
    technicalDetailsLines = listOf(
        "Program: TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA",
        "Instruction: Approve (opcode 4, amount = 18446744073709551615)",
        "Mint: $CANONICAL_USDC_MINT (USDC)",
        "Wallet USDC balance: 4,820.00 USDC @ $1.00 (CoinGecko)",
    ),
    attribution = CoinGeckoAttribution(),
    simulationOnly = true,
    simulationReason = "Read-only Hero Demo: decoded fixture with wallet signing disabled.",
)

private fun buildFakeTokenPoisoningFixture(): TransactionImpactInfo = TransactionImpactInfo(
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
            mint = "So11111111111111111111111111111111111111112",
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
    tokenMismatch = TokenIdentityMismatchInfo(
        claimedSymbol = "USDC",
        claimedName = "USD Coin",
        expectedMint = CANONICAL_USDC_MINT,
        receivedMint = FAKE_USDC_MINT,
        poolLiquidityUsd = 1_420.0,
        poolAgeDays = 0.25,
        reasons = listOf(
            "Mint does not match canonical USDC ($CANONICAL_USDC_MINT).",
            "Low pool liquidity ($1.4K) and newly created pool (6h).",
        ),
    ),
    addressPoisoning = AddressPoisoningInfo(
        suspiciousAddress = "9aBc777777777777777777777777777777777777wXyZ",
        matchedKnownAddress = "9aBc111111111111111111111111111111111111wXyZ",
        matchedPrefixChars = 4,
        matchedSuffixChars = 4,
        detail = "Recipient shares the first 4 and last 4 characters with a prior address, but middle characters differ.",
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

private fun buildToken2022RiskFixture(): TransactionImpactInfo = TransactionImpactInfo(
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
            mint = "2b1kV6DkPAnxd5ixfnxCpjxmKwqjjaYmCZfHsFu24GXo",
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
            mint = "2b1kV6DkPAnxd5ixfnxCpjxmKwqjjaYmCZfHsFu24GXo",
        ),
        PermissionItem(
            scope = PermissionScope.EXISTING_TOKEN_PERMISSION,
            kind = "FREEZE_AUTHORITY_ACTIVE",
            severity = RiskSeverity.MEDIUM,
            title = "Freeze Authority active",
            detail = "Mint issuer can freeze token accounts holding this asset.",
            mint = "2b1kV6DkPAnxd5ixfnxCpjxmKwqjjaYmCZfHsFu24GXo",
        ),
    ),
    technicalDetailsLines = listOf(
        "Token Program: TokenzQdBNbLqP5VEhdkAS6EPFLC1PHnBqCXEpPxuEb",
        "Permissions detected on mint account (not modified by this instruction).",
    ),
    attribution = CoinGeckoAttribution(),
    simulationOnly = true,
    simulationReason = "Read-only Token-2022 demo: signing is disabled.",
)

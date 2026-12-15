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
import app.gatolana.mobile.browser.BrowserFirewallBridge
import app.gatolana.mobile.browser.ConnectReviewSheet
import app.gatolana.mobile.browser.MessageReviewSheet
import app.gatolana.mobile.browser.SuspiciousWebsiteSheet
import app.gatolana.mobile.browser.TransactionImpactSheet
import app.gatolana.mobile.data.CoinGeckoAttribution
import app.gatolana.mobile.data.SolanaCluster
import app.gatolana.mobile.security.DemoRiskFixtures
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
        riskTag = "CRITICAL",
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
                info = DemoRiskFixtures.phishingDomain(),
                onGoBack = { activePreviewId = null },
                onProceedAnyway = null,
                onDismiss = { activePreviewId = null },
            )
        }

        DemoScenarioId.SUSPICIOUS_CONNECTION -> {
            ConnectReviewSheet(
                info = DemoRiskFixtures.suspiciousConnection(),
                onReject = { activePreviewId = null },
                onApprove = { activePreviewId = null },
            )
        }

        DemoScenarioId.BLIND_SIGNATURE -> {
            MessageReviewSheet(
                info = DemoRiskFixtures.blindSignature(),
                onReject = { activePreviewId = null },
                onApprove = { activePreviewId = null },
            )
        }

        DemoScenarioId.UNLIMITED_APPROVAL -> {
            TransactionImpactSheet(
                info = DemoRiskFixtures.unlimitedApprovalHero(),
                onReject = { activePreviewId = null },
                onApprove = { activePreviewId = null },
                onOpenUrl = onOpenUrl,
            )
        }

        DemoScenarioId.FAKE_TOKEN_POISONING -> {
            TransactionImpactSheet(
                info = DemoRiskFixtures.fakeTokenAndPoisoning(),
                onReject = { activePreviewId = null },
                onApprove = { activePreviewId = null },
                onOpenUrl = onOpenUrl,
            )
        }

        DemoScenarioId.TOKEN_2022_RISKY_PERMISSIONS -> {
            TransactionImpactSheet(
                info = DemoRiskFixtures.token2022RiskyPermissions(),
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
                        text = "Test scenarios",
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
                            text = "Wallet signing is disabled on all simulated checks. Scenario 7 launches demo_dapp.html for a 0.0001 SOL Devnet self-transfer via MWA.",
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
                    text = "Preview scenario",
                    style = MaterialTheme.typography.labelLarge.copy(color = Color.White),
                    maxLines = 1,
                    softWrap = false,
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
                    text = "Open Devnet Demo dApp",
                    style = MaterialTheme.typography.labelLarge.copy(color = Color.White),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        } else {
            OutlinedButton(
                onClick = onOpen,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(vertical = 11.dp),
                border = BorderStroke(1.dp, SunlitPalette.BorderStrong),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = Color(0xFFF3F4F6),
                    contentColor = SunlitPalette.TextPrimary,
                ),
            ) {
                Text(
                    text = "Preview scenario",
                    style = MaterialTheme.typography.labelLarge.copy(
                        color = SunlitPalette.TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    maxLines = 1,
                    softWrap = false,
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

package app.gatolana.mobile.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.PrivacyTip
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.gatolana.mobile.BuildConfig
import app.gatolana.mobile.browser.BrowserFirewallBridge
import app.gatolana.mobile.browser.DefaultBrowserManager
import app.gatolana.mobile.browser.ExternalBrowserOption
import app.gatolana.mobile.data.RegularWebsiteBehavior
import app.gatolana.mobile.data.SolanaCluster
import app.gatolana.mobile.ui.components.SunlitCard
import app.gatolana.mobile.ui.components.SunlitPillBadge
import app.gatolana.mobile.ui.components.SunlitSectionHeader
import app.gatolana.mobile.ui.theme.SunlitPalette

private val SettingsSecondaryButtonContainer = Color(0xFFF3F4F6)

/**
 * UI state contract for [SettingsScreen].
 */
data class SettingsUiState(
    val isDefaultBrowser: Boolean = false,
    val regularWebsiteBehavior: RegularWebsiteBehavior = RegularWebsiteBehavior.EXTERNAL_BROWSER,
    val externalBrowsers: List<ExternalBrowserOption> = emptyList(),
    val preferredExternalBrowserPackage: String? = null,
    val saveBrowsingHistory: Boolean = true,
    val browsingHistoryCount: Int = 0,
    val selectedCluster: SolanaCluster = SolanaCluster.MAINNET_BETA,
    val devnetTestModeEnabled: Boolean = false,
    val isDebugBuild: Boolean = BuildConfig.DEBUG,
    val appVersionLabel: String = BuildConfig.VERSION_NAME,
)

/**
 * Consumer production Settings screen:
 * - Default browser (`ROLE_BROWSER`) status + 1-tap setup
 * - Regular websites handling (External browser picker excluding Gatolana vs Inside Gatolana)
 * - Third-party app links guidance + Android link settings shortcut
 * - Privacy controls (Save browsing history toggle + Clear history)
 * - Network selector (Mainnet / Devnet)
 * - Developer Tools (Debug) / quiet Devnet test mode (Release)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    state: SettingsUiState,
    onBack: () -> Unit,
    onRequestDefaultBrowser: () -> Unit,
    onSelectRegularWebsiteBehavior: (RegularWebsiteBehavior) -> Unit,
    onSelectPreferredExternalBrowser: (String) -> Unit,
    onOpenAndroidLinkSettings: () -> Unit,
    onToggleSaveBrowsingHistory: (Boolean) -> Unit,
    onClearBrowsingHistory: () -> Unit,
    onSwitchCluster: (SolanaCluster) -> Unit,
    onOpenTestScenarios: () -> Unit,
    onOpenDevnetDemoDapp: (String) -> Unit,
    modifier: Modifier = Modifier,
    onToggleDevnetTestMode: ((Boolean) -> Unit)? = null,
    onRefreshDefaultBrowserStatus: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    // Refresh ROLE_BROWSER status automatically when returning from Android Settings / Role dialog
    DisposableEffect(lifecycleOwner, onRefreshDefaultBrowserStatus) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                onRefreshDefaultBrowserStatus?.invoke()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val installedExternalBrowsers = remember(state.externalBrowsers, context) {
        if (state.externalBrowsers.isNotEmpty()) {
            DefaultBrowserManager.filterExternalBrowserOptions(
                candidates = state.externalBrowsers,
                selfPackage = context.packageName,
            )
        } else {
            DefaultBrowserManager.listExternalBrowsers(context)
        }
    }

    val selectedBrowser = remember(installedExternalBrowsers, state.preferredExternalBrowserPackage) {
        installedExternalBrowsers.firstOrNull { it.packageName == state.preferredExternalBrowserPackage }
            ?: installedExternalBrowsers.firstOrNull()
    }

    var browserDropdownExpanded by remember { mutableStateOf(false) }
    var historyClearedNotice by rememberSaveable { mutableStateOf(false) }
    var localDevnetTestMode by rememberSaveable { mutableStateOf(state.devnetTestModeEnabled) }
    val effectiveDevnetTestMode = if (onToggleDevnetTestMode != null) {
        state.devnetTestModeEnabled
    } else {
        localDevnetTestMode
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = SunlitPalette.Canvas,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Settings",
                        style = MaterialTheme.typography.titleLarge.copy(color = SunlitPalette.TextPrimary),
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
            // 1. Default browser (ROLE_BROWSER)
            SunlitCard {
                SunlitSectionHeader(
                    title = "Default browser",
                    icon = Icons.Rounded.Language,
                    iconTint = SunlitPalette.Action,
                    trailing = {
                        SunlitPillBadge(
                            text = if (state.isDefaultBrowser) "Default" else "Not set",
                            textColor = if (state.isDefaultBrowser) SunlitPalette.Positive else SunlitPalette.Warning,
                            containerColor = if (state.isDefaultBrowser) SunlitPalette.PositiveSoft else SunlitPalette.WarningSoft,
                            icon = if (state.isDefaultBrowser) Icons.Rounded.CheckCircle else null,
                        )
                    },
                )

                Text(
                    text = if (state.isDefaultBrowser) {
                        "Gatolana is set as your default browser and reviews links before opening them."
                    } else {
                        "Set Gatolana as your default browser to check Solana links and suspicious websites opened from other apps."
                    },
                    style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextSecondary),
                )

                if (!state.isDefaultBrowser) {
                    Button(
                        onClick = onRequestDefaultBrowser,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(vertical = 12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SunlitPalette.Action,
                            contentColor = Color.White,
                        ),
                    ) {
                        Text(
                            text = "Set as default browser",
                            style = MaterialTheme.typography.labelLarge.copy(color = Color.White),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                } else {
                    OutlinedButton(
                        onClick = onRequestDefaultBrowser,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(vertical = 11.dp),
                        border = BorderStroke(1.dp, SunlitPalette.BorderStrong),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = SettingsSecondaryButtonContainer,
                            contentColor = SunlitPalette.TextPrimary,
                        ),
                    ) {
                        Text(
                            text = "Manage default browser",
                            style = MaterialTheme.typography.labelLarge.copy(color = SunlitPalette.TextPrimary),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }

            // 2. Regular websites (External browser vs Inside Gatolana)
            SunlitCard {
                SunlitSectionHeader(
                    title = "Regular websites",
                    subtitle = "Choose how everyday non-Web3 links open",
                    icon = Icons.Rounded.Public,
                    iconTint = SunlitPalette.Action,
                )

                RegularWebsiteOptionRow(
                    title = "Open in external browser",
                    subtitle = "Hand off regular websites directly to your chosen browser.",
                    selected = state.regularWebsiteBehavior == RegularWebsiteBehavior.EXTERNAL_BROWSER,
                    onClick = { onSelectRegularWebsiteBehavior(RegularWebsiteBehavior.EXTERNAL_BROWSER) },
                )

                AnimatedVisibility(visible = state.regularWebsiteBehavior == RegularWebsiteBehavior.EXTERNAL_BROWSER) {
                    Box(modifier = Modifier.fillMaxWidth().padding(start = 36.dp, top = 2.dp, bottom = 4.dp)) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = SunlitPalette.SurfaceSubtle,
                            border = BorderStroke(1.dp, SunlitPalette.BorderStrong),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(enabled = installedExternalBrowsers.isNotEmpty()) {
                                    browserDropdownExpanded = true
                                },
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(end = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = "External browser",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            color = SunlitPalette.TextSecondary,
                                        ),
                                    )
                                    Text(
                                        text = selectedBrowser?.appLabel ?: "No other browser installed",
                                        style = MaterialTheme.typography.titleSmall.copy(
                                            color = if (selectedBrowser != null) SunlitPalette.TextPrimary else SunlitPalette.TextSecondary,
                                        ),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (installedExternalBrowsers.isNotEmpty()) {
                                    Icon(
                                        imageVector = Icons.Rounded.KeyboardArrowDown,
                                        contentDescription = "Choose external browser",
                                        tint = SunlitPalette.TextPrimary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }

                        DropdownMenu(
                            expanded = browserDropdownExpanded,
                            onDismissRequest = { browserDropdownExpanded = false },
                            containerColor = SunlitPalette.Surface,
                        ) {
                            installedExternalBrowsers.forEach { browser ->
                                val isCurrent = browser.packageName == selectedBrowser?.packageName
                                DropdownMenuItem(
                                    text = {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Text(
                                                text = browser.appLabel,
                                                style = MaterialTheme.typography.bodyMedium.copy(
                                                    color = SunlitPalette.TextPrimary,
                                                    fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                                ),
                                            )
                                            if (isCurrent) {
                                                Icon(
                                                    imageVector = Icons.Rounded.CheckCircle,
                                                    contentDescription = null,
                                                    tint = SunlitPalette.Positive,
                                                    modifier = Modifier.size(16.dp),
                                                )
                                            }
                                        }
                                    },
                                    onClick = {
                                        browserDropdownExpanded = false
                                        onSelectPreferredExternalBrowser(browser.packageName)
                                    },
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = SunlitPalette.Border)

                RegularWebsiteOptionRow(
                    title = "Open inside Gatolana",
                    subtitle = "Load regular websites inside Gatolana Browser with no prompt.",
                    selected = state.regularWebsiteBehavior == RegularWebsiteBehavior.INSIDE_GATOLANA,
                    onClick = { onSelectRegularWebsiteBehavior(RegularWebsiteBehavior.INSIDE_GATOLANA) },
                )
            }

            // 3. Third-party app links guidance + Android link settings
            SunlitCard {
                SunlitSectionHeader(
                    title = "Third-party app links",
                    icon = Icons.Rounded.Link,
                    iconTint = SunlitPalette.TextSecondary,
                )

                Text(
                    text = "Some apps open links internally. Choose Open in browser to review these links with Gatolana.",
                    style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextSecondary),
                )

                OutlinedButton(
                    onClick = onOpenAndroidLinkSettings,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(vertical = 11.dp),
                    border = BorderStroke(1.dp, SunlitPalette.BorderStrong),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = SettingsSecondaryButtonContainer,
                        contentColor = SunlitPalette.TextPrimary,
                    ),
                ) {
                    Text(
                        text = "Open Android link settings",
                        style = MaterialTheme.typography.labelLarge.copy(color = SunlitPalette.TextPrimary),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }

            // 4. Privacy (Save browsing history + Clear history)
            SunlitCard {
                SunlitSectionHeader(
                    title = "Privacy",
                    icon = Icons.Rounded.PrivacyTip,
                    iconTint = SunlitPalette.Positive,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = "Save browsing history",
                            style = MaterialTheme.typography.titleSmall.copy(color = SunlitPalette.TextPrimary),
                        )
                        Text(
                            text = "Store recently visited websites locally on this device.",
                            style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextSecondary),
                        )
                    }
                    Switch(
                        checked = state.saveBrowsingHistory,
                        onCheckedChange = { enabled ->
                            historyClearedNotice = false
                            onToggleSaveBrowsingHistory(enabled)
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = SunlitPalette.Action,
                            uncheckedThumbColor = SunlitPalette.TextSecondary,
                            uncheckedTrackColor = SunlitPalette.SurfaceSubtle,
                        ),
                    )
                }

                HorizontalDivider(color = SunlitPalette.Border)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (historyClearedNotice) {
                            "History cleared"
                        } else if (state.browsingHistoryCount > 0) {
                            "${state.browsingHistoryCount} recent site(s) saved"
                        } else {
                            "No saved browsing history"
                        },
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = if (historyClearedNotice) SunlitPalette.Positive else SunlitPalette.TextSecondary,
                        ),
                    )

                    OutlinedButton(
                        onClick = {
                            onClearBrowsingHistory()
                            historyClearedNotice = true
                        },
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        border = BorderStroke(1.dp, SunlitPalette.BorderStrong),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = SettingsSecondaryButtonContainer,
                            contentColor = SunlitPalette.TextPrimary,
                        ),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = null,
                            tint = SunlitPalette.TextPrimary,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Clear history",
                            style = MaterialTheme.typography.labelMedium.copy(color = SunlitPalette.TextPrimary),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }

            // 5. Network (Mainnet / Devnet)
            SunlitCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = "Network",
                            style = MaterialTheme.typography.titleMedium.copy(color = SunlitPalette.TextPrimary),
                        )
                        Text(
                            text = "Solana cluster for wallet and transaction checks",
                            style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextSecondary),
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SettingsClusterPill(
                            label = "Mainnet",
                            selected = state.selectedCluster == SolanaCluster.MAINNET_BETA,
                            activeColor = SunlitPalette.Positive,
                            activeContainer = SunlitPalette.PositiveSoft,
                            onClick = { onSwitchCluster(SolanaCluster.MAINNET_BETA) },
                        )
                        SettingsClusterPill(
                            label = "Devnet",
                            selected = state.selectedCluster == SolanaCluster.DEVNET,
                            activeColor = SunlitPalette.Warning,
                            activeContainer = SunlitPalette.WarningSoft,
                            onClick = { onSwitchCluster(SolanaCluster.DEVNET) },
                        )
                    }
                }
            }

            // 6. Developer Tools (Debug) OR Quiet Devnet verification entry (Release)
            if (state.isDebugBuild) {
                SunlitCard {
                    SunlitSectionHeader(
                        title = "Developer Tools",
                        icon = Icons.Rounded.Science,
                        iconTint = SunlitPalette.TextSecondary,
                    )

                    SettingsNavigationRow(
                        title = "Test Scenarios",
                        subtitle = "Read-only risk sheets and Devnet transfer check",
                        onClick = onOpenTestScenarios,
                    )

                    HorizontalDivider(color = SunlitPalette.Border)

                    SettingsNavigationRow(
                        title = "Devnet Demo dApp",
                        subtitle = "Open local demo_dapp.html on Devnet",
                        onClick = { onOpenDevnetDemoDapp(BrowserFirewallBridge.DEMO_DAPP_URL) },
                    )
                }
            } else {
                SunlitCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = "Devnet test mode",
                                style = MaterialTheme.typography.titleSmall.copy(color = SunlitPalette.TextPrimary),
                            )
                            Text(
                                text = "Enable Devnet verification tools",
                                style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextSecondary),
                            )
                        }
                        Switch(
                            checked = effectiveDevnetTestMode,
                            onCheckedChange = { enabled ->
                                localDevnetTestMode = enabled
                                onToggleDevnetTestMode?.invoke(enabled)
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = SunlitPalette.Action,
                                uncheckedThumbColor = SunlitPalette.TextSecondary,
                                uncheckedTrackColor = SunlitPalette.SurfaceSubtle,
                            ),
                        )
                    }

                    AnimatedVisibility(visible = effectiveDevnetTestMode) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            HorizontalDivider(color = SunlitPalette.Border)
                            SettingsNavigationRow(
                                title = "Devnet verification",
                                subtitle = "Open read-only risk checks and Devnet transfer flow",
                                onClick = onOpenTestScenarios,
                            )
                            HorizontalDivider(color = SunlitPalette.Border)
                            SettingsNavigationRow(
                                title = "Devnet Demo dApp",
                                subtitle = "Open local Devnet test page",
                                onClick = { onOpenDevnetDemoDapp(BrowserFirewallBridge.DEMO_DAPP_URL) },
                            )
                        }
                    }
                }
            }

            // Footer version label
            Text(
                text = "Gatolana v${state.appVersionLabel}",
                style = MaterialTheme.typography.labelSmall.copy(color = SunlitPalette.TextSecondary),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 4.dp),
            )

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun RegularWebsiteOptionRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RadioButton(
            selected = selected,
            onClick = onClick,
            colors = RadioButtonDefaults.colors(
                selectedColor = SunlitPalette.Action,
                unselectedColor = SunlitPalette.TextSecondary,
            ),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall.copy(color = SunlitPalette.TextPrimary),
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextSecondary),
            )
        }
    }
}

@Composable
private fun SettingsClusterPill(
    label: String,
    selected: Boolean,
    activeColor: Color,
    activeContainer: Color,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = if (selected) activeContainer else SunlitPalette.SurfaceSubtle,
        border = BorderStroke(
            1.dp,
            if (selected) activeColor.copy(alpha = 0.35f) else SunlitPalette.Border,
        ),
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                color = if (selected) activeColor else SunlitPalette.TextSecondary,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            ),
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun SettingsNavigationRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall.copy(color = SunlitPalette.TextPrimary),
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall.copy(color = SunlitPalette.TextSecondary),
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
            contentDescription = title,
            tint = SunlitPalette.TextSecondary,
            modifier = Modifier.size(18.dp),
        )
    }
}

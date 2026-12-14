package app.gatolana.mobile.ui.components

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.QueryStats
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import app.gatolana.mobile.data.CoinGeckoAttribution
import app.gatolana.mobile.data.GatolanaContract
import app.gatolana.mobile.ui.theme.SunlitPalette

internal fun openExternalUrlSafely(
    context: Context,
    uriHandler: androidx.compose.ui.platform.UriHandler,
    url: String,
    customHandler: ((String) -> Unit)? = null,
) {
    if (customHandler != null) {
        customHandler(url)
        return
    }
    val opened = runCatching { uriHandler.openUri(url) }.isSuccess
    if (!opened) {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }
}

/**
 * Compact clickable CoinGecko attribution badge linking to https://www.coingecko.com.
 */
@Composable
fun CoinGeckoAttributionBadge(
    modifier: Modifier = Modifier,
    attribution: CoinGeckoAttribution = CoinGeckoAttribution(),
    dataTier: String? = null,
    onOpenUrl: ((String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val labelText = attribution.text.ifBlank { GatolanaContract.COINGECKO_ATTRIBUTION_TEXT }
    val targetUrl = attribution.url.ifBlank { GatolanaContract.COINGECKO_ATTRIBUTION_URL }

    Surface(
        modifier = modifier
            .semantics {
                contentDescription = "$labelText. Opens $targetUrl"
            }
            .clickable(role = Role.Button) {
                openExternalUrlSafely(context, uriHandler, targetUrl, onOpenUrl)
            },
        shape = RoundedCornerShape(999.dp),
        color = SunlitPalette.SurfaceSubtle,
        border = BorderStroke(1.dp, SunlitPalette.Border),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.QueryStats,
                contentDescription = null,
                tint = SunlitPalette.Positive,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = labelText,
                style = MaterialTheme.typography.labelMedium.copy(
                    color = SunlitPalette.Action,
                    textDecoration = TextDecoration.Underline,
                ),
            )
            if (!dataTier.isNullOrBlank()) {
                val tierLabel = if (dataTier.equals("pro", ignoreCase = true)) "Pro" else "Public"
                Text(
                    text = "· $tierLabel",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = SunlitPalette.TextSecondary,
                    ),
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                contentDescription = null,
                tint = SunlitPalette.Action,
                modifier = Modifier.size(12.dp),
            )
        }
    }
}

/**
 * Full-width sunlit attribution footer for screens displaying market quality or history.
 */
@Composable
fun CoinGeckoAttributionFooter(
    modifier: Modifier = Modifier,
    attribution: CoinGeckoAttribution = CoinGeckoAttribution(),
    dataTier: String? = null,
    fetchedAtIso: String? = null,
    showSafetyDisclaimer: Boolean = true,
    onOpenUrl: ((String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val labelText = attribution.text.ifBlank { GatolanaContract.COINGECKO_ATTRIBUTION_TEXT }
    val targetUrl = attribution.url.ifBlank { GatolanaContract.COINGECKO_ATTRIBUTION_URL }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = SunlitPalette.Surface,
        border = BorderStroke(1.dp, SunlitPalette.Border),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button) {
                        openExternalUrlSafely(context, uriHandler, targetUrl, onOpenUrl)
                    },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.QueryStats,
                        contentDescription = null,
                        tint = SunlitPalette.Positive,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = labelText,
                        style = MaterialTheme.typography.labelLarge.copy(
                            color = SunlitPalette.Action,
                            fontWeight = FontWeight.SemiBold,
                            textDecoration = TextDecoration.Underline,
                        ),
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (!dataTier.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = if (dataTier.equals("pro", ignoreCase = true)) {
                                SunlitPalette.PositiveSoft
                            } else {
                                SunlitPalette.SurfaceSubtle
                            },
                            border = BorderStroke(1.dp, SunlitPalette.Border),
                        ) {
                            Text(
                                text = if (dataTier.equals("pro", ignoreCase = true)) "Pro API" else "Keyless",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = if (dataTier.equals("pro", ignoreCase = true)) {
                                        SunlitPalette.Positive
                                    } else {
                                        SunlitPalette.TextSecondary
                                    },
                                ),
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                        contentDescription = "Open CoinGecko",
                        tint = SunlitPalette.Action,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }

            if (!fetchedAtIso.isNullOrBlank()) {
                Text(
                    text = "Reference snapshot: $fetchedAtIso",
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            if (showSafetyDisclaimer) {
                Text(
                    text = "Market metrics are informational reference data only. Listing on CoinGecko does not guarantee token safety.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

package app.gatolana.mobile.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/**
 * Canonical Gatolana ("The Gate") brand colors matching branding/gatolana-symbol.svg
 * and app/src/main/res/drawable/ic_launcher_foreground.xml.
 */
object GatolanaBrandColors {
    val UpperGate = Color(0xFF2457E6)
    val LowerGate = Color(0xFF1539A8)
    val CyanTip = Color(0xFF54C8FF)
    val CyanHighlight = Color(0xFFA8E5FF)
    val Canvas = Color(0xFFF5F7FB)
    val Wordmark = Color(0xFF111827)
}

private const val CANONICAL_VIEWBOX = 512f
private const val LAUNCH_DURATION_MS = 1800
private const val DIAG_45_UNIT = 0.70710677f

private class GateVectorPaths(
    val upperGate: Path,
    val lowerGate: Path,
    val cyanTipExact: Path,
    val cyanTipTucked: Path,
)

@Composable
private fun rememberGateVectorPaths(): GateVectorPaths = remember {
    GateVectorPaths(
        upperGate = buildCanonicalUpperGatePath(),
        lowerGate = buildCanonicalLowerGatePath(),
        cyanTipExact = buildCanonicalCyanTipExactPath(),
        cyanTipTucked = buildCanonicalCyanTipTuckedPath(),
    )
}

/**
 * Reusable Compose Canvas rendering of the Gatolana ("The Gate") 3-path geometric mark.
 * Crisp from 24dp header icons up to full-screen splash artwork.
 */
@Composable
fun GatolanaSymbolCanvas(
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
) {
    val paths = rememberGateVectorPaths()
    val semanticsModifier = if (contentDescription != null) {
        modifier.semantics { this.contentDescription = contentDescription }
    } else {
        modifier
    }

    Canvas(modifier = semanticsModifier) {
        val side = min(size.width, size.height)
        if (side <= 0f) return@Canvas
        val s = side / CANONICAL_VIEWBOX
        val dx = (size.width - side) / 2f
        val dy = (size.height - side) / 2f

        translate(left = dx, top = dy) {
            scale(scaleX = s, scaleY = s, pivot = Offset.Zero) {
                drawPath(path = paths.upperGate, color = GatolanaBrandColors.UpperGate)
                // Draw tucked cyan tip beneath lower gate for zero subpixel seam at all densities.
                drawPath(path = paths.cyanTipTucked, color = GatolanaBrandColors.CyanTip)
                drawPath(path = paths.lowerGate, color = GatolanaBrandColors.LowerGate)
            }
        }
    }
}

/**
 * Full-screen Gatolana cold-launch choreography overlay (1,800ms total, FastOutSlowInEasing,
 * no bounce, no spin, no slogan, no spinner):
 * - 0-200ms:    #F5F7FB canvas; upperGate & lowerGate fade in offset +/-14dp along the 45 deg axis.
 * - 200-600ms:  Both blue gate wings glide closed into the G preserving the 45 deg slit.
 * - 600-1000ms: Electric Cyan (#54C8FF) tip glides horizontally from the right into the crossbar.
 * - 1000-1300ms: Subtle highlight settles calmly on the docked cyan tip.
 * - 1300-1600ms: #111827 "Gatolana" wordmark fades in while sliding up 8dp -> 0dp.
 * - 1600-1800ms: Overlay fades out smoothly to reveal the already-loaded Home screen.
 */
@Composable
fun GatolanaLaunchOverlay(
    visible: Boolean,
    onFinished: () -> Unit,
    modifier: Modifier = Modifier,
    symbolSize: Dp = 108.dp,
) {
    if (!visible) return

    val currentOnFinished by rememberUpdatedState(onFinished)
    val masterProgress = remember { Animatable(0f) }
    val paths = rememberGateVectorPaths()
    val density = LocalDensity.current

    LaunchedEffect(visible) {
        masterProgress.snapTo(0f)
        masterProgress.animateTo(
            targetValue = 1f,
            animationSpec = tween(
                durationMillis = LAUNCH_DURATION_MS,
                easing = LinearEasing,
            ),
        )
        currentOnFinished()
    }

    val elapsedMs = masterProgress.value * LAUNCH_DURATION_MS.toFloat()

    // 0-200ms: wings fade in
    val wingsAlpha = easedSegment(elapsedMs, startMs = 0f, endMs = 200f)

    // 200-600ms: wings glide closed from +/-14dp along 45 deg axis -> 0dp
    val gateCloseProgress = easedSegment(elapsedMs, startMs = 200f, endMs = 600f)
    val separationPx = with(density) { 14.dp.toPx() } * (1f - gateCloseProgress)
    val diagShiftPx = separationPx * DIAG_45_UNIT

    // 600-1000ms: cyan tip glides horizontally from right into place on the crossbar
    val cyanSlideProgress = easedSegment(elapsedMs, startMs = 600f, endMs = 1000f)
    val cyanAlpha = easedSegment(elapsedMs, startMs = 600f, endMs = 760f)

    // 1000-1300ms: subtle highlight settles calmly on the cyan tip
    val highlightPhase = linearSegment(elapsedMs, startMs = 1000f, endMs = 1300f)
    val highlightPulse = if (highlightPhase > 0f && highlightPhase < 1f) {
        sin(highlightPhase * PI).toFloat()
    } else {
        0f
    }

    // 1300-1600ms: "Gatolana" wordmark fades in + rises 8dp -> 0dp
    val wordmarkProgress = easedSegment(elapsedMs, startMs = 1300f, endMs = 1600f)
    val wordmarkOffsetYPx = with(density) { 8.dp.toPx() } * (1f - wordmarkProgress)

    // 1600-1800ms: overlay fades out to reveal Home
    val fadeOutProgress = easedSegment(elapsedMs, startMs = 1600f, endMs = 1800f)
    val overlayAlpha = 1f - fadeOutProgress

    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer { alpha = overlayAlpha }
            .background(GatolanaBrandColors.Canvas)
            .semantics { contentDescription = "Gatolana" },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Canvas(modifier = Modifier.size(symbolSize)) {
                drawAnimatedGateMark(
                    paths = paths,
                    wingsAlpha = wingsAlpha,
                    diagShiftPx = diagShiftPx,
                    cyanSlideProgress = cyanSlideProgress,
                    cyanAlpha = cyanAlpha,
                    highlightPulse = highlightPulse,
                )
            }

            Spacer(modifier = Modifier.height(18.dp))

            Text(
                text = "Gatolana",
                color = GatolanaBrandColors.Wordmark,
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.Bold,
                fontSize = 26.sp,
                letterSpacing = (-0.5).sp,
                modifier = Modifier.graphicsLayer {
                    alpha = wordmarkProgress
                    translationY = wordmarkOffsetYPx
                },
            )
        }
    }
}

private fun DrawScope.drawAnimatedGateMark(
    paths: GateVectorPaths,
    wingsAlpha: Float,
    diagShiftPx: Float,
    cyanSlideProgress: Float,
    cyanAlpha: Float,
    highlightPulse: Float,
) {
    val side = min(size.width, size.height)
    if (side <= 0f) return
    val s = side / CANONICAL_VIEWBOX
    val baseX = (size.width - side) / 2f
    val baseY = (size.height - side) / 2f

    // Upper gate wing: starts offset up-left along 45 deg axis
    if (wingsAlpha > 0f) {
        translate(left = baseX - diagShiftPx, top = baseY - diagShiftPx) {
            scale(scaleX = s, scaleY = s, pivot = Offset.Zero) {
                drawPath(
                    path = paths.upperGate,
                    color = GatolanaBrandColors.UpperGate,
                    alpha = wingsAlpha,
                )
            }
        }
    }

    val cyanColor = if (highlightPulse > 0f) {
        lerp(GatolanaBrandColors.CyanTip, GatolanaBrandColors.CyanHighlight, 0.42f * highlightPulse)
    } else {
        GatolanaBrandColors.CyanTip
    }
    val cyanDocked = cyanSlideProgress >= 0.995f

    // Once docked, draw tucked cyan beneath lower gate for zero seam.
    if (cyanDocked && cyanAlpha > 0f) {
        translate(left = baseX + diagShiftPx, top = baseY + diagShiftPx) {
            scale(scaleX = s, scaleY = s, pivot = Offset.Zero) {
                drawPath(
                    path = paths.cyanTipTucked,
                    color = cyanColor,
                    alpha = cyanAlpha,
                )
            }
        }
    }

    // Lower gate wing: starts offset down-right along 45 deg axis
    if (wingsAlpha > 0f) {
        translate(left = baseX + diagShiftPx, top = baseY + diagShiftPx) {
            scale(scaleX = s, scaleY = s, pivot = Offset.Zero) {
                drawPath(
                    path = paths.lowerGate,
                    color = GatolanaBrandColors.LowerGate,
                    alpha = wingsAlpha,
                )
            }
        }
    }

    // While gliding in from the right (600-1000ms), draw exact crescent on top.
    if (!cyanDocked && cyanAlpha > 0f) {
        val cyanShiftUnits = 168f * (1f - cyanSlideProgress)
        translate(
            left = baseX + diagShiftPx + cyanShiftUnits * s,
            top = baseY + diagShiftPx,
        ) {
            scale(scaleX = s, scaleY = s, pivot = Offset.Zero) {
                drawPath(
                    path = paths.cyanTipExact,
                    color = cyanColor,
                    alpha = cyanAlpha,
                )
            }
        }
    }

    // Subtle soft highlight halo on cyan tip during 1000-1300ms settle phase.
    if (highlightPulse > 0f) {
        val haloCenter = Offset(
            x = baseX + 264f * s,
            y = baseY + 284f * s,
        )
        val haloRadius = 64f * s
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    GatolanaBrandColors.CyanTip.copy(alpha = 0.22f * highlightPulse),
                    GatolanaBrandColors.CyanTip.copy(alpha = 0f),
                ),
                center = haloCenter,
                radius = haloRadius,
            ),
            radius = haloRadius,
            center = haloCenter,
        )
    }
}

private fun linearSegment(elapsedMs: Float, startMs: Float, endMs: Float): Float {
    if (elapsedMs <= startMs) return 0f
    if (elapsedMs >= endMs) return 1f
    return ((elapsedMs - startMs) / (endMs - startMs)).coerceIn(0f, 1f)
}

private fun easedSegment(elapsedMs: Float, startMs: Float, endMs: Float): Float {
    val raw = linearSegment(elapsedMs, startMs, endMs)
    if (raw <= 0f) return 0f
    if (raw >= 1f) return 1f
    return FastOutSlowInEasing.transform(raw)
}

/**
 * Canonical 512x512 upper-gate path (#2457E6) matching branding/gatolana-symbol.svg.
 */
private fun buildCanonicalUpperGatePath(): Path = Path().apply {
    moveTo(111.18f, 410.83f)
    cubicTo(64.12f, 366.80f, 39.63f, 303.76f, 44.64f, 239.51f)
    cubicTo(49.65f, 175.26f, 83.62f, 116.78f, 136.94f, 80.59f)
    cubicTo(190.26f, 44.40f, 257.15f, 34.42f, 318.71f, 53.49f)
    cubicTo(380.27f, 72.55f, 429.82f, 118.58f, 453.36f, 178.57f)
    cubicTo(455.40f, 183.79f, 454.74f, 189.69f, 451.58f, 194.32f)
    cubicTo(448.42f, 198.96f, 443.17f, 201.73f, 437.57f, 201.73f)
    lineTo(380.74f, 201.73f)
    cubicTo(372.56f, 201.73f, 364.95f, 197.51f, 360.61f, 190.57f)
    cubicTo(341.64f, 160.25f, 310.45f, 139.65f, 275.11f, 134.11f)
    cubicTo(239.77f, 128.56f, 203.77f, 138.63f, 176.43f, 161.70f)
    cubicTo(149.10f, 184.76f, 133.11f, 218.56f, 132.63f, 254.32f)
    cubicTo(132.14f, 290.09f, 147.20f, 324.31f, 173.90f, 348.11f)
    close()
}

/**
 * Canonical 512x512 lower-gate path (#1539A8) matching branding/gatolana-symbol.svg.
 */
private fun buildCanonicalLowerGatePath(): Path = Path().apply {
    moveTo(297.55f, 250.91f)
    lineTo(448.87f, 250.91f)
    cubicTo(454.04f, 250.91f, 458.99f, 253.06f, 462.51f, 256.85f)
    cubicTo(466.04f, 260.63f, 467.84f, 265.71f, 467.48f, 270.88f)
    cubicTo(463.85f, 322.49f, 441.47f, 370.99f, 404.56f, 407.24f)
    cubicTo(367.65f, 443.50f, 318.76f, 465.00f, 267.09f, 467.71f)
    cubicTo(215.42f, 470.42f, 164.55f, 454.14f, 124.06f, 421.94f)
    lineTo(187.42f, 358.57f)
    cubicTo(215.62f, 377.42f, 250.33f, 383.84f, 283.40f, 376.30f)
    cubicTo(316.47f, 368.77f, 344.98f, 347.96f, 362.23f, 318.75f)
    lineTo(259.39f, 318.75f)
    cubicTo(253.03f, 295.69f, 272.96f, 254.30f, 297.55f, 250.91f)
    close()
}

/**
 * Exact crescent cyan-tip path (#54C8FF) drawn while gliding into the crossbar.
 */
private fun buildCanonicalCyanTipExactPath(): Path = Path().apply {
    moveTo(297.55f, 250.91f)
    cubicTo(272.96f, 254.30f, 253.03f, 295.69f, 259.39f, 318.75f)
    cubicTo(245.82f, 318.75f, 235.65f, 309.25f, 235.65f, 289.58f)
    cubicTo(235.65f, 252.95f, 256.00f, 250.91f, 297.55f, 250.91f)
    close()
}

/**
 * Seam-free cyan-tip path tucked 2px behind lower-gate once docked or rendered statically.
 */
private fun buildCanonicalCyanTipTuckedPath(): Path = Path().apply {
    moveTo(299.55f, 250.91f)
    lineTo(299.55f, 318.75f)
    lineTo(259.39f, 318.75f)
    cubicTo(245.82f, 318.75f, 235.65f, 309.25f, 235.65f, 289.58f)
    cubicTo(235.65f, 252.95f, 256.00f, 250.91f, 297.55f, 250.91f)
    close()
}

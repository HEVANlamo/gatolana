package app.gatolana.mobile.ui.theme

import androidx.compose.runtime.Composable

/**
 * Compatibility alias delegating the scaffold entrypoint directly to [SunlitTheme].
 */
@Composable
fun GatolanaTheme(
    darkTheme: Boolean = false,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    SunlitTheme(content = content)
}

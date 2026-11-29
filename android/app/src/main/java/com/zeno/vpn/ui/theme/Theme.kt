package com.zeno.vpn.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val ZenoDarkColorScheme = darkColorScheme(
    primary = NeonCyan,
    onPrimary = SpaceBlack,
    secondary = CyberPurple,
    onSecondary = TextPrimary,
    tertiary = ElectricBlue,
    background = SpaceBlack,
    onBackground = TextPrimary,
    surface = CardSurface,
    onSurface = TextPrimary,
    surfaceVariant = DeepNavy,
    onSurfaceVariant = TextSecondary,
    error = StatusError,
    onError = TextPrimary,
    outline = GlassBorderSubtle
)

@Composable
fun ZenoVpnTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = ZenoDarkColorScheme,
        typography = ZenoTypography,
        content = content
    )
}

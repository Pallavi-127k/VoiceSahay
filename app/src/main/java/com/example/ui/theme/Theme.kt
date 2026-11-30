package com.example.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

private val LightColorScheme = lightColorScheme(
    primary = CivicTeal,
    onPrimary = Color.White,
    primaryContainer = CivicTealContainer,
    onPrimaryContainer = OnCivicTealContainer,
    secondary = SaffronVoice,
    onSecondary = Color.White,
    secondaryContainer = SaffronContainer,
    onSecondaryContainer = OnSaffronContainer,
    tertiary = EmeraldConfirm,
    onTertiary = Color.White,
    tertiaryContainer = EmeraldContainer,
    onTertiaryContainer = OnEmeraldContainer,
    background = WarmIvory,
    onBackground = DeepNavyInk,
    surface = CardPaper,
    onSurface = DeepNavyInk,
    surfaceVariant = SoftParchment,
    onSurfaceVariant = MutedSlate,
    outline = WarmOutline,
    outlineVariant = WarmOutline.copy(alpha = 0.55f),
    error = AlertCoral,
    onError = Color.White,
    errorContainer = AlertCoralContainer,
    onErrorContainer = Color(0xFF450A0A)
)

private val DarkColorScheme = darkColorScheme(
    primary = DarkTeal,
    onPrimary = Color(0xFF04262E),
    primaryContainer = DarkTealContainer,
    onPrimaryContainer = OnDarkTealContainer,
    secondary = DarkSaffron,
    onSecondary = Color(0xFF3E1800),
    secondaryContainer = DarkSaffronContainer,
    onSecondaryContainer = OnDarkSaffronContainer,
    tertiary = DarkEmerald,
    onTertiary = Color(0xFF042E19),
    tertiaryContainer = DarkEmeraldContainer,
    onTertiaryContainer = OnDarkEmeraldContainer,
    background = DarkBg,
    onBackground = DarkInk,
    surface = DarkSurface,
    onSurface = DarkInk,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkMuted,
    outline = DarkOutline,
    outlineVariant = DarkOutline.copy(alpha = 0.6f),
    error = Color(0xFFF87171),
    onError = Color(0xFF450A0A),
    errorContainer = Color(0xFF7F1D1D),
    onErrorContainer = Color(0xFFFEE2E2)
)

private val VoiceSahayShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(30.dp)
)

@Composable
fun VoiceSahayTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = VoiceSahayTypography,
        shapes = VoiceSahayShapes,
        content = content
    )
}

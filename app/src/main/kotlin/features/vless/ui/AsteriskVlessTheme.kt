// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package features.vless.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.theme.MiuixTheme
import ui.isInDarkTheme
import top.yukonga.miuix.kmp.theme.Colors as MiuixColors

@Immutable
data class AsteriskVlessColors(
    val isDark: Boolean,
    /** Moss green. Means "on" or "selected", and marks things that can be tapped. */
    val accent: Color,
    val onAccent: Color,
    /** Behind the status area while connected. */
    val accentWash: Color,
    val warning: Color,
    val danger: Color,
    val background: Color,
    val sheet: Color,
    val panel: Color,
    val control: Color,
    val ink: Color,
    val muted: Color,
    val faint: Color,
    val line: Color,
)

// Background stays pure black so OLED pixels are off.
private val DarkColors = AsteriskVlessColors(
    isDark = true,
    accent = Color(0xFF86C29A),
    onAccent = Color(0xFF0B2013),
    accentWash = Color(0xFF10231A),
    warning = Color(0xFFD9A441),
    danger = Color(0xFFE88577),
    background = Color(0xFF000000),
    sheet = Color(0xFF121512),
    panel = Color(0xFF161A17),
    control = Color(0xFF252A26),
    ink = Color(0xFFE8ECE7),
    muted = Color(0xFF9DA79F),
    faint = Color(0xFF727C74),
    line = Color(0xFF242925),
)

private val LightColors = AsteriskVlessColors(
    isDark = false,
    accent = Color(0xFF356B4B),
    onAccent = Color(0xFFFFFFFF),
    accentWash = Color(0xFFDDE9DD),
    warning = Color(0xFF8A5A00),
    danger = Color(0xFFB3372B),
    background = Color(0xFFF6F7F3),
    sheet = Color(0xFFFBFCF9),
    panel = Color(0xFFECEFE8),
    control = Color(0xFFE1E5DC),
    ink = Color(0xFF1D231F),
    muted = Color(0xFF59635C),
    faint = Color(0xFF7D877F),
    line = Color(0xFFDFE3DA),
)

private val DarkMaterialScheme = darkColorScheme(
    primary = DarkColors.accent,
    onPrimary = DarkColors.onAccent,
    secondary = DarkColors.accent,
    onSecondary = DarkColors.onAccent,
    error = DarkColors.danger,
    background = DarkColors.background,
    onBackground = DarkColors.ink,
    surface = DarkColors.background,
    onSurface = DarkColors.ink,
    surfaceVariant = DarkColors.control,
    onSurfaceVariant = DarkColors.muted,
    surfaceContainerLowest = DarkColors.background,
    surfaceContainerLow = DarkColors.sheet,
    surfaceContainer = DarkColors.panel,
    surfaceContainerHigh = DarkColors.sheet,
    surfaceContainerHighest = DarkColors.control,
    outline = DarkColors.faint,
    outlineVariant = DarkColors.line,
)

private val LightMaterialScheme = lightColorScheme(
    primary = LightColors.accent,
    onPrimary = LightColors.onAccent,
    secondary = LightColors.accent,
    onSecondary = LightColors.onAccent,
    error = LightColors.danger,
    background = LightColors.background,
    onBackground = LightColors.ink,
    surface = LightColors.background,
    onSurface = LightColors.ink,
    surfaceVariant = LightColors.control,
    onSurfaceVariant = LightColors.muted,
    surfaceContainerLowest = LightColors.background,
    surfaceContainerLow = LightColors.sheet,
    surfaceContainer = LightColors.panel,
    surfaceContainerHigh = LightColors.sheet,
    surfaceContainerHighest = LightColors.control,
    outline = LightColors.faint,
    outlineVariant = LightColors.line,
)

/** Digits of equal width, so changing numbers don't shift the text around them. */
private const val TabularNumbers = "tnum"

// The phone's own font throughout, so the app follows whatever the user has set.
private val VlessTypography = Typography(
    displaySmall = TextStyle(fontWeight = FontWeight.Medium, fontSize = 34.sp, lineHeight = 40.sp, letterSpacing = (-0.4).sp),
    titleLarge = TextStyle(fontWeight = FontWeight.Medium, fontSize = 24.sp, lineHeight = 30.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 16.sp, lineHeight = 22.sp),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontFeatureSettings = TabularNumbers),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontFeatureSettings = TabularNumbers),
    bodySmall = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontFeatureSettings = TabularNumbers),
    labelLarge = TextStyle(fontWeight = FontWeight.Medium, fontSize = 15.sp, lineHeight = 20.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp),
)

val LocalVlessColors = staticCompositionLocalOf { DarkColors }

@Composable
fun AsteriskVlessTheme(
    darkTheme: Boolean = isInDarkTheme(),
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalVlessColors provides if (darkTheme) DarkColors else LightColors) {
        // The remaining Miuix sheets and dialogs take the same colors.
        MiuixTheme(
            colors = MiuixTheme.colorScheme.with(LocalVlessColors.current),
            textStyles = MiuixTheme.textStyles,
        ) {
            MaterialTheme(
                colorScheme = if (darkTheme) DarkMaterialScheme else LightMaterialScheme,
                typography = VlessTypography,
                content = content,
            )
        }
    }
}

private fun MiuixColors.with(colors: AsteriskVlessColors): MiuixColors = copy(
    primary = colors.accent,
    onPrimary = colors.onAccent,
    primaryVariant = colors.accent,
    onPrimaryVariant = colors.onAccent,
    error = colors.danger,
    background = colors.sheet,
    onBackground = colors.ink,
    onBackgroundVariant = colors.muted,
    surface = colors.background,
    onSurface = colors.ink,
    surfaceVariant = colors.panel,
    onSurfaceSecondary = colors.muted,
    onSurfaceVariantSummary = colors.muted,
    onSurfaceVariantActions = colors.muted,
    surfaceContainer = colors.panel,
    onSurfaceContainer = colors.ink,
    onSurfaceContainerVariant = colors.muted,
    surfaceContainerHigh = colors.control,
    onSurfaceContainerHigh = colors.ink,
    surfaceContainerHighest = colors.control,
    onSurfaceContainerHighest = colors.ink,
    secondaryContainer = colors.control,
    onSecondaryContainer = colors.muted,
    dividerLine = colors.line,
    outline = colors.faint,
)

@Composable
fun rememberBatterySaverEnabled(): Boolean {
    val context = LocalContext.current
    val powerManager = remember(context) {
        context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    }
    var powerSaveMode by remember(powerManager) {
        mutableStateOf(powerManager?.isPowerSaveMode == true)
    }
    DisposableEffect(context, powerManager) {
        if (powerManager == null) {
            return@DisposableEffect onDispose {}
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                powerSaveMode = powerManager.isPowerSaveMode
            }
        }
        val filter = IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            context.registerReceiver(receiver, filter)
        }
        onDispose {
            try {
                context.unregisterReceiver(receiver)
            } catch (_: IllegalArgumentException) {
            }
        }
    }
    return powerSaveMode
}

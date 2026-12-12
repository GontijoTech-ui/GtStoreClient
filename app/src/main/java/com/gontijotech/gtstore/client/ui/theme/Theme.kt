package com.gontijotech.gtstore.client.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.gontijotech.gtstore.client.R

object GTColors {
    val ObsidianDeep = Color(0xFF030408)
    val ObsidianBase = Color(0xFF05070C)
    val CobaltGlowTop = Color(0xFF0B192E)
    val SurfaceCard = Color(0xE60E1523)
    val SurfaceCardSolid = Color(0xFF0E1523)
    val SurfaceInner = Color(0xFF080C14)
    val SurfaceElevated = Color(0xFF141D2E)
    val BorderSubtle = Color(0xFF1E2C45)
    val BorderHighlight = Color(0x553B9EFF)

    val CobaltPrimary = Color(0xFF0070D1)
    val CobaltBright = Color(0xFF3B9EFF)
    val CobaltSoft = Color(0xFF64B5F6)
    val CobaltMutedBg = Color(0x280070D1)

    val TextPrimary = Color(0xFFF0F4F8)
    val TextSecondary = Color(0xFFC4D1E3)
    val TextMuted = Color(0xFF828C9A)

    val Emerald = Color(0xFF30D158)
    val Amber = Color(0xFFFF9F0A)
    val Crimson = Color(0xFFFF453A)
    val WhatsAppGreen = Color(0xFF25D366)
}

val SpaceGroteskFamily = FontFamily(
    Font(R.font.space_grotesk, FontWeight.Normal),
    Font(R.font.space_grotesk, FontWeight.Medium),
    Font(R.font.space_grotesk, FontWeight.SemiBold),
    Font(R.font.space_grotesk, FontWeight.Bold)
)

val PlusJakartaSansFamily = FontFamily(
    Font(R.font.plus_jakarta_sans, FontWeight.Normal),
    Font(R.font.plus_jakarta_sans, FontWeight.Medium),
    Font(R.font.plus_jakarta_sans, FontWeight.SemiBold),
    Font(R.font.plus_jakarta_sans, FontWeight.Bold)
)

val JetBrainsMonoFamily = FontFamily(
    Font(R.font.jetbrains_mono, FontWeight.Normal),
    Font(R.font.jetbrains_mono, FontWeight.Medium),
    Font(R.font.jetbrains_mono, FontWeight.Bold)
)

private val GTObsidianColorScheme = darkColorScheme(
    primary = GTColors.CobaltPrimary,
    onPrimary = Color.White,
    primaryContainer = GTColors.CobaltMutedBg,
    onPrimaryContainer = GTColors.CobaltSoft,
    secondary = GTColors.Emerald,
    onSecondary = Color(0xFF041B0C),
    tertiary = GTColors.Amber,
    background = GTColors.ObsidianBase,
    onBackground = GTColors.TextPrimary,
    surface = GTColors.SurfaceCardSolid,
    onSurface = GTColors.TextPrimary,
    surfaceVariant = GTColors.SurfaceElevated,
    onSurfaceVariant = GTColors.TextSecondary,
    outline = GTColors.BorderSubtle,
    error = GTColors.Crimson,
    onError = Color.White
)

val GTStoreTypography = Typography(
    headlineMedium = TextStyle(
        fontFamily = SpaceGroteskFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 21.sp,
        lineHeight = 27.sp
    ),
    titleLarge = TextStyle(
        fontFamily = SpaceGroteskFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 18.sp,
        lineHeight = 24.sp
    ),
    titleMedium = TextStyle(
        fontFamily = SpaceGroteskFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 15.sp,
        lineHeight = 20.sp
    ),
    titleSmall = TextStyle(
        fontFamily = SpaceGroteskFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 18.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = PlusJakartaSansFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = PlusJakartaSansFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 19.sp
    ),
    bodySmall = TextStyle(
        fontFamily = PlusJakartaSansFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 16.sp
    ),
    labelLarge = TextStyle(
        fontFamily = SpaceGroteskFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 13.sp,
        letterSpacing = 0.5.sp
    ),
    labelMedium = TextStyle(
        fontFamily = PlusJakartaSansFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 11.sp,
        letterSpacing = 0.4.sp
    ),
    labelSmall = TextStyle(
        fontFamily = JetBrainsMonoFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 10.sp
    )
)

@Composable
fun GTStoreTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = GTObsidianColorScheme,
        typography = GTStoreTypography,
        content = content
    )
}

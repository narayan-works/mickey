package com.pixmickey.phone.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pixmickey.phone.R

val PixMickeyFontFamily = FontFamily(
    Font(resId = R.font.sf_pro_rounded_regular, weight = FontWeight.Normal),
    Font(resId = R.font.sf_pro_rounded_medium, weight = FontWeight.Medium),
    Font(resId = R.font.sf_pro_rounded_semibold, weight = FontWeight.SemiBold)
)

object PixMickeyColors {
    val BgCanvas = Color(0xFF141414)
    val BgPrimary = Color(0xFF141414)
    val BgSurface = Color(0xFF222224)
    val BgCard = Color(0xFF1C1C1E)

    // Transcript word trail hierarchy on dark canvas
    val WordLatest = Color(0xFFFFFFFF)
    val WordPrev1 = Color(0xFFBFBFBF)
    val WordPrev2 = Color(0xFF969EA8)
    val WordOlder = Color(0xFF747C87)
    val WordRaw = Color(0xFFB59A9A)
    val WordRefined = Color(0xFFF3F5F8)

    // Greens & muted error/idle grays
    val GreenBright = Color(0xFF42BD49)
    val GreenDark = Color(0xFF33993A)
    val MutedErrorDot = Color(0xFF5F6772)
    val MutedErrorText = Color(0xFF68707B)
    val DividerIdle = Color(0xFF68707B)

    // PIN Sheet
    val PinBackdrop = Color(0xF5141414)
    val PinSub = Color(0xFFA7AFB9)
    val PinUnderline = Color(0x3DFFFFFF)
    val PinCancel = Color(0xFF747C87)

    // Legacy aliases kept for any callers
    val TextPrimary = WordLatest
    val TextSecondary = WordPrev2
    val TextMuted = WordOlder
    val BorderSubtle = Color(0x14FFFFFF)
    val AccentBlue = Color(0xFF364CE4)
    val AccentGreen = GreenBright

    val RadiusSm = 4.dp
    val RadiusMd = 8.dp
}

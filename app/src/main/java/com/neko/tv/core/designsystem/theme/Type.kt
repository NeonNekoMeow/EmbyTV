package com.neko.tv.core.designsystem.theme

import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.tv.material3.Typography
import com.neko.tv.R

/**
 * HarmonyOS Sans SC is the single app typeface (Regular / Medium / Bold shipped under
 * `res/font/`, full Simplified + Traditional Chinese and Japanese kana coverage). Missing
 * weights resolve to the nearest shipped weight; unsupported scripts fall back to the
 * platform fallback chain. Fonts are used unmodified under the HarmonyOS Sans Fonts License
 * Agreement (see `assets/licenses/HARMONYOS_SANS_LICENSE.txt` and the in-app licenses dialog).
 */
val HarmonyOsFontFamily = FontFamily(
    Font(R.font.harmonyos_sans_sc_regular, FontWeight.Normal),
    Font(R.font.harmonyos_sans_sc_medium, FontWeight.Medium),
    Font(R.font.harmonyos_sans_sc_bold, FontWeight.Bold),
)

private fun Typography.withFontFamily(fontFamily: FontFamily): Typography = copy(
    displayLarge = displayLarge.copy(fontFamily = fontFamily),
    displayMedium = displayMedium.copy(fontFamily = fontFamily),
    displaySmall = displaySmall.copy(fontFamily = fontFamily),
    headlineLarge = headlineLarge.copy(fontFamily = fontFamily),
    headlineMedium = headlineMedium.copy(fontFamily = fontFamily),
    headlineSmall = headlineSmall.copy(fontFamily = fontFamily),
    titleLarge = titleLarge.copy(fontFamily = fontFamily),
    titleMedium = titleMedium.copy(fontFamily = fontFamily),
    titleSmall = titleSmall.copy(fontFamily = fontFamily),
    bodyLarge = bodyLarge.copy(fontFamily = fontFamily),
    bodyMedium = bodyMedium.copy(fontFamily = fontFamily),
    bodySmall = bodySmall.copy(fontFamily = fontFamily),
    labelLarge = labelLarge.copy(fontFamily = fontFamily),
    labelMedium = labelMedium.copy(fontFamily = fontFamily),
    labelSmall = labelSmall.copy(fontFamily = fontFamily),
)

/**
 * TV Material 3 typography. The default scale is already tuned for 10-foot viewing distance;
 * every role uses [HarmonyOsFontFamily].
 */
val EmbyTvTypography = Typography().withFontFamily(HarmonyOsFontFamily)

package fr.messenfeur.designsystem

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Google Sans Flex, the Material 3 Expressive typeface. Interface text uses fully rounded
 * terminals (ROND 100); message bodies and other running text keep plain terminals (ROND 0),
 * which read better in long lines.
 */
private fun googleSansFlex(roundness: Float): FontFamily = FontFamily(
    listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold, FontWeight.ExtraBold).map { weight ->
        Font(
            resId = R.font.google_sans_flex,
            weight = weight,
            variationSettings = FontVariation.Settings(
                FontVariation.weight(weight.weight),
                FontVariation.Setting("ROND", roundness),
            ),
        )
    },
)

val RoundedSans: FontFamily = googleSansFlex(roundness = 100f)
val TextSans: FontFamily = googleSansFlex(roundness = 0f)

private val base = Typography()

private fun TextStyle.rounded(weight: FontWeight) = copy(fontFamily = RoundedSans, fontWeight = weight)
private fun TextStyle.text() = copy(fontFamily = TextSans)

val MessenfeurTypography = Typography(
    displayLarge = base.displayLarge.rounded(FontWeight.Bold),
    displayMedium = base.displayMedium.rounded(FontWeight.Bold),
    displaySmall = base.displaySmall.rounded(FontWeight.SemiBold),
    headlineLarge = base.headlineLarge.rounded(FontWeight.SemiBold),
    headlineMedium = base.headlineMedium.rounded(FontWeight.SemiBold),
    headlineSmall = base.headlineSmall.rounded(FontWeight.SemiBold),
    titleLarge = base.titleLarge.rounded(FontWeight.SemiBold),
    titleMedium = base.titleMedium.rounded(FontWeight.SemiBold),
    titleSmall = base.titleSmall.rounded(FontWeight.Medium),
    bodyLarge = base.bodyLarge.text(),
    bodyMedium = base.bodyMedium.text(),
    bodySmall = base.bodySmall.text(),
    labelLarge = base.labelLarge.rounded(FontWeight.Medium),
    labelMedium = base.labelMedium.rounded(FontWeight.Medium),
    labelSmall = base.labelSmall.rounded(FontWeight.Medium),
)

/** Text inside message bubbles: slightly larger than body text, as in other messaging apps. */
val BubbleTextStyle = TextStyle(fontFamily = TextSans, fontSize = 16.sp, lineHeight = 22.sp)

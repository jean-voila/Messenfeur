package fr.messenfeur.designsystem

import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

enum class TypefaceChoice {
    GoogleSansFlex,
    BricolageGrotesque,
    Outfit,
}

private val base = Typography()
private val roleWeights = listOf(400, 500, 600, 700, 800)

fun messenfeurTypography(choice: TypefaceChoice, weight: Int): Typography {
    val offset = weight.coerceIn(300, 700) - 400
    val text = variableFamily(choice, offset, 0f)
    val display = if (choice == TypefaceChoice.GoogleSansFlex) variableFamily(choice, offset, 100f) else text
    fun TextStyle.display(weight: FontWeight) = copy(fontFamily = display, fontWeight = weight)
    fun TextStyle.body() = copy(fontFamily = text)
    return Typography(
        displayLarge = base.displayLarge.display(FontWeight.Bold),
        displayMedium = base.displayMedium.display(FontWeight.Bold),
        displaySmall = base.displaySmall.display(FontWeight.SemiBold),
        headlineLarge = base.headlineLarge.display(FontWeight.Bold),
        headlineMedium = base.headlineMedium.display(FontWeight.SemiBold),
        headlineSmall = base.headlineSmall.display(FontWeight.SemiBold),
        titleLarge = base.titleLarge.display(FontWeight.Bold),
        titleMedium = base.titleMedium.display(FontWeight.SemiBold),
        titleSmall = base.titleSmall.display(FontWeight.Medium),
        bodyLarge = base.bodyLarge.body(),
        bodyMedium = base.bodyMedium.body(),
        bodySmall = base.bodySmall.body(),
        labelLarge = base.labelLarge.display(FontWeight.Medium),
        labelMedium = base.labelMedium.display(FontWeight.Medium),
        labelSmall = base.labelSmall.display(FontWeight.Medium),
    )
}

private fun variableFamily(choice: TypefaceChoice, offset: Int, roundness: Float): FontFamily = FontFamily(
    roleWeights.map { weight ->
        val maxWeight = if (choice == TypefaceChoice.BricolageGrotesque) 800 else 900
        val actual = (weight + offset).coerceIn(200, maxWeight)
        val axis = FontVariation.weight(actual)
        val settings = if (choice == TypefaceChoice.GoogleSansFlex) {
            FontVariation.Settings(axis, FontVariation.Setting("ROND", roundness))
        } else {
            FontVariation.Settings(axis)
        }
        Font(
            resId = when (choice) {
                TypefaceChoice.GoogleSansFlex -> R.font.google_sans_flex
                TypefaceChoice.BricolageGrotesque -> R.font.bricolage_grotesque
                TypefaceChoice.Outfit -> R.font.outfit
            },
            weight = FontWeight(weight),
            variationSettings = settings,
        )
    },
)

/**
 * The text of message bubbles and of the composer, in every conversation: Inter, a contemporary
 * grotesque drawn for screens, whatever typeface the rest of the interface uses. Its optical size
 * follows the text size and the weight follows the person's choice in Settings.
 */
fun bubbleTextStyle(weight: Int): TextStyle {
    val offset = weight.coerceIn(300, 700) - 400
    val family = FontFamily(
        roleWeights.map { role ->
            Font(
                resId = R.font.inter,
                weight = FontWeight(role),
                variationSettings = FontVariation.Settings(
                    FontVariation.weight((role + offset).coerceIn(100, 900)),
                    FontVariation.Setting("opsz", BUBBLE_SIZE),
                ),
            )
        },
    )
    return TextStyle(
        fontFamily = family,
        fontWeight = FontWeight.Normal,
        fontSize = BUBBLE_SIZE.sp,
        lineHeight = 22.sp,
        letterSpacing = (-0.15).sp,
    )
}

private const val BUBBLE_SIZE = 16.5f

val LocalBubbleTextStyle = staticCompositionLocalOf { bubbleTextStyle(400) }

val BubbleTextStyle: TextStyle
    @Composable @ReadOnlyComposable get() = LocalBubbleTextStyle.current

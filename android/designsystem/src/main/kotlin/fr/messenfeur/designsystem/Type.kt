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
    /** The default. */
    MessenfeurUI,
    GoogleSansFlex,
    BricolageGrotesque,
    Outfit,
}

private val base = Typography()
private val roleWeights = listOf(400, 500, 600, 700, 800)

fun messenfeurTypography(choice: TypefaceChoice, weight: Int): Typography {
    val offset = weight.coerceIn(300, 700) - 400
    val text = variableFamily(choice, offset)
    val display = if (choice == TypefaceChoice.GoogleSansFlex) variableFamily(choice, offset, roundness = 100f) else text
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

/**
 * A variable family of [choice] whose roles are moved by [offset] from their nominal weight.
 * Google Sans Flex takes a roundness (its ROND axis, 0 to 100); [opticalSize] sets the optical
 * size of the typefaces that have one, for text drawn at a known size.
 */
private fun variableFamily(choice: TypefaceChoice, offset: Int, roundness: Float = 0f, opticalSize: Float? = null): FontFamily {
    if (choice == TypefaceChoice.MessenfeurUI) {
        // One static weight: bolder roles are synthesized from it.
        return FontFamily(Font(R.font.messenfeur_ui, FontWeight.Normal))
    }
    return variableFamily(choice, offset, roundness, opticalSize, roleWeights)
}

private fun variableFamily(choice: TypefaceChoice, offset: Int, roundness: Float, opticalSize: Float?, weights: List<Int>): FontFamily = FontFamily(
    weights.map { weight ->
        val maxWeight = if (choice == TypefaceChoice.BricolageGrotesque) 800 else 900
        val axes = buildList {
            add(FontVariation.weight((weight + offset).coerceIn(200, maxWeight)))
            if (choice == TypefaceChoice.GoogleSansFlex) add(FontVariation.Setting("ROND", roundness))
            if (opticalSize != null && choice != TypefaceChoice.Outfit) add(FontVariation.Setting("opsz", opticalSize))
        }
        Font(
            resId = when (choice) {
                TypefaceChoice.GoogleSansFlex -> R.font.google_sans_flex
                TypefaceChoice.BricolageGrotesque -> R.font.bricolage_grotesque
                else -> R.font.outfit
            },
            weight = FontWeight(weight),
            variationSettings = FontVariation.Settings(*axes.toTypedArray()),
        )
    },
)

/**
 * The text of message bubbles and of the composer: the typeface chosen in Settings, a step
 * bolder than the rest of the interface, at its optical size for 17 sp. Google Sans Flex is fully
 * rounded there, like the titles.
 */
fun bubbleTextStyle(choice: TypefaceChoice, weight: Int): TextStyle = TextStyle(
    fontFamily = variableFamily(
        choice,
        offset = weight.coerceIn(300, 700) - 400 + BUBBLE_EXTRA_WEIGHT,
        roundness = 100f,
        opticalSize = BUBBLE_SIZE,
    ),
    fontWeight = FontWeight.Normal,
    fontSize = BUBBLE_SIZE.sp,
    lineHeight = 23.sp,
    letterSpacing = 0.sp,
)

private const val BUBBLE_SIZE = 17f

/** How much bolder bubble text is than body text. */
private const val BUBBLE_EXTRA_WEIGHT = 120

val LocalBubbleTextStyle = staticCompositionLocalOf { bubbleTextStyle(TypefaceChoice.MessenfeurUI, 400) }

val BubbleTextStyle: TextStyle
    @Composable @ReadOnlyComposable get() = LocalBubbleTextStyle.current

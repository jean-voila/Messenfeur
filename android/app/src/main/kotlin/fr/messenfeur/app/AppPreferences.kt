package fr.messenfeur.app

import android.content.Context
import androidx.core.content.edit
import fr.messenfeur.designsystem.ColorSource
import fr.messenfeur.designsystem.TypefaceChoice
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Interface preferences. Nothing secret lives here. */
class AppPreferences(context: Context) {
    private val store = context.getSharedPreferences("preferences", Context.MODE_PRIVATE)

    private val colorSourceState = MutableStateFlow(
        runCatching { ColorSource.valueOf(store.getString(KEY_COLOR_SOURCE, null)!!) }.getOrDefault(ColorSource.Brand),
    )
    val colorSource: StateFlow<ColorSource> = colorSourceState.asStateFlow()

    fun setColorSource(source: ColorSource) {
        store.edit { putString(KEY_COLOR_SOURCE, source.name) }
        colorSourceState.value = source
    }

    private val typefaceState = MutableStateFlow(
        TypefaceChoice.entries.firstOrNull { it.name == store.getString(KEY_TYPEFACE, null) } ?: TypefaceChoice.GoogleSansFlex,
    )
    val typeface = typefaceState.asStateFlow()

    fun setTypeface(typeface: TypefaceChoice) {
        store.edit { putString(KEY_TYPEFACE, typeface.name) }
        typefaceState.value = typeface
    }

    private val fontWeightState = MutableStateFlow(store.getInt(KEY_FONT_WEIGHT, 400).coerceIn(300, 700))
    val fontWeight = fontWeightState.asStateFlow()

    fun setFontWeight(weight: Int) {
        val normalized = weight.coerceIn(300, 700)
        store.edit { putInt(KEY_FONT_WEIGHT, normalized) }
        fontWeightState.value = normalized
    }

    private companion object {
        const val KEY_COLOR_SOURCE = "color_source"
        const val KEY_TYPEFACE = "typeface"
        const val KEY_FONT_WEIGHT = "font_weight"
    }
}

package fr.messenfeur.app

import android.content.Context
import androidx.core.content.edit
import fr.messenfeur.designsystem.ColorSource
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

    private companion object {
        const val KEY_COLOR_SOURCE = "color_source"
    }
}

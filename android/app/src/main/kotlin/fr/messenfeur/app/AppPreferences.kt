package fr.messenfeur.app

import android.content.Context
import androidx.core.content.edit
import fr.messenfeur.designsystem.ColorSource
import fr.messenfeur.designsystem.ThemeMode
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
        TypefaceChoice.entries.firstOrNull { it.name == store.getString(KEY_TYPEFACE, null) } ?: TypefaceChoice.MessenfeurUI,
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

    private val themeModeState = MutableStateFlow(
        ThemeMode.entries.firstOrNull { it.name == store.getString(KEY_THEME_MODE, null) } ?: ThemeMode.System,
    )
    val themeMode: StateFlow<ThemeMode> = themeModeState.asStateFlow()

    fun setThemeMode(mode: ThemeMode) {
        store.edit { putString(KEY_THEME_MODE, mode.name) }
        themeModeState.value = mode
    }

    private val profilePhotosState = MutableStateFlow(store.getBoolean(KEY_PROFILE_PHOTOS, true))
    /** Profile pictures in avatars; off shows initials everywhere. */
    val profilePhotos: StateFlow<Boolean> = profilePhotosState.asStateFlow()

    fun setProfilePhotos(shown: Boolean) {
        store.edit { putBoolean(KEY_PROFILE_PHOTOS, shown) }
        profilePhotosState.value = shown
    }

    private val smsBannerDismissedState = MutableStateFlow(store.getBoolean(KEY_SMS_BANNER_DISMISSED, false))
    /** The person closed the inbox's "not the default SMS app" banner; Settings still offers it. */
    val smsBannerDismissed: StateFlow<Boolean> = smsBannerDismissedState.asStateFlow()

    fun dismissSmsBanner() {
        store.edit { putBoolean(KEY_SMS_BANNER_DISMISSED, true) }
        smsBannerDismissedState.value = true
    }

    private val spaceState = MutableStateFlow(store.getString(KEY_SPACE, null))
    /** The space the inbox shows; `null` for every conversation. */
    val space: StateFlow<String?> = spaceState.asStateFlow()

    fun setSpace(space: String?) {
        store.edit { putString(KEY_SPACE, space) }
        spaceState.value = space
    }

    private companion object {
        const val KEY_SPACE = "inbox_space"
        const val KEY_THEME_MODE = "theme_mode"
        const val KEY_PROFILE_PHOTOS = "profile_photos"
        const val KEY_SMS_BANNER_DISMISSED = "sms_banner_dismissed"
        const val KEY_COLOR_SOURCE = "color_source"
        const val KEY_TYPEFACE = "typeface"
        const val KEY_FONT_WEIGHT = "font_weight"
    }
}

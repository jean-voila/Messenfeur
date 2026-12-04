package fr.messenfeur.app.ui.appearance

import androidx.annotation.StringRes
import fr.messenfeur.app.R

/** The name of one of Messenfeur's themes, palettes or wallpapers, from its catalog id. */
@StringRes
internal fun lookName(id: String): Int? = when (id.substringAfter(':')) {
    "night" -> R.string.look_night
    "wave" -> R.string.look_wave
    "fuji" -> R.string.look_fuji
    "shower" -> R.string.look_shower
    "fireworks" -> R.string.look_fireworks
    "starry" -> R.string.look_starry
    "lilies" -> R.string.look_lilies
    "marble" -> R.string.look_marble
    "dawn" -> R.string.look_dawn
    "aurora" -> R.string.look_aurora
    "ember" -> R.string.look_ember
    "mist" -> R.string.look_mist
    "ocean" -> R.string.look_ocean
    "lagoon" -> R.string.look_lagoon
    "forest" -> R.string.look_forest
    "lime" -> R.string.look_lime
    "gold" -> R.string.look_gold
    "sunset" -> R.string.look_sunset
    "rose" -> R.string.look_rose
    "berry" -> R.string.look_berry
    "lavender" -> R.string.look_lavender
    "graphite" -> R.string.look_graphite
    "none" -> R.string.appearance_none
    else -> null
}

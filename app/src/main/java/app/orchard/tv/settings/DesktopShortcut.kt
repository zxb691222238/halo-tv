package app.orchard.tv.settings

import androidx.annotation.StringRes
import app.orchard.tv.R

enum class DesktopShortcut(val key: String, @StringRes val label: Int) {
    Source("source", R.string.cc_inputs),
    Network("network", R.string.cc_network),
    Clean("clean", R.string.home_clean_background),
    Power("power", R.string.halo_power),
    Wallpaper("wallpaper", R.string.cc_shuffle_wallpaper);

    companion object {
        const val LIMIT = 3
        internal const val PREF_KEY = "desktop_shortcuts"

        internal fun decode(saved: String?): List<DesktopShortcut> =
            saved.orEmpty().split(',').mapNotNull { key -> entries.find { it.key == key } }
                .distinct().take(LIMIT)
    }
}

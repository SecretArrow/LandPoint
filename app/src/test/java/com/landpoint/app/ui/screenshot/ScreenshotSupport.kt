package com.landpoint.app.ui.screenshot

import android.content.Context
import android.provider.Settings
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.test.core.app.ApplicationProvider
import com.landpoint.app.LandPointApp
import com.landpoint.app.data.SettingsRepository
import com.landpoint.app.map.MapStyleFactory
import com.landpoint.app.map.offline.ArchiveStore
import com.landpoint.app.ui.components.CoachMarkViewModel
import com.landpoint.app.ui.components.MapPrefsViewModel

/**
 * Every capture is a Pixel-class phone viewport (411×891 dp) so images from
 * different tests, machines and runs land on the same grid before they are
 * compared. The qualifiers string is written in Android's canonical order —
 * locale before width before height before night — because Robolectric parses
 * it as a resource-configuration name.
 */
const val SCREENSHOT_QUALIFIERS = "w411dp-h891dp"

/**
 * Where the baselines live: inside the source tree, next to the code they
 * gate, so a PR that changes what a screen looks like shows the pixel diff
 * as a normal file change. Paths passed to Roborazzi resolve against the
 * module directory, which is app/ here.
 */
const val SCREENSHOT_DIR = "src/test/screenshots/"

/**
 * Freezes every animation clock before content is composed.
 *
 * A screenshot must be the settled frame, never an arbitrary frame of a
 * draw-in: with the animator scale at 0 the parcel hero snaps straight to its
 * finished polygon and every other animation ends before the first capture.
 * This is the "reduced motion" path the app itself honours, read by
 * ParcelHero.readAnimatorScale.
 */
fun settleAnimations() {
    Settings.Global.putFloat(
        ApplicationProvider.getApplicationContext<Context>().contentResolver,
        Settings.Global.ANIMATOR_DURATION_SCALE,
        0f
    )
}

/**
 * A [ViewModelStoreOwner] carrying the one ViewModel the captured screens
 * resolve on their own.
 *
 * `rememberMapPrefs` takes its `MapPrefsViewModel` through the plain
 * `viewModel()` call, which the Hilt-generated Activity serves in the real
 * app. The capture path composes inside Roborazzi's own ComponentActivity —
 * no Hilt factory behind it — so the call would fall back to a no-arg
 * constructor the graph-built class does not have. Pre-building the ViewModel
 * over the same canonical-name key `viewModel()` looks up keeps the captures
 * drawing production code without dragging the whole gate into a Hilt test
 * harness.
 */
fun screenshotViewModelOwner(): ViewModelStoreOwner {
    val context = ApplicationProvider.getApplicationContext<LandPointApp>()
    val store = object : ViewModelStoreOwner {
        val backing = ViewModelStore()
        override val viewModelStore: ViewModelStore
            get() = backing
    }
    val provider = ViewModelProvider(
        store,
        object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                val settings = SettingsRepository(context)
                @Suppress("UNCHECKED_CAST")
                return when (modelClass) {
                    MapPrefsViewModel::class.java -> MapPrefsViewModel(
                        settings,
                        ArchiveStore(context),
                        MapStyleFactory(context.assets)
                    )
                    CoachMarkViewModel::class.java -> CoachMarkViewModel(settings)
                    else -> throw IllegalArgumentException("Unexpected ViewModel: $modelClass")
                } as T
            }
        }
    )
    // Same canonical-name keys the plain viewModel() call resolves under.
    provider[MapPrefsViewModel::class.java]
    provider[CoachMarkViewModel::class.java]
    return store
}

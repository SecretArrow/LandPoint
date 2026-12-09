package com.landpoint.app

import android.content.ComponentName
import android.view.ContextThemeWrapper
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The launch hand-over on the API target (35), checked in the resources rather
 * than on a screen. Split from the API 28 twin deliberately: with Robolectric
 * 4.18 one worker JVM carrying both SDK levels boots the second sandbox while
 * the first still tears down, and the nativeruntime font copy — a ZipFS shared
 * across sandbox classloaders — loses that race as a
 * ClosedFileSystemException. One SDK per class, one class per JVM
 * (`forkEvery(1)`), means every boot is a first boot.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class SplashThemeSdk35Test {

    private val context = ApplicationProvider.getApplicationContext<LandPointApp>()

    /** The starting theme is what the launcher starts, not the finished app theme. */
    @Test
    fun `the launcher opens the activity in the splash theme`() {
        val activity = context.packageManager.getActivityInfo(
            ComponentName(context, MainActivity::class.java),
            0
        )
        assertEquals(R.style.Theme_LandPoint_Starting, activity.themeResource)
    }

    @Test
    fun `the splash theme names the app theme to hand over to`() {
        assertEquals(
            R.style.Theme_LandPoint,
            resourceId(androidx.core.splashscreen.R.attr.postSplashScreenTheme)
        )
    }

    @Test
    fun `the splash shows the launcher icon on the brand green`() {
        assertEquals(
            R.drawable.ic_launcher_foreground,
            resourceId(androidx.core.splashscreen.R.attr.windowSplashScreenAnimatedIcon)
        )
        assertEquals(
            context.getColor(R.color.ic_launcher_background),
            colour(androidx.core.splashscreen.R.attr.windowSplashScreenBackground)
        )
    }

    /** One attribute per call, so a lookup cannot drift onto a neighbour's index. */
    private fun themed() = ContextThemeWrapper(context, R.style.Theme_LandPoint_Starting)

    private fun resourceId(attr: Int): Int {
        val values = themed().obtainStyledAttributes(intArrayOf(attr))
        try {
            return values.getResourceId(0, 0)
        } finally {
            values.recycle()
        }
    }

    private fun colour(attr: Int): Int {
        val values = themed().obtainStyledAttributes(intArrayOf(attr))
        try {
            return values.getColor(0, 0)
        } finally {
            values.recycle()
        }
    }
}

package fr.bsodium.tvlauncher

import androidx.test.platform.app.InstrumentationRegistry
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class MainActivityTest {

    private val app = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false) // Remotes move real focus.
        setBootCount(1)
        install("com.example.zebra", Intent.CATEGORY_LEANBACK_LAUNCHER)
        install("com.example.apple", Intent.CATEGORY_LEANBACK_LAUNCHER)
    }

    @Test
    fun `lists other TV apps alphabetically and focuses the first`() {
        val activity = launch().get()

        assertEquals(listOf("com.example.apple.Main", "com.example.zebra.Main"), labels(activity))
        assertTrue(activity.findViewById<ViewGroup>(R.id.grid).getChildAt(0).isFocused)
    }

    @Test
    fun `focuses the first card when the apps load before the window is shown`() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).create().start()
        waitForApps(controller.get())
        controller.postCreate(null).resume().visible()

        assertTrue(controller.get().findViewById<ViewGroup>(R.id.grid).getChildAt(0).isFocused)
    }

    @Test
    fun `the settings button is above the first card`() {
        val activity = launch().get()
        elapse(1000) // Lays out the cards.

        val settings = activity.findViewById<View>(R.id.settings)
        assertEquals(settings, activity.findViewById<ViewGroup>(R.id.grid).getChildAt(0).focusSearch(View.FOCUS_UP))
        settings.performClick()
        assertEquals(Settings.ACTION_SETTINGS, shadowOf(app).nextStartedActivity.action)
    }

    @Test
    fun `opens the app once after the delay`() {
        install(SPOTIFY_TV, Intent.CATEGORY_LEANBACK_LAUNCHER)
        launch()

        assertNull(shadowOf(app).nextStartedActivity)
        elapse(2000)
        assertEquals(SPOTIFY_TV, shadowOf(app).nextStartedActivity.component?.packageName)
        elapse(10_000)
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test
    fun `does not open it again in the same boot when the launcher is recreated`() {
        install(SPOTIFY_TV, Intent.CATEGORY_LEANBACK_LAUNCHER)
        launch()
        elapse(2000)
        shadowOf(app).clearNextStartedActivities()

        launch()
        elapse(10_000)
        assertNull(shadowOf(app).nextStartedActivity)

        setBootCount(2)
        launch()
        elapse(2000)
        assertEquals(SPOTIFY_TV, shadowOf(app).nextStartedActivity.component?.packageName)
    }

    @Test
    @Suppress("DEPRECATION")
    fun `Back cancels the auto-launch and keeps the launcher open`() {
        install(SPOTIFY_TV, Intent.CATEGORY_LEANBACK_LAUNCHER)
        val activity = launch().get()
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.auto_launch).visibility)

        activity.onBackPressed()
        elapse(10_000)

        assertNull(shadowOf(app).nextStartedActivity)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.auto_launch).visibility)
        assertFalse(activity.isFinishing)
    }

    @Test
    fun `an interruption only postpones the auto-launch`() {
        install(SPOTIFY_TV, Intent.CATEGORY_LEANBACK_LAUNCHER)
        val controller = launch()

        controller.pause()
        elapse(10_000)
        assertNull(shadowOf(app).nextStartedActivity)

        controller.resume()
        elapse(2000)
        assertEquals(SPOTIFY_TV, shadowOf(app).nextStartedActivity.component?.packageName)
    }

    @Test
    fun `opens it again on wake when the launcher is in front`() {
        val controller = launchAndOpenSpotify()
        setScreenOn(false)
        controller.restart().start().resume() // Some devices go home while falling asleep.
        elapse(10_000)
        assertNull(shadowOf(app).nextStartedActivity)

        setScreenOn(true)
        elapse(2000)
        assertEquals(SPOTIFY_TV, shadowOf(app).nextStartedActivity.component?.packageName)
        elapse(10_000)
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test
    fun `opens it on wake when the launcher was killed in standby`() {
        launchAndOpenSpotify()
        setScreenOn(false)
        setScreenOn(true)

        launch()
        elapse(2000)
        assertEquals(SPOTIFY_TV, shadowOf(app).nextStartedActivity.component?.packageName)
    }

    @Test
    fun `waking into another app does not open it on a later Home press`() {
        val controller = launchAndOpenSpotify()
        setScreenOn(false)
        setScreenOn(true)
        elapse(60_000)

        controller.restart().start().resume()
        elapse(10_000)
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test
    fun `falls back to the mobile app`() {
        install("com.spotify.music", Intent.CATEGORY_LAUNCHER)
        launch()
        elapse(2000)
        assertEquals("com.spotify.music", shadowOf(app).nextStartedActivity.component?.packageName)
    }

    @Test
    fun `does nothing when no auto-launch app is installed`() {
        val activity = launch().get()
        elapse(10_000)
        assertNull(shadowOf(app).nextStartedActivity)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.auto_launch).visibility)
    }

    /** Leaves the launcher in the background, behind the opened app. */
    private fun launchAndOpenSpotify(): ActivityController<MainActivity> {
        install(SPOTIFY_TV, Intent.CATEGORY_LEANBACK_LAUNCHER)
        val controller = launch()
        elapse(2000)
        assertEquals(SPOTIFY_TV, shadowOf(app).nextStartedActivity.component?.packageName)
        return controller.pause().stop()
    }

    private fun setScreenOn(on: Boolean) {
        shadowOf(app.getSystemService(PowerManager::class.java)).turnScreenOn(on)
        app.sendBroadcast(Intent(if (on) Intent.ACTION_SCREEN_ON else Intent.ACTION_SCREEN_OFF))
        elapse(0)
    }

    private fun launch(): ActivityController<MainActivity> {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        waitForApps(controller.get())
        return controller
    }

    /** The app list is loaded on another thread. */
    private fun waitForApps(activity: MainActivity) {
        val grid = activity.findViewById<ViewGroup>(R.id.grid)
        val deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos()
        while (grid.childCount == 0 && System.nanoTime() < deadline) {
            Thread.sleep(10)
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private fun labels(activity: MainActivity): List<String> {
        val grid = activity.findViewById<ViewGroup>(R.id.grid)
        return (0 until grid.childCount).map {
            grid.getChildAt(it).findViewById<TextView>(R.id.label).text.toString()
        }
    }

    private fun elapse(millis: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))

    private fun setBootCount(count: Int) {
        Settings.Global.putInt(app.contentResolver, Settings.Global.BOOT_COUNT, count)
    }

    private fun install(packageName: String, category: String) {
        val component = ComponentName(packageName, "$packageName.Main")
        shadowOf(app.packageManager).run {
            addActivityIfNotPresent(component)
            addIntentFilterForActivity(component, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(category) })
        }
    }

    private companion object {
        const val SPOTIFY_TV = "com.spotify.tv.android"
    }
}

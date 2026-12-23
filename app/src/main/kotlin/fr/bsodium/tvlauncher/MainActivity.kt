package fr.bsodium.tvlauncher

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import java.text.Collator
import java.util.concurrent.Executors

class MainActivity : Activity() {

    /** [version] is the APK path, which changes on every update, so that new artwork is picked up. */
    private data class AppId(val component: ComponentName, val version: String?)

    private class App(val id: AppId, val label: String, val image: Drawable, val isBanner: Boolean)

    private val grid by lazy { findViewById<ViewGroup>(R.id.grid) }
    private val autoLaunchView by lazy { findViewById<TextView>(R.id.auto_launch) }

    private val handler = Handler(Looper.getMainLooper())
    private val loader = Executors.newSingleThreadExecutor()
    private var loadedIds: List<AppId>? = null // Only used on the loader thread.

    private var isInFront = false
    private var pendingLaunch: Runnable? = null

    /** Waking into another app uses up the auto-launch, so that pressing Home later does not trigger it. */
    private val expireWakeLaunch = Runnable { if (!isInFront) AutoLaunch.markDone(this) }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            handler.removeCallbacks(expireWakeLaunch)
            if (intent.action == Intent.ACTION_SCREEN_OFF) {
                stopAutoLaunch()
                AutoLaunch.rearm(context)
            } else {
                if (isInFront) startAutoLaunch()
                handler.postDelayed(expireWakeLaunch, WAKE_WINDOW_MS)
            }
        }
    }

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = loadApps()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        findViewById<View>(R.id.settings).setOnClickListener {
            open(Intent(Settings.ACTION_SETTINGS), getString(R.string.settings))
        }
        // Registered for as long as the activity exists, because the TV can go to sleep in any app.
        if (resources.getBoolean(R.bool.auto_launch_on_wake)) {
            registerReceiver(screenReceiver, IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
            })
        }
    }

    override fun onStart() {
        super.onStart()
        registerReceiver(packageReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        })
        loadApps()
    }

    override fun onResume() {
        super.onResume()
        isInFront = true
        startAutoLaunch()
    }

    override fun onPause() {
        isInFront = false
        // Not marked as done, so a system dialog over the launcher only postpones the auto-launch.
        stopAutoLaunch()
        super.onPause()
    }

    override fun onStop() {
        unregisterReceiver(packageReceiver)
        super.onStop()
    }

    override fun onDestroy() {
        if (resources.getBoolean(R.bool.auto_launch_on_wake)) unregisterReceiver(screenReceiver)
        handler.removeCallbacksAndMessages(null)
        loader.shutdownNow()
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Home pressed while already on the home screen: go back to the top.
        if (hasWindowFocus()) grid.getChildAt(0)?.requestFocus()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // A home screen has nothing to go back to, so Back only cancels the auto-launch.
        if (autoLaunchView.visibility == View.VISIBLE) {
            AutoLaunch.markDone(this)
            stopAutoLaunch()
        }
    }

    // region Auto-launch

    private fun startAutoLaunch() {
        if (pendingLaunch != null || AutoLaunch.isDone(this)) return
        // Android can bring the home screen up while the screen is still off.
        if (!getSystemService(PowerManager::class.java).isInteractive) return
        val target = AutoLaunch.findTarget(this) ?: return
        val label = target.resolveActivityInfo(packageManager, 0)?.loadLabel(packageManager) ?: return

        autoLaunchView.text = getString(R.string.auto_launch, label)
        autoLaunchView.visibility = View.VISIBLE
        val launch = Runnable { open(target, label) }
        pendingLaunch = launch
        handler.postDelayed(launch, resources.getInteger(R.integer.auto_launch_delay_ms).toLong())
    }

    private fun stopAutoLaunch() {
        pendingLaunch?.let(handler::removeCallbacks)
        pendingLaunch = null
        autoLaunchView.visibility = View.GONE
    }

    // endregion

    // region Apps

    private fun open(intent: Intent, label: CharSequence) {
        AutoLaunch.markDone(this)
        stopAutoLaunch()
        try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: RuntimeException) { // Uninstalled, disabled or not exported.
            Toast.makeText(this, getString(R.string.open_failed, label), Toast.LENGTH_SHORT).show()
        }
    }

    private fun loadApps() = loader.execute {
        val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
        val activities = packageManager.queryIntentActivities(query, 0)
            .map { it.activityInfo }
            .filter { it.packageName != packageName }
        val ids = activities.map { AppId(ComponentName(it.packageName, it.name), it.applicationInfo.sourceDir) }
        if (ids == loadedIds) return@execute

        val apps = activities.zip(ids) { info, id ->
            val banner = info.loadBanner(packageManager)
            App(
                id = id,
                label = info.loadLabel(packageManager).toString(),
                image = banner ?: info.loadIcon(packageManager),
                isBanner = banner != null,
            )
        }.sortedWith(compareBy(Collator.getInstance()) { it.label })
        loadedIds = ids
        runOnUiThread { showApps(apps) }
    }

    private fun showApps(apps: List<App>) {
        val focused = grid.focusedChild?.tag
        val takeFocus = focused != null || grid.childCount == 0

        grid.removeAllViews()
        apps.forEach { grid.addView(createCard(it)) }

        if (takeFocus) (grid.findViewWithTag(focused) ?: grid.getChildAt(0))?.requestFocus()
    }

    private fun createCard(app: App): View {
        val card = layoutInflater.inflate(R.layout.item_app, grid, false)
        card.tag = app.id.component
        card.findViewById<TextView>(R.id.label).text = app.label
        card.findViewById<ImageView>(R.id.banner).apply {
            setImageDrawable(app.image)
            clipToOutline = true // The XML attribute needs API 31.
            if (app.isBanner) {
                scaleType = ImageView.ScaleType.CENTER_CROP
            } else {
                val inset = (16 * resources.displayMetrics.density).toInt()
                setPadding(inset, inset, inset, inset)
            }
        }
        card.setOnClickListener {
            open(
                Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
                    .setComponent(app.id.component),
                app.label,
            )
        }
        return card
    }

    // endregion

    private companion object {
        const val WAKE_WINDOW_MS = 5000L
    }
}

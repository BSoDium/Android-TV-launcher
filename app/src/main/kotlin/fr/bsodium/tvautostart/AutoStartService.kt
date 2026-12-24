package fr.bsodium.tvautostart

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.view.accessibility.AccessibilityEvent
import android.widget.TextView

/**
 * Opens the app from `config.xml` after a boot or a wake, on top of whichever launcher the TV has.
 *
 * It is an accessibility service because Android starts those at boot, keeps them running, and lets
 * them open apps from the background. An ordinary app can do none of that reliably.
 */
class AutoStartService : AccessibilityService() {

    /** What the service is waiting for before it opens the app. */
    private enum class Wait { NOTHING, BOOT, WAKE }

    private val handler = Handler(Looper.getMainLooper())
    private val windowManager by lazy { getSystemService(WindowManager::class.java) }
    private val powerManager by lazy { getSystemService(PowerManager::class.java) }
    private var wait = Wait.NOTHING
    private var sawHome = false
    private var overlay: TextView? = null
    private var launch: Runnable? = null

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) {
                clearCountdown()
                AutoLaunch.rearm(context)
                prepareForWake()
            } else if (wait == Wait.WAKE && !sawHome) {
                // Woken to an app that has not shown its window yet. Do not wait for Home forever.
                handler.postDelayed({ finish() }, HOME_TIMEOUT_MS)
            }
        }
    }

    override fun onServiceConnected() {
        registerReceiver(screenReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        })
        if (AutoLaunch.isDone(this)) return
        if (!powerManager.isInteractive) return prepareForWake()
        // Android restarted the service around a wake. A cast may be in front, so leave the TV alone.
        if (AutoLaunch.isDueAfterStandby(this)) return finish()

        // The launcher may still have to appear, and it would cover the app.
        wait = Wait.BOOT
        listenToKeys(true)
        handler.postDelayed({ startCountdown() }, HOME_TIMEOUT_MS)
    }

    private fun prepareForWake() {
        wait = Wait.WAKE
        // Android applies this with a delay, so waiting for the wake could miss an early Back.
        listenToKeys(true)
    }

    /**
     * Follows which window comes up. After a wake, the app only opens over the launcher: anything else
     * was already open, or woke the TV itself, as casting from a phone does. During boot, other windows
     * can come before the launcher, so they only count after it.
     */
    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        // Launchers also bring up a window as the TV goes to sleep.
        if (wait == Wait.NOTHING || !powerManager.isInteractive) return
        // Only a part of a window changed, possibly behind the one in front.
        if (event.contentChangeTypes != 0) return
        val source = event.packageName?.toString()
        val window = event.className?.toString()
        if (source == null || window == null || source in SYSTEM_PACKAGES) return
        // The screen saver, popups and the countdown itself. App windows are named after their activity.
        if (window == DREAM_ACTIVITY || window.startsWith("android.widget.") || window.startsWith("android.view.")) return

        if (source != launcherPackage()) {
            if (wait == Wait.WAKE || sawHome) finish()
        } else if (!sawHome) {
            sawHome = true
            handler.removeCallbacksAndMessages(null)
            // Google TV briefly shows a window of its own before the app that was open.
            handler.postDelayed({ startCountdown() }, if (wait == Wait.WAKE) SETTLE_MS else 0)
        }
    }

    private fun launcherPackage(): String? {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_BACK || launch == null) return false
        if (event.action == KeyEvent.ACTION_UP) {
            finish()
        }
        return true
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        clearCountdown()
        unregisterReceiver(screenReceiver)
        super.onDestroy()
    }

    private fun startCountdown() {
        sawHome = true
        val target = AutoLaunch.findTarget(this)
        val label = target?.resolveActivityInfo(packageManager, 0)?.loadLabel(packageManager)
        if (target == null || label == null) return finish()

        showOverlay(getString(R.string.auto_launch, label))
        launch = Runnable {
            finish()
            try {
                startActivity(target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: RuntimeException) { // Uninstalled, disabled or not exported.
                Log.w("AutoStart", "Could not open $target", e)
            }
        }.also { handler.postDelayed(it, resources.getInteger(R.integer.auto_launch_delay_ms).toLong()) }
    }

    private fun finish() {
        wait = Wait.NOTHING
        AutoLaunch.markDone(this)
        clearCountdown()
        listenToKeys(false)
    }

    private fun clearCountdown() {
        handler.removeCallbacksAndMessages(null)
        sawHome = false
        launch = null
        overlay?.let(windowManager::removeView)
        overlay = null
    }

    private fun listenToKeys(listen: Boolean) {
        val info = serviceInfo ?: return
        val flag = AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
        info.flags = if (listen) info.flags or flag else info.flags and flag.inv()
        serviceInfo = info
    }

    private fun showOverlay(message: String) {
        val density = resources.displayMetrics.density
        val view = TextView(this).apply {
            text = message
            textSize = 16f
            setTextColor(getColor(R.color.text))
            setBackgroundResource(R.drawable.pill)
            setPadding((24 * density).toInt(), (12 * density).toInt(), (24 * density).toInt(), (12 * density).toInt())
        }
        val params = LayoutParams(
            LayoutParams.WRAP_CONTENT,
            LayoutParams.WRAP_CONTENT,
            LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = (27 * density).toInt()
        }
        windowManager.addView(view, params)
        overlay = view
    }

    private companion object {
        const val HOME_TIMEOUT_MS = 10_000L
        const val SETTLE_MS = 700L
        val SYSTEM_PACKAGES = setOf("android", "com.android.systemui")
        const val DREAM_ACTIVITY = "android.service.dreams.DreamActivity"
    }
}

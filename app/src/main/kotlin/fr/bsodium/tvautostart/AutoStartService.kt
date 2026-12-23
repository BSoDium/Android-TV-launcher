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

    private val handler = Handler(Looper.getMainLooper())
    private val windowManager by lazy { getSystemService(WindowManager::class.java) }
    private var overlay: TextView? = null
    private var isWaitingForHome = false

    private val countDown = Runnable { startCountdown() }
    private var launch: Runnable? = null

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) {
                clearCountdown()
                AutoLaunch.rearm(context)
                // Android applies this with a delay, so waiting for the wake could miss an early Back.
                listenToKeys(true)
            } else if (!AutoLaunch.isDone(context)) {
                startCountdown()
            }
        }
    }

    override fun onServiceConnected() {
        registerReceiver(screenReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        })
        if (AutoLaunch.isDone(this) || !getSystemService(PowerManager::class.java).isInteractive) return

        // During boot the launcher may still have to appear, and it would cover the app.
        isWaitingForHome = true
        listenToKeys(true)
        handler.postDelayed(countDown, HOME_TIMEOUT_MS)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (!isWaitingForHome) return
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val launcher = packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)
        if (event.packageName == launcher?.activityInfo?.packageName) startCountdown()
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
        clearCountdown()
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
        AutoLaunch.markDone(this)
        clearCountdown()
        listenToKeys(false)
    }

    private fun clearCountdown() {
        handler.removeCallbacksAndMessages(null)
        isWaitingForHome = false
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
    }
}

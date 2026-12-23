package fr.bsodium.tvautostart

import android.content.Context
import android.content.Intent
import android.provider.Settings

/**
 * Decides whether the app from `config.xml` still has to be opened, once per boot or wake from standby.
 *
 * The boot count is stored rather than a flag held in memory: TVs are short on RAM and can kill
 * background processes, and a restarted service must not open the app again.
 */
object AutoLaunch {
    private const val KEY_BOOT = "auto_launch_boot"

    fun isDone(context: Context) = prefs(context).getInt(KEY_BOOT, -1) == bootCount(context)

    fun markDone(context: Context) {
        prefs(context).edit().putInt(KEY_BOOT, bootCount(context)).apply()
    }

    /** Makes the auto-launch due again. Stored, because the process can be killed during standby. */
    fun rearm(context: Context) {
        prefs(context).edit().remove(KEY_BOOT).apply()
    }

    fun findTarget(context: Context): Intent? {
        val pm = context.packageManager
        return context.resources.getStringArray(R.array.auto_launch_packages).firstNotNullOfOrNull {
            pm.getLeanbackLaunchIntentForPackage(it) ?: pm.getLaunchIntentForPackage(it)
        }
    }

    private fun prefs(context: Context) = context.getSharedPreferences("auto_launch", Context.MODE_PRIVATE)

    private fun bootCount(context: Context) =
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)
}

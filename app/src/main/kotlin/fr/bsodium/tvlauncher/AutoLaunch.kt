package fr.bsodium.tvlauncher

import android.content.Context
import android.content.Intent
import android.provider.Settings

/**
 * Decides whether the app from `config.xml` still has to be opened for the current boot.
 *
 * The boot count is stored rather than a flag held in memory: TVs are short on RAM and often kill
 * the launcher while another app is playing, and pressing Home would then trigger it again.
 */
object AutoLaunch {
    private const val KEY_BOOT = "auto_launch_boot"

    fun isDone(context: Context) = prefs(context).getInt(KEY_BOOT, -1) == bootCount(context)

    fun markDone(context: Context) {
        prefs(context).edit().putInt(KEY_BOOT, bootCount(context)).apply()
    }

    fun findTarget(context: Context): Intent? {
        val pm = context.packageManager
        return context.resources.getStringArray(R.array.auto_launch_packages).firstNotNullOfOrNull {
            pm.getLeanbackLaunchIntentForPackage(it) ?: pm.getLaunchIntentForPackage(it)
        }
    }

    private fun prefs(context: Context) = context.getSharedPreferences("launcher", Context.MODE_PRIVATE)

    private fun bootCount(context: Context) =
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)
}

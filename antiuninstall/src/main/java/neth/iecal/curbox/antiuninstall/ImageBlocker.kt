package neth.iecal.curbox.antiuninstall

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.util.Log

/**
 * Makes Bare Browser install the "No images" extension from extension/ in this repository. An
 * extension installed by the device owner can't be turned off or removed in the browser.
 * It can be tried while unlocked, and can't be turned off while locked.
 */
object ImageBlocker {
    private const val BROWSER = "org.barebrowser"
    private const val EXTENSION =
        "fhbampdcapdlllcdkenelladonbmhplb;https://raw.githubusercontent.com/victorchauvet31-beep/curbox-android/" +
            "feature/auto-revert/extension/dist/update.xml"

    private fun prefs(context: Context) = context.getSharedPreferences("images", Context.MODE_PRIVATE)

    fun isOn(context: Context) = prefs(context).getBoolean("on", false)

    fun setOn(context: Context, on: Boolean) {
        if (!on && Lock.isLocked(context)) return
        prefs(context).edit().putBoolean("on", on).commit()
        apply(context)
    }

    fun apply(context: Context) {
        if (!Protection.isDeviceOwner(context)) return
        val dpm = context.getSystemService(DevicePolicyManager::class.java)
        val admin = ComponentName(context, AdminReceiver::class.java)
        val rules = Bundle()
        if (isOn(context)) {
            rules.putString("ExtensionInstallForcelist", """["$EXTENSION"]""")
            // Extensions don't run in private tabs, so those are turned off along with it.
            rules.putInt("IncognitoModeAvailability", 1)
        }
        try {
            dpm.setApplicationRestrictions(admin, BROWSER, rules)
        } catch (e: Exception) {
            Log.w("CurboxAntiUninstall", "Could not set the browser rules", e)
        }
    }
}

package neth.iecal.curbox.antiuninstall

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.UserManager
import android.util.Log

/**
 * Makes Bare Browser install the web filter extension from extension/ in this repository, which
 * blocks websites with the rules Curbox sends it. An extension installed by the device owner
 * can't be turned off or removed in the browser. It can be tried while unlocked, and can't be
 * turned off while locked.
 */
object ImageBlocker {
    private const val BROWSER = "org.barebrowser"
    private const val EXTENSION =
        "fhbampdcapdlllcdkenelladonbmhplb;https://raw.githubusercontent.com/victorchauvet31-beep/curbox-android/" +
            "feature/auto-revert/extension/dist/v2/update.xml"
    /** The ad blocker Bare comes with, which stays allowed. */
    private const val UBLOCK = "fkgkibajhfbepljeaefdnfnegdcjomkh"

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
            // Developer tools could rewrite the stored rules, and another extension could get around them.
            rules.putInt("DeveloperToolsAvailability", 2)
            rules.putString("ExtensionInstallBlocklist", """["*"]""")
            rules.putString("ExtensionInstallAllowlist", """["$UBLOCK"]""")
        }
        applyClock(dpm, admin, isOn(context) && Lock.isLocked(context))
        try {
            dpm.setApplicationRestrictions(admin, BROWSER, rules)
        } catch (e: Exception) {
            Log.w("CurboxAntiUninstall", "Could not set the browser rules", e)
        }
    }

    /** Schedules and unlocks in the browser follow the phone's clock, so it can't be moved. */
    private fun applyClock(dpm: DevicePolicyManager, admin: ComponentName, lock: Boolean) {
        try {
            if (lock) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) dpm.setAutoTimeEnabled(admin, true)
                dpm.addUserRestriction(admin, UserManager.DISALLOW_CONFIG_DATE_TIME)
            } else {
                dpm.clearUserRestriction(admin, UserManager.DISALLOW_CONFIG_DATE_TIME)
            }
        } catch (e: Exception) {
            Log.w("CurboxAntiUninstall", "Could not lock the clock", e)
        }
    }
}

package neth.iecal.curbox.antiuninstall

import android.app.admin.DeviceAdminInfo
import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi

/**
 * Moves device owner between apps without erasing the phone. Android 9 and newer, and only when
 * the app that receives it says it can.
 */
object OwnershipTransfer {
    private const val TAG = "CurboxAntiUninstall"

    class Target(val admin: ComponentName, val label: String)

    private fun dpm(context: Context) = context.getSystemService(DevicePolicyManager::class.java)

    private fun admin(context: Context) = ComponentName(context, AdminReceiver::class.java)

    /** What the other app's transfer screen asks for. */
    fun ownName(context: Context): String = admin(context).flattenToString()

    @RequiresApi(Build.VERSION_CODES.P)
    fun targets(context: Context): List<Target> {
        val manager = context.packageManager
        return manager.queryBroadcastReceivers(
            Intent(DeviceAdminReceiver.ACTION_DEVICE_ADMIN_ENABLED), PackageManager.GET_META_DATA
        ).filter { it.activityInfo.packageName != context.packageName }.mapNotNull { info ->
            runCatching {
                if (!DeviceAdminInfo(context, info).supportsTransferOwnership()) return@mapNotNull null
                Target(
                    ComponentName(info.activityInfo.packageName, info.activityInfo.name),
                    info.loadLabel(manager).toString()
                )
            }.getOrNull()
        }
    }

    /**
     * Hands device owner to [target], after letting go of everything this app set. Only allowed
     * while unlocked. Returns false if Android refused.
     */
    @RequiresApi(Build.VERSION_CODES.P)
    fun give(context: Context, target: ComponentName): Boolean {
        if (!Protection.isDeviceOwner(context) || Lock.isLocked(context)) return false
        ProtectedApps.clear(context)
        Protection.apply(context)
        GuardService.stop(context)
        CurboxBridge.revoke(context)
        return try {
            dpm(context).transferOwnership(admin(context), target, null)
            true
        } catch (e: Exception) {
            Log.w(TAG, "Could not hand over device owner", e)
            GuardService.start(context)
            false
        }
    }

    /**
     * The other app's rules come along with device owner, and nothing here could lift them later.
     * So they are all lifted once it has handed over.
     */
    @RequiresApi(Build.VERSION_CODES.P)
    fun dropInheritedRules(context: Context) {
        val dpm = dpm(context)
        val admin = admin(context)
        fun attempt(what: String, action: () -> Unit) {
            try {
                action()
            } catch (e: Exception) {
                Log.w(TAG, "Could not lift $what", e)
            }
        }
        // A VPN left as "always on" without its app would cut off the internet.
        attempt("the always on VPN") { dpm.setAlwaysOnVpnPackage(admin, null, false) }
        attempt("restrictions") {
            dpm.getUserRestrictions(admin).keySet().toList().forEach { dpm.clearUserRestriction(admin, it) }
        }
        attempt("allowed accessibility services") { dpm.setPermittedAccessibilityServices(admin, null) }
        attempt("allowed keyboards") { dpm.setPermittedInputMethods(admin, null) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            attempt("force stop blocks") { dpm.setUserControlDisabledPackages(admin, emptyList()) }
        }
        val apps = context.packageManager.getInstalledPackages(
            PackageManager.MATCH_UNINSTALLED_PACKAGES or PackageManager.GET_PERMISSIONS
        )
        apps.forEach { app ->
            val pkg = app.packageName
            attempt("rules of $pkg") {
                if (dpm.isUninstallBlocked(admin, pkg)) dpm.setUninstallBlocked(admin, pkg, false)
                if (dpm.isApplicationHidden(admin, pkg)) dpm.setApplicationHidden(admin, pkg, false)
                app.requestedPermissions?.forEach { permission ->
                    if (dpm.getPermissionGrantState(admin, pkg, permission) !=
                        DevicePolicyManager.PERMISSION_GRANT_STATE_DEFAULT
                    ) {
                        dpm.setPermissionGrantState(
                            admin, pkg, permission, DevicePolicyManager.PERMISSION_GRANT_STATE_DEFAULT
                        )
                    }
                }
            }
        }
        attempt("paused apps") {
            dpm.setPackagesSuspended(admin, apps.map { it.packageName }.toTypedArray(), false)
        }
    }
}

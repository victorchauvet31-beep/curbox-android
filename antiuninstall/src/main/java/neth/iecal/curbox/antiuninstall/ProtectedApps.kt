package neth.iecal.curbox.antiuninstall

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.provider.Settings
import android.util.Log

/**
 * The other apps the user chose to keep installed. Curbox owns the list and holds back removing
 * from it for its change delay, so these stay protected whether or not this app is locked.
 * Each Curbox hands over its own list, and only installed ones count.
 *
 * A protected app also keeps what it was allowed: its granted permissions can't be taken away, and
 * its accessibility services are turned back on. Anything not allowed yet can still be allowed.
 */
object ProtectedApps {
    private const val TAG = "CurboxAntiUninstall"
    private const val KEY_APPLIED = "applied"
    private const val KEY_SERVICES = "services"
    /** Followed by a package name: the permissions this app fixed for it, to let go of later. */
    private const val KEY_PERMISSIONS = "permissions:"

    private fun prefs(context: Context) = context.getSharedPreferences("protected_apps", Context.MODE_PRIVATE)

    fun save(context: Context, curbox: String, packages: Collection<String>) {
        prefs(context).edit().putStringSet(curbox, packages.toSet()).commit()
    }

    fun wanted(context: Context): Set<String> = Protection.installedCurbox(context)
        .flatMapTo(HashSet()) { prefs(context).getStringSet(it, null).orEmpty() }
        .apply {
            // Curbox and this app follow the lock instead.
            removeAll(Protection.CURBOX_PACKAGES.toSet())
            remove(context.packageName)
        }

    /** What Android was last told to protect, so apps taken off the list can be let go. */
    fun applied(context: Context): Set<String> = prefs(context).getStringSet(KEY_APPLIED, null).orEmpty().toSet()

    fun saveApplied(context: Context, packages: Set<String>) {
        prefs(context).edit().putStringSet(KEY_APPLIED, packages).commit()
    }

    /** Forgets every list, for when this app gives up its rights. */
    fun clear(context: Context) {
        val editor = prefs(context).edit()
        Protection.CURBOX_PACKAGES.forEach { editor.remove(it) }
        editor.commit()
    }

    /** Keeps what the protected apps were allowed, and lets go of apps no longer protected. */
    fun keepAllowed(context: Context) {
        if (!Protection.isDeviceOwner(context)) return
        val chosen = applied(context)
        keepPermissions(context, chosen)
        keepAccessibility(context, chosen)
    }

    private fun keepPermissions(context: Context, chosen: Set<String>) {
        val dpm = context.getSystemService(DevicePolicyManager::class.java)
        val admin = ComponentName(context, AdminReceiver::class.java)
        val prefs = prefs(context)

        prefs.all.keys.filter { it.startsWith(KEY_PERMISSIONS) }.forEach { key ->
            val pkg = key.removePrefix(KEY_PERMISSIONS)
            if (pkg in chosen) return@forEach
            // The default keeps the permission granted and lets the user change it again.
            prefs.getStringSet(key, null).orEmpty().forEach { permission ->
                runCatching {
                    dpm.setPermissionGrantState(
                        admin, pkg, permission, DevicePolicyManager.PERMISSION_GRANT_STATE_DEFAULT
                    )
                }
            }
            prefs.edit().remove(key).commit()
        }

        chosen.forEach { pkg ->
            val fixed = prefs.getStringSet(KEY_PERMISSIONS + pkg, null).orEmpty().toMutableSet()
            val before = fixed.size
            grantedRuntimePermissions(context, pkg).forEach { permission ->
                try {
                    val state = dpm.getPermissionGrantState(admin, pkg, permission)
                    if (state != DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED &&
                        dpm.setPermissionGrantState(
                            admin, pkg, permission, DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED
                        )
                    ) {
                        fixed.add(permission)
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Could not keep $permission for $pkg", e)
                }
            }
            if (fixed.size != before) prefs.edit().putStringSet(KEY_PERMISSIONS + pkg, fixed).commit()
        }
    }

    private fun grantedRuntimePermissions(context: Context, pkg: String): List<String> {
        val manager = context.packageManager
        val info = try {
            manager.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        } catch (_: PackageManager.NameNotFoundException) {
            return emptyList()
        }
        val requested = info.requestedPermissions ?: return emptyList()
        val flags = info.requestedPermissionsFlags ?: return emptyList()
        return requested.filterIndexed { index, permission ->
            flags[index] and PackageInfo.REQUESTED_PERMISSION_GRANTED != 0 && isRuntime(manager, permission)
        }
    }

    @Suppress("DEPRECATION")
    private fun isRuntime(manager: PackageManager, permission: String) = try {
        manager.getPermissionInfo(permission, 0).protectionLevel and PermissionInfo.PROTECTION_MASK_BASE ==
            PermissionInfo.PROTECTION_DANGEROUS
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    /** Remembers the accessibility services protected apps had on, and turns them back on. */
    private fun keepAccessibility(context: Context, chosen: Set<String>) {
        if (!Protection.canWriteSecureSettings(context)) return
        val enabled = Settings.Secure.getString(
            context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ).orEmpty().split(':').mapNotNull { ComponentName.unflattenFromString(it) }
        val remembered = prefs(context).getStringSet(KEY_SERVICES, null).orEmpty()
        val wanted = (remembered.mapNotNull { ComponentName.unflattenFromString(it) } + enabled)
            .filter { it.packageName in chosen && Protection.isInstalled(context, it.packageName) }
            .distinct()
        val names = wanted.mapTo(HashSet()) { it.flattenToString() }
        if (names != remembered) prefs(context).edit().putStringSet(KEY_SERVICES, names).commit()
        if (wanted.any { it !in enabled }) Protection.enableServices(context, wanted)
    }
}

package neth.iecal.curbox.antiuninstall

import android.content.Context

/**
 * The other apps the user chose to keep installed. Curbox owns the list and holds back removing
 * from it for its change delay, so these stay protected whether or not this app is locked.
 * Each Curbox hands over its own list, and only installed ones count.
 */
object ProtectedApps {
    private const val KEY_APPLIED = "applied"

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
        val applied = applied(context)
        prefs(context).edit().clear().putStringSet(KEY_APPLIED, applied).commit()
    }
}

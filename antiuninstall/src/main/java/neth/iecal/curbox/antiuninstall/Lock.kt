package neth.iecal.curbox.antiuninstall

import android.content.Context
import java.security.MessageDigest

/**
 * The same lock Curbox uses for tamper protection: unlocking needs either a password or a wait of
 * some days that the user can take back at any time. USB debugging follows the lock too, so there
 * is only one thing to unlock.
 */
object Lock {
    enum class Mode { WAIT, PASSWORD }

    private const val KEY_LOCKED = "locked"
    private const val KEY_MODE = "mode"
    private const val KEY_DAYS = "days"
    private const val KEY_PASSWORD = "password_hash"
    private const val KEY_BLOCK_ADB = "block_adb"
    private const val KEY_DNS_HOST = "dns_host"
    private const val KEY_BLOCK_APK = "block_apk_installs"

    private const val KEY_APK_HOURS = "apk_wait_hours"

    private const val DAY_MS = 24 * 60 * 60_000L
    private const val HOUR_MS = 60 * 60_000L
    private const val APK_OPEN_MS = 30 * 60_000L

    const val DEFAULT_APK_HOURS = 24
    const val MAX_APK_HOURS = 240

    /** Short enough that a slip can't shut the phone for months. Only time with the phone on counts. */
    const val MAX_WAIT_DAYS = 10

    /** A lost password can still unlock it by waiting this long, so no lock lasts forever. */
    const val FORGOT_PASSWORD_DAYS = 10

    private fun prefs(context: Context) = context.getSharedPreferences("lock", Context.MODE_PRIVATE)

    fun isLocked(context: Context) = prefs(context).getBoolean(KEY_LOCKED, false)

    fun mode(context: Context): Mode =
        runCatching { Mode.valueOf(prefs(context).getString(KEY_MODE, null)!!) }.getOrDefault(Mode.WAIT)

    // Older versions took up to 999 days, so locks made then are held to the cap too.
    fun waitDays(context: Context) = prefs(context).getInt(KEY_DAYS, 1).coerceIn(1, MAX_WAIT_DAYS)

    // Installing over USB would skip the block on APK files, so that one closes debugging too.
    fun blocksAdb(context: Context) =
        prefs(context).getBoolean(KEY_BLOCK_ADB, false) || blocksApkInstalls(context)

    /** An edited Curbox can only get in as an APK file, so this makes an update wait for the unlock. */
    fun blocksApkInstalls(context: Context) = prefs(context).getBoolean(KEY_BLOCK_APK, false)

    /** The Private DNS host kept in place while locked, or null when the DNS is left alone. */
    fun dnsHost(context: Context): String? =
        prefs(context).getString(KEY_DNS_HOST, null)?.takeIf { it.isNotEmpty() && PrivateDns.isSupported() }

    /** Debug builds count a day as one minute, so the wait can be tested. */
    private fun waitMs(context: Context): Long {
        val days = if (mode(context) == Mode.PASSWORD) FORGOT_PASSWORD_DAYS else waitDays(context)
        return days * if (BuildConfig.DEBUG) 60_000L else DAY_MS
    }

    fun lock(
        context: Context,
        mode: Mode,
        days: Int,
        password: String,
        blockAdb: Boolean,
        blockApkInstalls: Boolean,
        apkWaitHours: Int,
        dnsHost: String?
    ) {
        if (!Protection.isSetUp(context)) return
        prefs(context).edit()
            .putBoolean(KEY_LOCKED, true)
            .putString(KEY_MODE, mode.name)
            .putInt(KEY_DAYS, days.coerceIn(1, MAX_WAIT_DAYS))
            .putString(KEY_PASSWORD, if (mode == Mode.PASSWORD) hash(password) else "")
            .putBoolean(KEY_BLOCK_ADB, blockAdb)
            .putBoolean(KEY_BLOCK_APK, blockApkInstalls)
            .putInt(KEY_APK_HOURS, apkWaitHours.coerceIn(1, MAX_APK_HOURS))
            .putString(KEY_DNS_HOST, dnsHost.orEmpty())
            .commit()
        ReleaseTimer(context).cancel()
        apkTimer(context).cancel()
        Protection.apply(context)
        CurboxBridge.tellCurboxLockChanged(context)
        GuardService.start(context)
    }

    fun checkPassword(context: Context, password: String) =
        mode(context) == Mode.PASSWORD && hash(password) == prefs(context).getString(KEY_PASSWORD, "")

    /** With a password, this is the way out when the password is lost. The password still works meanwhile. */
    fun startUnlockWait(context: Context) {
        if (isLocked(context)) ReleaseTimer(context).request()
    }

    fun keepLocked(context: Context) = ReleaseTimer(context).cancel()

    /** How long until the lock opens, or null when no unlock has been asked for. */
    fun timeLeft(context: Context): Long? {
        val timer = ReleaseTimer(context)
        if (!isLocked(context) || !timer.isRequested) return null
        return (waitMs(context) - timer.tick()).coerceAtLeast(0L)
    }

    /** Opens the lock once its wait is over. Called by the heartbeat and the screen. */
    fun tick(context: Context) {
        if (timeLeft(context) == 0L) unlock(context)
        // Opens and closes APK installs as their own wait goes by.
        if (apkTimer(context).isRequested) Protection.applyApkRestriction(context)
    }

    fun unlock(context: Context) {
        prefs(context).edit().putBoolean(KEY_LOCKED, false).commit()
        ReleaseTimer(context).cancel()
        apkTimer(context).cancel()
        Protection.apply(context)
        CurboxBridge.tellCurboxLockChanged(context)
        GuardService.start(context)
    }

    /** APK installs asked for while locked: a wait, then a short time where they work. */
    data class ApkState(val isOpen: Boolean, val timeLeftMs: Long)

    private fun apkTimer(context: Context) = ReleaseTimer(context, "apk_release")

    fun apkWaitHours(context: Context) =
        prefs(context).getInt(KEY_APK_HOURS, DEFAULT_APK_HOURS).coerceIn(1, MAX_APK_HOURS)

    fun requestApkInstalls(context: Context) {
        if (!isLocked(context) || !blocksApkInstalls(context)) return
        apkTimer(context).request()
        GuardService.start(context)
    }

    fun cancelApkInstalls(context: Context) {
        apkTimer(context).cancel()
        Protection.applyApkRestriction(context)
        GuardService.start(context)
    }

    /** Null when nothing was asked for, or the time to install is over. */
    fun apkState(context: Context): ApkState? {
        val timer = apkTimer(context)
        if (!isLocked(context) || !timer.isRequested) return null
        // Debug builds count an hour as one minute, and keep installs open for one.
        val wait = apkWaitHours(context) * if (BuildConfig.DEBUG) 60_000L else HOUR_MS
        val open = if (BuildConfig.DEBUG) 60_000L else APK_OPEN_MS
        val waited = timer.tick()
        return when {
            waited < wait -> ApkState(false, wait - waited)
            waited < wait + open -> ApkState(true, wait + open - waited)
            else -> {
                timer.cancel()
                // Whoever notices that the time is over blocks them again.
                Protection.applyApkRestriction(context)
                null
            }
        }
    }

    private fun hash(password: String): String =
        MessageDigest.getInstance("SHA-256").digest(password.toByteArray())
            .joinToString("") { "%02x".format(it) }
}

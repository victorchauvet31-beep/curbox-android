package neth.iecal.curbox.data.models

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/*
 * A secret password that skips the change delay, for a waiting change or a waiting time pass. It
 * can be someone else's secret, such as a friend's. It never opens the Commitment Lock: "After I
 * unlock" still holds.
 */

/** A waiting new password is stored as a [PendingSettingsChange] under this name. */
const val PASSWORD_KEY = "PASSWORD"

/**
 * Sets [password]. It can skip the delay, so while something holds weaker changes back, a new one
 * waits like any of them. Returns this unchanged when the password is too short or one is set.
 */
fun Settings.requestPassword(password: String, nowMs: Long, isLocked: Boolean): Settings {
    val config = settingsChangeDelayConfig2
    if (password.length < DelayPassword.MIN_LENGTH || config.passwordHash.isNotEmpty()) return this
    val hash = DelayPassword.hash(password)
    val others = config.pendingChanges.filterNot { it.field == PASSWORD_KEY }
    if (!holdsWeakerChanges(isLocked)) {
        return copy(settingsChangeDelayConfig2 = config.copy(passwordHash = hash, pendingChanges = others))
    }
    val waitMinutes = if (config.isEnabled) config.delayMinutes.coerceAtLeast(0) else 0
    val pending = PendingSettingsChange(PASSWORD_KEY, hash, nowMs, nowMs + waitMinutes * 60_000L)
    return copy(settingsChangeDelayConfig2 = config.copy(pendingChanges = others + pending))
}

/** Removing the password only makes the rules stronger, so it never waits. */
fun Settings.withoutPassword(): Settings {
    val config = settingsChangeDelayConfig2
    return copy(settingsChangeDelayConfig2 = config.copy(
        passwordHash = "",
        pendingChanges = config.pendingChanges.filterNot { it.field == PASSWORD_KEY }
    ))
}

/**
 * Ends the wait of the change named [key], or of the time pass with that id, if [password] is
 * right. Null when refused.
 */
fun Settings.skipWait(key: String, password: String, nowMs: Long, isLocked: Boolean): Settings? {
    val config = settingsChangeDelayConfig2
    if (key == PASSWORD_KEY || config.isHeldByLock(isLocked)) return null
    val isChange = config.pendingChanges.any { it.field == key }
    val isPass = appPasses.any { it.id == key && it.isWaiting(nowMs) }
    if (!isChange && !isPass) return null
    if (config.passwordHash.isEmpty() || !DelayPassword.matches(password, config.passwordHash)) return null
    return copy(
        settingsChangeDelayConfig2 = config.copy(
            pendingChanges = config.pendingChanges.map {
                if (it.field == key) it.copy(appliesAtMs = nowMs) else it
            }
        ),
        appPasses = appPasses.map { if (it.id == key) it.copy(readyAtMs = nowMs) else it }
    )
}

/** Salted PBKDF2, so the stored settings never hold the password itself. */
object DelayPassword {
    const val MIN_LENGTH = 6
    private const val ITERATIONS = 120_000

    fun hash(password: String): String {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        return hex(salt) + ":" + hex(derive(password, salt))
    }

    fun matches(password: String, stored: String): Boolean = runCatching {
        val (salt, expected) = stored.split(":")
        MessageDigest.isEqual(derive(password, bytes(salt)), bytes(expected))
    }.getOrDefault(false)

    private fun derive(password: String, salt: ByteArray): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(password.toCharArray(), salt, ITERATIONS, 256))
            .encoded

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

    private fun bytes(hex: String) = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}

package neth.iecal.curbox.data.models

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** What it takes to make one setting weaker. Stored by name, so never rename an entry. */
enum class LockMethod {
    /** The change waits out its delay. */
    DELAY,
    /** The secret password starts it at once. Without it, only after [LockRule.FORGOT_PASSWORD_MINUTES]. */
    PASSWORD,
    /** The delay or the password, whichever comes first. */
    EITHER,
    /** The delay first, then the password. */
    BOTH
}

/** One setting's own lock. A setting without one follows the general delay. */
data class LockRule(
    val delayMinutes: Int = 0,
    val method: LockMethod = LockMethod.DELAY
) {
    /** Whether this rule holds anything back at all. */
    val isActive: Boolean
        get() = method == LockMethod.PASSWORD || method == LockMethod.BOTH || delayMinutes > 0

    val usesPassword: Boolean get() = method != LockMethod.DELAY

    /** How long a weaker change waits if the password is never typed. */
    val automaticWaitMs: Long
        get() = when (method) {
            LockMethod.DELAY, LockMethod.EITHER -> delayMinutes
            LockMethod.PASSWORD, LockMethod.BOTH -> FORGOT_PASSWORD_MINUTES
        } * 60_000L

    /** Whether moving from [old] to this rule never makes a weaker change easier. */
    fun isSameOrStricterThan(old: LockRule): Boolean {
        if (!old.isActive) return true
        val delayKept = delayMinutes >= old.delayMinutes
        return when (old.method) {
            LockMethod.DELAY -> delayKept && (method == LockMethod.DELAY || method == LockMethod.BOTH)
            LockMethod.PASSWORD -> method == LockMethod.PASSWORD || method == LockMethod.BOTH
            LockMethod.EITHER -> delayKept || method == LockMethod.PASSWORD
            LockMethod.BOTH -> method == LockMethod.BOTH && delayKept
        }
    }

    companion object {
        const val MAX_DELAY_MINUTES = 7 * 24 * 60
        /** About three months, as in Commitment Lock, so a lost password never locks forever. */
        const val FORGOT_PASSWORD_MINUTES = 90 * 24 * 60
    }
}

/** A waiting change to a setting's own rule is stored under this prefix and the setting's name. */
const val LOCK_RULE_PREFIX = "LOCK_RULE:"

/** A waiting removal of a forgotten password. */
const val PASSWORD_RESET_KEY = "PASSWORD_RESET"

/** The general delay, seen as a rule. */
val SettingsChangeDelayConfig.generalRule: LockRule
    get() = LockRule(
        if (isEnabled) delayMinutes.coerceIn(0, SettingsChangeDelayConfig.MAX_DELAY_MINUTES) else 0
    )

/** The rule that guards [field] right now: its own, or else the general delay. */
fun SettingsChangeDelayConfig.ruleFor(field: GatedSettingsField): LockRule =
    fieldRules[field.name]
        ?.let { it.copy(delayMinutes = it.delayMinutes.coerceIn(0, LockRule.MAX_DELAY_MINUTES)) }
        ?: generalRule

/**
 * Gives [field] its own [rule], or with null makes it follow the general delay again. Only the
 * rule [field] has now decides how long this waits, so no other setting has to be unlocked.
 * A rule that uses the password is refused while there is no password.
 */
fun Settings.requestLockRule(
    field: GatedSettingsField,
    rule: LockRule?,
    nowMs: Long,
    isLocked: Boolean
): Settings {
    val config = settingsChangeDelayConfig2
    if (rule != null && rule.usesPassword && config.passwordHash.isEmpty()) return this
    val key = LOCK_RULE_PREFIX + field.name
    val others = config.pendingChanges.filterNot { it.field == key }
    val old = config.ruleFor(field)
    val new = rule ?: config.generalRule
    val heldByLock = config.isHeldByLock(isLocked)

    if (new.isSameOrStricterThan(old) || (!old.isActive && !heldByLock)) {
        val rules = if (rule == null) config.fieldRules - field.name else config.fieldRules + (field.name to rule)
        return copy(settingsChangeDelayConfig2 = config.copy(fieldRules = rules, pendingChanges = others))
    }
    val pending = PendingSettingsChange(
        field = key,
        // "" stands for following the general delay.
        newValueJson = rule?.let { "${it.delayMinutes}:${it.method.name}" }.orEmpty(),
        requestedAtMs = nowMs,
        appliesAtMs = nowMs + old.automaticWaitMs
    )
    return copy(settingsChangeDelayConfig2 = config.copy(pendingChanges = others + pending))
}

/** Writes a due rule change or password removal. Null when [change] is neither. */
fun Settings.applyLockChange(change: PendingSettingsChange): Settings? {
    val config = settingsChangeDelayConfig2
    if (change.field == PASSWORD_RESET_KEY) {
        return copy(settingsChangeDelayConfig2 = config.copy(passwordHash = ""))
    }
    if (!change.field.startsWith(LOCK_RULE_PREFIX)) return null
    val name = change.field.removePrefix(LOCK_RULE_PREFIX)
    val parts = change.newValueJson.split(":")
    val rules = if (change.newValueJson.isEmpty()) {
        config.fieldRules - name
    } else {
        val minutes = parts.getOrNull(0)?.toIntOrNull() ?: return null
        val method = LockMethod.values().find { it.name == parts.getOrNull(1) } ?: return null
        config.fieldRules + (name to LockRule(minutes, method))
    }
    return copy(settingsChangeDelayConfig2 = config.copy(fieldRules = rules))
}

/** The rule that decides whether the password may start the waiting change stored under [key]. */
private fun SettingsChangeDelayConfig.ruleForPending(key: String): LockRule? {
    val name = key.removePrefix(LOCK_RULE_PREFIX)
    return GatedSettingsField.values().find { it.name == name }?.let { ruleFor(it) }
}

/** When the password starts working for [change], or null when it never will. */
fun SettingsChangeDelayConfig.passwordOpensAtMs(change: PendingSettingsChange): Long? {
    if (passwordHash.isEmpty()) return null
    val rule = ruleForPending(change.field) ?: return null
    return when (rule.method) {
        LockMethod.DELAY -> null
        LockMethod.PASSWORD, LockMethod.EITHER -> change.requestedAtMs
        LockMethod.BOTH -> change.requestedAtMs + rule.delayMinutes * 60_000L
    }
}

/**
 * Marks the waiting change under [key] as due if [password] is right and its rule allows it.
 * Null otherwise. The password never opens the Commitment Lock: "After I unlock" still holds.
 */
fun Settings.openWithPassword(key: String, password: String, nowMs: Long): Settings? {
    val config = settingsChangeDelayConfig2
    val change = config.pendingChanges.find { it.field == key } ?: return null
    val opensAt = config.passwordOpensAtMs(change) ?: return null
    if (nowMs < opensAt || !LockPassword.matches(password, config.passwordHash)) return null
    return copy(settingsChangeDelayConfig2 = config.copy(
        pendingChanges = config.pendingChanges.map { if (it.field == key) it.copy(appliesAtMs = nowMs) else it }
    ))
}

/**
 * Sets the first password, or changes it when [current] is right. Null when refused. The first one
 * applies at once, since no rule can use a password before there is one.
 */
fun Settings.withPassword(current: String, new: String): Settings? {
    val config = settingsChangeDelayConfig2
    if (new.length < LockPassword.MIN_LENGTH) return null
    if (config.passwordHash.isNotEmpty() && !LockPassword.matches(current, config.passwordHash)) return null
    return copy(settingsChangeDelayConfig2 = config.copy(
        passwordHash = LockPassword.hash(new),
        pendingChanges = config.pendingChanges.filterNot { it.field == PASSWORD_RESET_KEY }
    ))
}

/** Starts the long wait that removes a forgotten password. */
fun Settings.requestPasswordReset(nowMs: Long): Settings {
    val config = settingsChangeDelayConfig2
    if (config.passwordHash.isEmpty() || config.pendingChanges.any { it.field == PASSWORD_RESET_KEY }) return this
    val pending = PendingSettingsChange(
        field = PASSWORD_RESET_KEY,
        requestedAtMs = nowMs,
        appliesAtMs = nowMs + LockRule.FORGOT_PASSWORD_MINUTES * 60_000L
    )
    return copy(settingsChangeDelayConfig2 = config.copy(pendingChanges = config.pendingChanges + pending))
}

/** Salted PBKDF2, so the stored settings and their backups never hold the password itself. */
object LockPassword {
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

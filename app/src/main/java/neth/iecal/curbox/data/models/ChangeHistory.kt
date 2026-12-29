package neth.iecal.curbox.data.models

/** Something that happened to a change that had to wait. [atMs] is the phone's clock. */
data class ChangeLogEntry(
    val atMs: Long = 0L,
    val event: String = "",
    val field: String = "",
    val details: String = ""
) {
    companion object {
        const val REQUESTED = "requested"
        const val APPLIED = "applied"
        const val CANCELLED = "cancelled"
        const val MAX_ENTRIES = 30
    }
}

/**
 * Adds to the history what happened between [before] and these settings: each change that started
 * to wait, and each that stopped waiting, which [ended] names. Newest first.
 */
fun Settings.withHistory(
    before: Settings,
    ended: String,
    atMs: Long,
    describe: (PendingSettingsChange) -> String
): Settings {
    val old = before.settingsChangeDelayConfig2.pendingChanges
    val new = settingsChangeDelayConfig2.pendingChanges
    fun PendingSettingsChange.id() = "$key@$requestedAtMs"
    val oldKeys = old.map { it.id() }.toSet()
    val newKeys = new.map { it.id() }.toSet()
    val entries = new.filter { it.id() !in oldKeys }
        .map { ChangeLogEntry(atMs, ChangeLogEntry.REQUESTED, it.field, describe(it)) } +
        old.filter { it.id() !in newKeys }.map { ChangeLogEntry(atMs, ended, it.field, describe(it)) }
    return if (entries.isEmpty()) this
    else copy(changeHistory = (entries.asReversed() + changeHistory).take(ChangeLogEntry.MAX_ENTRIES))
}

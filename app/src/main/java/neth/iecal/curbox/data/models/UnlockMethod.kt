package neth.iecal.curbox.data.models

/** Ways a group may be opened for a while, from the loosest to the strictest. */
object UnlockMethod {
    /** Right away after the warning screen checks, or after the change delay. */
    const val NOW = "NOW"
    /** Only by asking ahead and waiting for the change delay. */
    const val AFTER_DELAY = "AFTER_DELAY"
    const val NEVER = "NEVER"

    fun strictness(method: String): Int = when (method) {
        NEVER -> 2
        AFTER_DELAY -> 1
        else -> 0
    }
}

/** The warning screen as the group's unlock method allows it, so it offers no way in otherwise. */
fun AppGroup.withUnlockRule(): AppGroup =
    if (unlockMethod == UnlockMethod.NOW) this
    else copy(warningScreenConfig = warningScreenConfig.copy(isProceedDisabled = true))

/** A check beyond waiting a few seconds, which makes opening a whole group right away reasonable. */
val AppBlockerWarningScreenConfig.hasUnlockCheck: Boolean
    get() = isQrUnlockRequirementEnabled || isNfcUnlockRequirementEnabled || isTypingRequirementEnabled ||
        isAdaptiveMathRequirementEnabled || isFocusGoalRequirementEnabled ||
        isFriendUnlockRequirementEnabled || externalUnlockCondition != null

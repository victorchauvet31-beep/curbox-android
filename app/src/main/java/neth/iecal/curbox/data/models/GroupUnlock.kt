package neth.iecal.curbox.data.models

/** A proof, set up on the warning screen, that skips a group's unlock delay. */
val AppBlockerWarningScreenConfig.canSkipDelay: Boolean
    get() = isQrUnlockRequirementEnabled || isNfcUnlockRequirementEnabled || externalUnlockCondition != null

/** False when the warning screen is set to never let the user back in. */
val AppGroup.canBeUnlocked: Boolean
    get() = !warningScreenConfig.isProceedDisabled && !warningScreenConfig.isWarningDialogHidden

/**
 * The warning screen as the group's delay allows it. With a delay it offers no way in, unless the
 * group's proof skips the whole wait.
 */
fun AppGroup.withUnlockRule(): AppGroup =
    if (delayMinutes <= 0 || (warningScreenConfig.canSkipDelay && skipDelayMinutes <= 0)) this
    else copy(warningScreenConfig = warningScreenConfig.copy(isProceedDisabled = true))

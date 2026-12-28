package neth.iecal.curbox.data.models

/** An NFC tag, QR code or goal that has to be shown before the group can be unlocked. */
val AppBlockerWarningScreenConfig.hasUnlockTask: Boolean
    get() = isQrUnlockRequirementEnabled || isNfcUnlockRequirementEnabled || externalUnlockCondition != null

/** False when the warning screen is set to never let the user back in. */
val AppGroup.canBeUnlocked: Boolean
    get() = !warningScreenConfig.isProceedDisabled && !warningScreenConfig.isWarningDialogHidden

val Settings.changeDelayMinutes: Int
    get() = settingsChangeDelayConfig2.let { if (it.isEnabled) it.delayMinutes.coerceAtLeast(0) else 0 }

/** How long unlocking the group takes: its own delay, or else the change delay. */
fun AppGroup.unlockDelayMinutes(changeDelayMinutes: Int): Int =
    if (hasCustomDelay) delayMinutes.coerceAtLeast(0) else changeDelayMinutes

/**
 * The warning screen as the group's delay allows it. With a delay it offers no way in, since
 * the unlock has to be asked for ahead.
 */
fun AppGroup.withUnlockRule(changeDelayMinutes: Int): AppGroup =
    if (unlockDelayMinutes(changeDelayMinutes) <= 0) this
    else copy(warningScreenConfig = warningScreenConfig.copy(isProceedDisabled = true))

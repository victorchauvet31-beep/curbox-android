package neth.iecal.curbox.ui.fragments.main.reducers.blockertools.shared

import neth.iecal.curbox.Constants
import neth.iecal.curbox.data.models.AppBlockerWarningScreenConfig
import neth.iecal.curbox.data.models.AppGroup

/**
 * Starts an unlock that has waited out its delay. The groups' "Wait before you can go in" still
 * applies here, shown on its own screen. Without one, it starts right away.
 */
fun DisableWarningGate.startAfterWait(groups: List<AppGroup>, onStart: () -> Unit) {
    val longest = groups.maxByOrNull { it.warningScreenConfig.proceedDelayInSecs }
    val config = longest?.warningScreenConfig
    if (longest == null || config == null || config.proceedDelayInSecs <= 0) {
        onStart()
        return
    }
    val waitOnly = AppBlockerWarningScreenConfig(
        message = config.message,
        proceedDelayInSecs = config.proceedDelayInSecs
    )
    launch(Constants.WARNING_SCREEN_MODE_APP_BLOCKER, longest.id, waitOnly, onStart)
}

package neth.iecal.curbox.blockers

import android.util.Log
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import neth.iecal.curbox.CrashLogger
import neth.iecal.curbox.data.models.Settings
import neth.iecal.curbox.services.BaseBlockingService
import neth.iecal.curbox.utils.WebFilter
import neth.iecal.curbox.utils.WebFilterRules
import neth.iecal.curbox.utils.WebsiteLists

/** Sends the website rules to the extension when Bare Browser is in use and they have changed. */
class WebFilterSender {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var service: BaseBlockingService

    @Volatile
    private var settings: Settings? = null
    private var checkedAtMs = 0L

    fun setup(service: BaseBlockingService) {
        this.service = service
        scope.launch {
            try {
                service.dataStoreManager.settings.collectLatest {
                    settings = it
                    checkedAtMs = 0L
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                CrashLogger(service).logNonFatalError(e)
            }
        }
    }

    /** Called for every event, on the background worker. */
    fun onEvent(event: AccessibilityEvent) {
        if (event.packageName?.toString() != WebFilter.BROWSER) return
        val now = System.currentTimeMillis()
        if (now - checkedAtMs in 0 until CHECK_EVERY_MS) return
        val current = settings ?: return
        checkedAtMs = now
        if (!WebFilter.isEnabled(service)) return
        // Another app may be in front while the browser still sends events.
        if (service.activeAppPackage() != WebFilter.BROWSER) return
        try {
            val groups = WebFilterRules.groups(current, current.waitClock.now().timeMs, now) {
                WebsiteLists.read(service, it)
            }
            WebFilter.send(service, groups)
        } catch (e: Exception) {
            Log.e("WebFilterSender", "Could not send the website rules", e)
            CrashLogger(service).logNonFatalError(e)
        }
    }

    fun onDestroy() = scope.cancel()

    private companion object {
        const val CHECK_EVERY_MS = 3_000L
    }
}

package neth.iecal.curbox.blockers

import android.content.ComponentName
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import neth.iecal.curbox.R
import neth.iecal.curbox.services.BaseBlockingService
import neth.iecal.curbox.utils.DataStoreManager

/**
 * The voice assistant lives inside the Google app, so that app cannot be blocked without losing it.
 * This keeps the assistant panel and sends the user home from every other screen of the app.
 */
class GoogleAssistantOnly {

    companion object {
        private const val GOOGLE_APP = "com.google.android.googlequicksearchbox"
        private const val ASSISTANT_PANEL = "com.google.android.apps.search.assistant.surfaces.voice.robin.ui.floaty."
        /** Only passes on to another screen, which is checked when it opens. */
        private const val GATEWAY = "com.google.apps.tiktok.nav.gateway."

        /** Whether this screen of the Google app may stay open. */
        fun isAllowedScreen(className: String): Boolean =
            className.startsWith(ASSISTANT_PANEL) || className.startsWith(GATEWAY)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var service: BaseBlockingService? = null
    @Volatile
    private var isOn = false

    fun setup(service: BaseBlockingService) {
        this.service = service
        scope.launch {
            DataStoreManager(service).settings.map { it.isGoogleAssistantOnly }
                .distinctUntilChanged()
                .collect { isOn = it }
        }
    }

    fun onEvent(event: AccessibilityEvent) {
        val service = service ?: return
        if (!isOn || event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        if (event.packageName?.toString() != GOOGLE_APP) return
        val className = event.className?.toString() ?: return
        if (isAllowedScreen(className)) return
        // Views and menus report window changes too. Only whole screens are declared as activities.
        val isScreen = runCatching {
            service.packageManager.getActivityInfo(ComponentName(GOOGLE_APP, className), 0)
        }.isSuccess
        if (!isScreen) return

        service.pressHome()
        Toast.makeText(service, R.string.google_assistant_only_blocked, Toast.LENGTH_SHORT).show()
    }

    fun onDestroy() {
        scope.cancel()
        service = null
    }
}

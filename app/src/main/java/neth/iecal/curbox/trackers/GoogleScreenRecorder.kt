package neth.iecal.curbox.trackers

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Rect
import android.view.accessibility.AccessibilityEvent
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Notes which screens of the Google and Gemini apps open, so a rule can later tell the voice
 * assistant apart from the rest. Only the screen's class name, its kind of window and how much of
 * the display it covers are kept, never anything shown on it. The service writes the file and the
 * app reads it, since they run in different processes.
 */
class GoogleScreenRecorder(private val service: AccessibilityService) {

    companion object {
        private const val FILE_NAME = "google_screens.txt"
        private const val MAX_LINES = 80
        private val PACKAGES = setOf(
            "com.google.android.googlequicksearchbox",
            "com.google.android.apps.bard"
        )

        fun read(context: Context): String =
            file(context).takeIf { it.exists() }?.readText().orEmpty()

        fun clear(context: Context) {
            file(context).delete()
        }

        private fun file(context: Context) = File(context.filesDir, FILE_NAME)
    }

    private var lastScreen = ""

    fun onEvent(event: AccessibilityEvent) {
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val packageName = event.packageName?.toString() ?: return
        if (packageName !in PACKAGES) return

        val window = service.windows.firstOrNull { it.id == event.windowId }
        val bounds = Rect().also { window?.getBoundsInScreen(it) }
        val screenHeight = service.resources.displayMetrics.heightPixels
        val height = if (window == null || screenHeight <= 0) "?"
        else "${(bounds.height() * 100 / screenHeight).coerceAtMost(100)}%"

        val screen = "${packageName.substringAfterLast('.')} ${event.className} " +
            "window=${window?.type ?: "?"} height=$height"
        if (screen == lastScreen) return
        lastScreen = screen

        val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        val lines = read(service).lines().filter { it.isNotEmpty() } + "$time $screen"
        file(service).writeText(lines.takeLast(MAX_LINES).joinToString("\n"))
    }
}

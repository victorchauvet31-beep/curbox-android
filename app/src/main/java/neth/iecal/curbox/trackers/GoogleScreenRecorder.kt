package neth.iecal.curbox.trackers

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Rect
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Notes what the assistant panel of the Google app is made of, to find out whether a video player
 * in it can be told apart. Only each element's type, id and size are kept, never its text. The
 * service writes the file and the app reads it, since they run in different processes.
 */
class GoogleScreenRecorder(
    private val service: AccessibilityService,
    private val onError: (Exception) -> Unit
) {

    companion object {
        private const val FILE_NAME = "google_screens.txt"
        private const val MAX_LINES = 400
        private const val MAX_NODES = 1500
        private const val LOOK_EVERY_MS = 1000L
        private const val MAX_LOOKS = 120
        private const val GOOGLE_APP = "com.google.android.googlequicksearchbox"

        fun read(context: Context): String =
            file(context).takeIf { it.exists() }?.readText().orEmpty()

        fun clear(context: Context) {
            file(context).delete()
        }

        private fun file(context: Context) = File(context.filesDir, FILE_NAME)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var looking: Job? = null

    /** Starts looking when the Google app shows something. The looking happens off the main thread. */
    fun onEvent(event: AccessibilityEvent) {
        if (event.packageName?.toString() != GOOGLE_APP || looking?.isActive == true) return
        looking = scope.launch {
            try {
                var looks = 0
                while (looks++ < MAX_LOOKS && look()) delay(LOOK_EVERY_MS)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                onError(e)
            }
        }
    }

    fun onDestroy() {
        scope.cancel()
    }

    /** Adds what was not seen yet. False once the Google app has no window left. */
    private fun look(): Boolean {
        val found = LinkedHashSet<String>()
        var isShown = false
        var count = 0
        val screen = service.resources.displayMetrics
        for (window in service.windows) {
            val root = window.root ?: continue
            if (root.packageName?.toString() != GOOGLE_APP) continue
            isShown = true
            val queue = ArrayDeque<AccessibilityNodeInfo>()
            queue.add(root)
            while (queue.isNotEmpty() && count++ < MAX_NODES) {
                val node = queue.removeFirst()
                val bounds = Rect().also { node.getBoundsInScreen(it) }
                // Sizes are rounded to tens, so scrolling and animations add fewer lines.
                val width = bounds.width() * 10 / screen.widthPixels.coerceAtLeast(1) * 10
                val height = bounds.height() * 10 / screen.heightPixels.coerceAtLeast(1) * 10
                val id = node.viewIdResourceName?.substringAfter('/') ?: "-"
                found.add("${node.className} id=$id w=$width h=$height")
                for (i in 0 until node.childCount) node.getChild(i)?.let(queue::add)
            }
        }
        if (found.isNotEmpty()) add(found)
        return isShown
    }

    private fun add(found: Set<String>) {
        val lines = read(service).lines().filter { it.isNotEmpty() }
        val seen = lines.mapTo(HashSet()) { it.substringAfter(' ') }
        val fresh = found.filterNot { it in seen }
        if (fresh.isEmpty()) return
        val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        file(service).writeText((lines + fresh.map { "$time $it" }).takeLast(MAX_LINES).joinToString("\n"))
    }
}

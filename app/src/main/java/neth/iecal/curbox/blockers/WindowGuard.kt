package neth.iecal.curbox.blockers

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.TextView
import com.google.android.material.color.MaterialColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import neth.iecal.curbox.CrashLogger
import neth.iecal.curbox.R
import neth.iecal.curbox.services.BaseBlockingService
import neth.iecal.curbox.utils.AppThemes

/**
 * Keeps blocked apps out of split screen, pop up windows and picture in picture, where they show
 * without ever becoming the app in front. They are not paused, so they go on in the background.
 */
class WindowGuard(private val appBlocker: AppBlocker) {

    private companion object {
        /** A window has to still be there after this long, so passing animations are left alone. */
        const val SETTLE_MS = 600L
        const val HOME_EVERY_MS = 3_000L
    }

    private class Floating(val packageName: String, val bounds: Rect, val window: AccessibilityWindowInfo)

    private lateinit var service: BaseBlockingService
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val checks = Channel<Unit>(Channel.CONFLATED)

    /** Covers on screen, by window id. */
    private val covers = mutableMapOf<Int, TextView>()
    private var lastHomeAt = 0L

    fun setup(service: BaseBlockingService) {
        this.service = service
        scope.launch {
            for (check in checks) {
                try {
                    lookAtWindows()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    CrashLogger(service).logNonFatalError(e)
                }
            }
        }
    }

    fun onEvent(event: AccessibilityEvent) {
        if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED ||
            event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        ) checks.trySend(Unit)
    }

    fun onDestroy() {
        scope.cancel()
        checks.close()
        covers.keys.toList().forEach(::uncover)
    }

    private suspend fun lookAtWindows() {
        val first = blockedFloating()
        if (first.isNotEmpty()) delay(SETTLE_MS)
        val floating = if (first.isEmpty()) first else blockedFloating()

        val ids = floating.map { it.window.id }.toSet()
        (covers.keys - ids).toList().forEach(::uncover)
        floating.forEach(::cover)

        var goHome = false
        floating.forEach {
            if (it.window.isInPictureInPictureMode) {
                // Closes the small video where the phone allows it. The cover hides it if not.
                it.window.root?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_DISMISS.id)
            } else {
                goHome = true
            }
        }
        val now = System.currentTimeMillis()
        if (goHome && now - lastHomeAt > HOME_EVERY_MS) {
            lastHomeAt = now
            service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
        }
        // Window events do not tell everything, such as an unlock that starts, so look again.
        if (floating.isNotEmpty()) {
            scope.launch {
                delay(SETTLE_MS)
                checks.trySend(Unit)
            }
        }
    }

    private suspend fun blockedFloating(): List<Floating> = withContext(Dispatchers.IO) {
        val screen = service.resources.displayMetrics
        val screenArea = screen.widthPixels.toLong() * screen.heightPixels
        val apps = service.windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        val packages = apps.associateWith { it.root?.packageName?.toString() }
        // Curbox's own screen over an app shrinks what is seen of it, which is not a small window.
        val curboxIsUp = service.packageName in packages.values

        apps.mapNotNull { window ->
            val packageName = packages[window] ?: return@mapNotNull null
            val bounds = Rect().also(window::getBoundsInScreen)
            val isSmall = bounds.width().toLong() * bounds.height() < screenArea * 3 / 4
            val isFloating = window.isInPictureInPictureMode || (isSmall && !curboxIsUp)
            if (isFloating && appBlocker.isBlockedNow(packageName)) {
                Floating(packageName, bounds, window)
            } else {
                null
            }
        }
    }

    /** Lets touches through: a cover that took them would hide its own window from the next look. */
    private fun cover(floating: Floating) {
        val params = WindowManager.LayoutParams(
            floating.bounds.width(),
            floating.bounds.height(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.OPAQUE
        ).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            x = floating.bounds.left
            y = floating.bounds.top
        }
        val manager = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val existing = covers[floating.window.id]
        if (existing != null) {
            manager.updateViewLayout(existing, params)
            return
        }
        val themed = AppThemes.wrap(service)
        val view = TextView(themed).apply {
            setText(R.string.blocked_window_cover)
            gravity = Gravity.CENTER
            setBackgroundColor(MaterialColors.getColor(themed, com.google.android.material.R.attr.colorSurface, 0))
            setTextColor(MaterialColors.getColor(themed, com.google.android.material.R.attr.colorOnSurface, 0))
        }
        manager.addView(view, params)
        covers[floating.window.id] = view
    }

    private fun uncover(id: Int) {
        val view = covers.remove(id) ?: return
        (service.getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(view)
    }
}

package neth.iecal.curbox.ui.views

import android.content.Context
import android.transition.AutoTransition
import android.transition.TransitionManager
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import neth.iecal.curbox.R
import neth.iecal.curbox.data.models.GatedSettingsField
import neth.iecal.curbox.data.models.GroupBreak
import neth.iecal.curbox.data.models.Settings
import neth.iecal.curbox.databinding.ViewWaitingChangeBinding
import neth.iecal.curbox.utils.DataStoreManager
import neth.iecal.curbox.utils.SettingsChangeDelayUtils
import neth.iecal.curbox.utils.TimeTools
import neth.iecal.curbox.utils.WaitingChange

/**
 * Sits next to a rule whose weaker change is still waiting. It says that the rule keeps working,
 * what will change and when, and lets the user take the change back.
 */
class WaitingChangeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : MaterialCardView(context, attrs) {

    private val binding = ViewWaitingChangeBinding.inflate(LayoutInflater.from(context), this)
    private var change: WaitingChange? = null
    private var breakState: BreakState? = null
    private var onStart: (() -> Unit)? = null
    private var onPassword: (() -> Unit)? = null
    private val tick = Runnable { if (breakState != null) renderBreak() else renderText() }

    private class BreakState(val groupBreak: GroupBreak, val settings: Settings, val isLocked: Boolean)

    init {
        isVisible = false
    }

    /** Follows the waiting change of a whole settings field for as long as [owner] lives. */
    fun bindTo(owner: LifecycleOwner, field: GatedSettingsField) {
        val dataStore = DataStoreManager(context)
        val text = WaitingChangeText(context)
        owner.lifecycleScope.launch {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                dataStore.liveAndRequested
                    .map { settings ->
                        val waiting = settings.waitingChange(field)
                        waiting to if (waiting == null) emptyList() else text.details(field, settings)
                    }
                    .flowOn(Dispatchers.Default)
                    .distinctUntilChanged()
                    .collect { (waiting, details) ->
                        val container = parent as? ViewGroup
                        if (container?.isLaidOut == true && isVisible != (waiting != null)) {
                            TransitionManager.beginDelayedTransition(container, AutoTransition().setDuration(200))
                        }
                        show(waiting, details) {
                            owner.lifecycleScope.launch { dataStore.cancelPendingSettingsChange(field.name) }
                        }
                    }
            }
        }
    }

    /**
     * Shows a break that has not started yet: how long it still waits, then the button that starts
     * its time. Hidden for null and for a running break, which is no longer waiting for anything.
     */
    fun showBreak(
        groupBreak: GroupBreak?,
        settings: Settings,
        isLocked: Boolean,
        details: String,
        onStart: () -> Unit,
        onCancel: () -> Unit,
        onPassword: () -> Unit,
        showRunning: Boolean = false
    ) {
        change = null
        removeCallbacks(tick)
        breakState = groupBreak?.takeIf { showRunning || !it.isStarted }?.let { BreakState(it, settings, isLocked) }
        isVisible = breakState != null
        if (breakState == null) return
        binding.textWaitingDetails.isVisible = details.isNotEmpty()
        binding.textWaitingDetails.text = details
        binding.btnUndoWaiting.setText(
            if (groupBreak?.isStarted == true) R.string.break_stop else R.string.waiting_keep_on
        )
        binding.btnUndoWaiting.setOnClickListener { onCancel() }
        this.onStart = onStart
        this.onPassword = onPassword
        renderBreak()
    }

    private fun renderBreak() {
        removeCallbacks(tick)
        val state = breakState ?: return
        val config = state.settings.settingsChangeDelayConfig2
        if (state.groupBreak.isStarted) {
            val left = state.groupBreak.remainingMs(state.settings.waitClock.now().timeMs, System.currentTimeMillis())
            binding.btnStartBreak.isVisible = false
            isVisible = left > 0L
            binding.textWaiting.text =
                context.getString(R.string.break_running, SettingsChangeDelayUtils.formatWait(left))
            if (isAttachedToWindow && left > 0L) postDelayed(tick, (left - 1L) % 60_000L + 1L)
            return
        }
        val remaining = state.groupBreak.readyAtMs - state.settings.waitClock.now().timeMs
        val heldByLock = config.isHeldByLock(state.isLocked)
        val length = TimeTools.formatTimeForWidget(state.groupBreak.durationMinutes * 60_000L)
        binding.textWaiting.text = when {
            heldByLock -> context.getString(R.string.break_waiting_lock, length)
            remaining > 0L ->
                context.getString(R.string.break_waiting, length, SettingsChangeDelayUtils.formatWait(remaining))
            else -> context.getString(R.string.break_ready, length)
        }
        val canStart = !heldByLock && remaining <= 0L
        val canSkip = !heldByLock && remaining > 0L && config.passwordHash.isNotEmpty()
        binding.btnStartBreak.isVisible = canStart || canSkip
        binding.btnStartBreak.setText(if (canStart) R.string.break_start else R.string.delay_password_use)
        binding.btnStartBreak.setOnClickListener { if (canStart) onStart?.invoke() else onPassword?.invoke() }
        if (isAttachedToWindow && !heldByLock && remaining > 0L) {
            postDelayed(tick, (remaining - 1L) % 60_000L + 1L)
        }
    }

    fun show(waiting: WaitingChange?, details: List<String>, onUndo: () -> Unit) {
        breakState = null
        binding.btnStartBreak.isVisible = false
        change = waiting
        isVisible = waiting != null
        if (waiting == null) {
            removeCallbacks(tick)
            return
        }
        binding.textWaitingDetails.isVisible = details.isNotEmpty()
        binding.textWaitingDetails.text = details.joinToString("\n")
        binding.btnUndoWaiting.setText(
            when (waiting.effect) {
                WaitingChange.Effect.TURN_OFF -> R.string.waiting_keep_on
                WaitingChange.Effect.DELETE -> R.string.waiting_keep
                WaitingChange.Effect.EDIT -> R.string.waiting_undo
            }
        )
        binding.btnUndoWaiting.setOnClickListener { onUndo() }
        renderText()
    }

    private fun renderText() {
        removeCallbacks(tick)
        val waiting = change ?: return
        if (waiting.heldByLock) {
            // Only unlocking starts it, so there is no countdown to show.
            binding.textWaiting.setText(
                when (waiting.effect) {
                    WaitingChange.Effect.TURN_OFF -> R.string.waiting_turn_off_lock
                    WaitingChange.Effect.DELETE -> R.string.waiting_delete_lock
                    WaitingChange.Effect.EDIT -> R.string.waiting_edit_lock
                }
            )
            return
        }
        val remaining = waiting.remainingMs()
        binding.textWaiting.text = context.getString(
            when (waiting.effect) {
                WaitingChange.Effect.TURN_OFF -> R.string.waiting_turn_off
                WaitingChange.Effect.DELETE -> R.string.waiting_delete
                WaitingChange.Effect.EDIT -> R.string.waiting_edit
            },
            SettingsChangeDelayUtils.formatWait(remaining)
        )
        if (!isAttachedToWindow) return
        if (remaining > 0L) {
            // The text only changes when a whole minute has passed.
            postDelayed(tick, (remaining - 1L) % 60_000L + 1L)
        } else {
            SettingsChangeDelayUtils.applyDuePendingChangesAsync(context)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        tick.run()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tick)
        super.onDetachedFromWindow()
    }
}

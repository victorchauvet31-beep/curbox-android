package neth.iecal.curbox.ui.fragments.main.reducers

import android.content.Intent
import android.text.format.DateUtils
import android.widget.LinearLayout
import androidx.core.view.isVisible
import kotlinx.coroutines.delay
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import neth.iecal.curbox.R
import neth.iecal.curbox.blockers.AppBlocker
import neth.iecal.curbox.data.models.GroupBreak
import neth.iecal.curbox.ui.fragments.main.reducers.blockertools.shared.DisableWarningGate
import neth.iecal.curbox.ui.fragments.main.reducers.blockertools.shared.startAfterWait
import neth.iecal.curbox.databinding.ItemUnlockBreakBinding
import neth.iecal.curbox.utils.DataStoreManager
import neth.iecal.curbox.utils.DelayPasswordDialog
import neth.iecal.curbox.utils.LiveAndRequested
import neth.iecal.curbox.ui.views.GroupIcons

/** The one place that lists every unlock that waits, is ready to start, or is running. */
class UnlockList(
    private val fragment: Fragment,
    private val list: LinearLayout,
    private val gate: DisableWarningGate
) {

    private val dataStore = DataStoreManager(list.context)

    fun observe() {
        val owner = fragment.viewLifecycleOwner
        owner.lifecycleScope.launch {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                dataStore.liveAndRequested.collectLatest { state ->
                    val cards = render(state)
                    while (cards.isNotEmpty()) {
                        delay(1_000L)
                        cards.forEach { it() }
                    }
                }
            }
        }
    }

    /** Builds one card per unlock and returns what keeps its countdown current. */
    private fun render(state: LiveAndRequested): List<() -> Unit> {
        list.removeAllViews()
        return state.live.appBreaks.groupBy { it.batch }.values.map { breaks ->
            val card = ItemUnlockBreakBinding.inflate(fragment.layoutInflater, list, false)
            val first = breaks.first()
            card.tvName.text = names(state, breaks)
            showIcon(card, state, breaks)
            card.btnCancel.setOnClickListener { change { dataStore.cancelGroupBreak(first.batch) } }
            list.addView(card.root)
            val refresh = { refresh(card, state, breaks) }
            refresh()
            refresh
        }
    }

    private fun refresh(card: ItemUnlockBreakBinding, state: LiveAndRequested, breaks: List<GroupBreak>) {
        val first = breaks.first()
        val clockMs = state.live.waitClock.now().timeMs
        val wallMs = System.currentTimeMillis()
        card.root.isVisible = !first.isOver(clockMs, wallMs)
        val config = state.live.settingsChangeDelayConfig2
        val isLocked = !first.isStarted && config.isHeldByLock(state.isLocked)
        val waitMs = first.readyAtMs - clockMs
        val isWaiting = !first.isStarted && !isLocked && waitMs > 0L
        val isReady = !first.isStarted && !isLocked && waitMs <= 0L
        card.tvState.setText(
            when {
                first.isStarted -> R.string.unlock_card_running
                isLocked -> R.string.unlock_card_locked
                isWaiting -> R.string.unlock_card_waiting
                else -> R.string.unlock_card_ready
            }
        )
        val shownMs = when {
            first.isStarted -> first.remainingMs(clockMs, wallMs)
            isWaiting -> waitMs
            else -> first.durationMinutes * 60_000L
        }
        card.tvCountdown.text = DateUtils.formatElapsedTime((shownMs + 999L) / 1000L)
        card.btnCancel.setText(if (first.isStarted) R.string.break_stop else R.string.waiting_keep_on)
        val canSkip = isWaiting && config.passwordHash.isNotEmpty()
        card.btnStart.isVisible = isReady || canSkip
        card.btnStart.setText(if (isReady) R.string.break_start else R.string.delay_password_use)
        card.btnStart.setOnClickListener {
            if (isReady) {
                val groups = state.live.blockedAppGroups.filter { group -> breaks.any { it.groupId == group.id } }
                gate.startAfterWait(groups) { change { dataStore.startGroupBreak(first.batch) } }
            } else {
                DelayPasswordDialog.ask(fragment) { dataStore.skipWaitWithPassword(first.batch, it) }
            }
        }
    }

    private fun showIcon(card: ItemUnlockBreakBinding, state: LiveAndRequested, breaks: List<GroupBreak>) {
        val app = breaks.flatMap { it.packages }.distinct().singleOrNull()
        val icon = app?.let { runCatching { list.context.packageManager.getApplicationIcon(it) }.getOrNull() }
        val group = state.live.blockedAppGroups.find { it.id == breaks.first().groupId }
        val picture = group?.let { GroupIcons.chosen(card.root, it.icon) } ?: icon ?: group?.let {
            GroupIcons.of(card.root, it) { pkg ->
                runCatching { list.context.packageManager.getApplicationIcon(pkg) }.getOrNull()
            }
        }
        if (picture != null) card.ivIcon.setImageDrawable(picture)
        else card.ivIcon.setImageResource(R.drawable.ic_app_blocker_aesthetic)
    }

    private fun names(state: LiveAndRequested, breaks: List<GroupBreak>): String {
        val manager = list.context.packageManager
        val apps = breaks.flatMap { it.packages }.distinct().map { pkg ->
            runCatching { manager.getApplicationLabel(manager.getApplicationInfo(pkg, 0)).toString() }
                .getOrDefault(pkg)
        }
        val names = state.live.blockedAppGroups
            .filter { group -> breaks.any { it.groupId == group.id } }
            .joinToString(", ") { it.name }
        return when {
            breaks.any { it.isWebsites } -> list.context.getString(R.string.break_websites_of, names)
            apps.isNotEmpty() -> apps.joinToString(", ")
            else -> names
        }
    }

    private fun change(write: suspend () -> Unit) {
        val context = list.context.applicationContext
        fragment.viewLifecycleOwner.lifecycleScope.launch {
            write()
            context.sendBroadcast(Intent(AppBlocker.INTENT_ACTION_REFRESH_APP_BLOCKER))
        }
    }
}

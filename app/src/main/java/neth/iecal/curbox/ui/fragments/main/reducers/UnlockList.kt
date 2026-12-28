package neth.iecal.curbox.ui.fragments.main.reducers

import android.content.Intent
import android.widget.LinearLayout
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
import neth.iecal.curbox.ui.views.WaitingChangeView
import neth.iecal.curbox.utils.DataStoreManager
import neth.iecal.curbox.utils.DelayPasswordDialog
import neth.iecal.curbox.utils.LiveAndRequested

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
                dataStore.liveAndRequested.collectLatest(::render)
            }
        }
    }

    private fun render(state: LiveAndRequested) {
        val clockMs = state.live.waitClock.now().timeMs
        val wallMs = System.currentTimeMillis()
        val batches = state.live.appBreaks
            .filterNot { it.isOver(clockMs, wallMs) }
            .groupBy { it.batch }
            .values.toList()
        list.removeAllViews()
        for (breaks in batches) {
            val view = fragment.layoutInflater.inflate(R.layout.item_unlock_break, list, false) as WaitingChangeView
            val first = breaks.first()
            view.showBreak(
                first,
                state.live,
                state.isLocked,
                names(state, breaks),
                onStart = {
                    val groups = state.live.blockedAppGroups.filter { group -> breaks.any { it.groupId == group.id } }
                    gate.startAfterWait(groups) { change { dataStore.startGroupBreak(first.batch) } }
                },
                onCancel = { change { dataStore.cancelGroupBreak(first.batch) } },
                onPassword = {
                    DelayPasswordDialog.ask(fragment) { dataStore.skipWaitWithPassword(first.batch, it) }
                },
                showRunning = true
            )
            list.addView(view)
        }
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

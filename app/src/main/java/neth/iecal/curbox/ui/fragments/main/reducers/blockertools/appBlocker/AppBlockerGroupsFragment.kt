package neth.iecal.curbox.ui.fragments.main.reducers.blockertools.appBlocker

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.graphics.drawable.Drawable
import android.view.View
import neth.iecal.curbox.ui.views.GroupIcons
import androidx.core.view.isVisible
import android.widget.ImageView
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import neth.iecal.curbox.ui.fragments.main.reducers.blockertools.shared.startAfterWait
import neth.iecal.curbox.utils.ViewUtils
import androidx.appcompat.widget.PopupMenu
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.google.android.material.switchmaterial.SwitchMaterial
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import neth.iecal.curbox.Constants
import neth.iecal.curbox.R
import neth.iecal.curbox.data.models.AppGroup
import neth.iecal.curbox.data.models.Settings
import neth.iecal.curbox.ui.activity.FragmentActivity
import neth.iecal.curbox.ui.fragments.main.reducers.blockertools.shared.DisableWarningGate
import neth.iecal.curbox.ui.fragments.main.usage.SmartGroupsBottomSheet
import neth.iecal.curbox.ui.views.WaitingChangeText
import neth.iecal.curbox.ui.views.WaitingChangeView
import neth.iecal.curbox.utils.DelayPasswordDialog
import neth.iecal.curbox.utils.ListedGroup
import neth.iecal.curbox.utils.SettingsChangeDelayUtils
import neth.iecal.curbox.utils.TimeTools
import neth.iecal.curbox.utils.TemporaryDisableDialog
import neth.iecal.curbox.utils.WebFilter
import neth.iecal.curbox.utils.WaitingChange
import neth.iecal.curbox.utils.scheduleConflictsWith

class AppBlockerGroupsFragment : Fragment() {

    private val startGate = DisableWarningGate(this)

    companion object {
        const val FRAGMENT_ID = "app_blocker_groups"

        private val DIFF = object : DiffUtil.ItemCallback<ListedGroup<AppGroup>>() {
            override fun areItemsTheSame(oldItem: ListedGroup<AppGroup>, newItem: ListedGroup<AppGroup>) =
                oldItem.group.id == newItem.group.id

            override fun areContentsTheSame(oldItem: ListedGroup<AppGroup>, newItem: ListedGroup<AppGroup>) =
                oldItem == newItem
        }
    }

    private lateinit var rvGroups: RecyclerView
    private lateinit var emptyState: View
    private lateinit var fabAddGroup: FloatingActionButton

    private val viewModel: AppBlockerSettingViewModel by activityViewModels()
    private val adapter = AppGroupAdapter()
    private val disableWarningGate = DisableWarningGate(this)

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        val view = inflater.inflate(R.layout.fragment_app_blocker_groups, container, false)
        
        rvGroups = view.findViewById(R.id.rv_app_groups)
        emptyState = view.findViewById(R.id.empty_state)
        fabAddGroup = view.findViewById(R.id.fab_add_group)

        view.findViewById<Button>(R.id.btn_smart_groups).setOnClickListener {
            if (childFragmentManager.findFragmentByTag(SmartGroupsBottomSheet.TAG) == null) {
                SmartGroupsBottomSheet().show(childFragmentManager, SmartGroupsBottomSheet.TAG)
            }
        }
        view.findViewById<Button>(R.id.btn_create_own).setOnClickListener { openCreateGroup() }

        view.findViewById<Button>(R.id.btn_help).setOnClickListener {
            ViewUtils.showHelpPopup(it, getString(R.string.help_app_blocker), "https://curbox.app/docs/reducers/app-pause/")
        }
        view.findViewById<Button>(R.id.btn_menu).setOnClickListener(::showOptionsMenu)


        fabAddGroup.setOnClickListener { openCreateGroup() }

        rvGroups.layoutManager = LinearLayoutManager(requireContext())
        rvGroups.adapter = adapter

        return view
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.liveState.collectLatest { state ->
                    adapter.notifyDataSetChanged()
                    // Keeps the time left of a running break current.
                    while (state?.live?.appBreaks?.any { it.isStarted } == true) {
                        delay(20_000L)
                        adapter.notifyDataSetChanged()
                    }
                }
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.listedGroups.collectLatest { groups ->
                    val showEmpty = groups.isEmpty()
                    if ((emptyState.visibility == View.VISIBLE) != showEmpty) {
                        emptyState.animate().cancel()
                        if (showEmpty) {
                            emptyState.alpha = 0f
                            emptyState.visibility = View.VISIBLE
                            emptyState.animate().alpha(1f).setDuration(250)
                        } else {
                            emptyState.visibility = View.GONE
                        }
                    }
                    // The empty state has its own create button, so the extra one would repeat it.
                    if (showEmpty) fabAddGroup.hide() else fabAddGroup.show()
                    rvGroups.visibility = if (groups.isEmpty()) View.GONE else View.VISIBLE
                    adapter.submitList(groups)
                }
            }
        }
    }

    /** Kept, since the list is drawn again often. */
    private val appIcons = HashMap<String, Drawable?>()

    private fun appIcon(packageName: String): Drawable? = appIcons.getOrPut(packageName) {
        runCatching { requireContext().packageManager.getApplicationIcon(packageName) }.getOrNull()
    }

    inner class AppGroupAdapter :
        ListAdapter<ListedGroup<AppGroup>, AppGroupAdapter.ViewHolder>(DIFF) {

        inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val tvName: TextView = view.findViewById(R.id.tv_group_name)
            val tvDetails: TextView = view.findViewById(R.id.tv_group_details)
            val tvRemaining: TextView = view.findViewById(R.id.tv_group_remaining)
            val switchActive: SwitchMaterial = view.findViewById(R.id.switch_group_active)
            val waitingChanges: ViewGroup = view.findViewById(R.id.waiting_changes)
            val ivIcon: ImageView = view.findViewById(R.id.iv_group_icon)
            val waitingBreak: WaitingChangeView = view.findViewById(R.id.waiting_break)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_app_group, parent, false)
            return ViewHolder(view)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val item = getItem(position)
            val group = item.group
            holder.tvName.text = group.name
            val picture = GroupIcons.of(holder.itemView, group, ::appIcon)
            if (picture != null) holder.ivIcon.setImageDrawable(picture)
            else holder.ivIcon.setImageResource(R.drawable.ic_app_blocker_aesthetic)

            holder.tvDetails.text = requireContext().appGroupDetails(group)

            holder.tvRemaining.visibility = View.GONE
            holder.tvRemaining.tag = group.id
            val temporaryRemaining = group.temporarilyDisabledUntilMs - System.currentTimeMillis()
            val state = viewModel.liveState.value
            val clockMs = state?.live?.waitClock?.now()?.timeMs ?: 0L
            val wallMs = System.currentTimeMillis()
            val groupBreaks = state?.live?.appBreaks
                ?.filter { it.groupId == group.id && !it.isOver(clockMs, wallMs) }
                .orEmpty()
            val running = groupBreaks.find { it.isRunning(clockMs, wallMs) }
            // Different apps can each have one, so the banner keeps to what still needs the user.
            val groupBreak = groupBreaks.find { !it.isStarted } ?: running
            val isOffForBreak = running?.isWholeGroup == true

            if (running != null) {
                val left = SettingsChangeDelayUtils.formatRemaining(requireContext(), running.remainingMs(clockMs, wallMs))
                holder.tvRemaining.text = if (running.isWebsites) {
                    getString(R.string.break_websites_back, left)
                } else if (running.isWholeGroup) {
                    getString(R.string.break_group_back, left)
                } else {
                    getString(R.string.break_apps_back, appNames(running.packages), left)
                }
                holder.tvRemaining.visibility = View.VISIBLE
            } else if (group.temporarilyDisabledUntilMs == TemporaryDisableDialog.UNTIL_MANUALLY_ENABLED) {
                holder.tvRemaining.text =
                    getString(R.string.temporary_disable_until_manually_enabled)
                holder.tvRemaining.visibility = View.VISIBLE
            } else if (temporaryRemaining > 0L) {
                holder.tvRemaining.text = getString(
                    R.string.temporary_disable_until,
                    SettingsChangeDelayUtils.formatRemaining(
                        requireContext(),
                        temporaryRemaining
                    )
                )
                holder.tvRemaining.visibility = View.VISIBLE
            } else {
                viewLifecycleOwner.lifecycleScope.launch {
                    val remaining = viewModel.getRemainingUsageMillis(group)
                    if (holder.tvRemaining.tag != group.id) return@launch
                    if (remaining == null) {
                        holder.tvRemaining.visibility = View.GONE
                    } else {
                        holder.tvRemaining.text = if (remaining <= 0L) {
                            getString(R.string.group_no_usage_left)
                        } else {
                            getString(
                                R.string.group_usage_left,
                                TimeTools.formatTimeForWidget(remaining)
                            )
                        }
                        holder.tvRemaining.visibility = View.VISIBLE
                    }
                }
            }

            val changes = WaitingChangeText(requireContext())
            holder.waitingChanges.removeAllViews()
            item.steps.forEach { step ->
                val line = layoutInflater.inflate(R.layout.item_waiting_step, holder.waitingChanges, false)
                    as WaitingChangeView
                holder.waitingChanges.addView(line)
                line.show(step.change, changes.stepDetails(step, changes::appGroup)) {
                    viewModel.undoWaitingChange(group.id, step.requestedAtMs)
                }
            }

            holder.waitingBreak.showBreak(
                groupBreak,
                state?.live ?: Settings(),
                state?.isLocked == true,
                when {
                    groupBreak == null || groupBreak.isWholeGroup -> ""
                    groupBreak.isWebsites -> getString(R.string.break_websites_of, group.name)
                    else -> getString(R.string.break_apps, appNames(groupBreak.packages))
                },
                onStart = {
                    groupBreak?.let { ready ->
                        startGate.startAfterWait(listOf(group)) { viewModel.startBreak(ready.batch) }
                    }
                },
                onCancel = { groupBreak?.let { viewModel.cancelBreak(it.batch) } },
                onPassword = {
                    groupBreak?.let { waiting ->
                        DelayPasswordDialog.ask(this@AppBlockerGroupsFragment) {
                            viewModel.skipBreakWait(waiting.batch, it)
                        }
                    }
                }
            )

            val isOn = group.isActive && !isOffForBreak
            holder.switchActive.setOnCheckedChangeListener(null)
            holder.switchActive.isChecked = isOn

            holder.switchActive.setOnCheckedChangeListener { _, isChecked ->
                // The switch shows what works right now, so it only moves once the change is live.
                holder.switchActive.isChecked = isOn
                when {
                    !isChecked -> askToTurnOffGroup(item)
                    running != null && isOffForBreak -> viewModel.cancelBreak(running.batch)
                    else -> turnOnGroup(group)
                }
            }

            holder.itemView.setOnClickListener {
                // A group that is about to be deleted has nothing left to edit.
                if (item.waiting?.effect != WaitingChange.Effect.DELETE) openGroup(group.id)
            }
        }
    }

    private fun turnOnGroup(group: AppGroup) {
        val conflicts = group.copy(isActive = true).scheduleConflictsWith(viewModel.groups.value)
        if (conflicts.isEmpty()) {
            viewModel.setGroupActive(group.id, true)
            return
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.schedule_conflict_title)
            .setMessage(requireContext().appGroupConflictMessage(conflicts))
            .setNegativeButton(R.string.schedule_conflict_cancel, null)
            .setNeutralButton(R.string.schedule_conflict_edit_group) { _, _ -> openGroup(group.id) }
            .setPositiveButton(R.string.schedule_conflict_keep_both) { _, _ ->
                viewModel.setGroupActive(group.id, true)
            }
            .show()
    }

    private fun askToTurnOffGroup(item: ListedGroup<AppGroup>) {
        val effect = item.waiting?.effect
        if (effect == WaitingChange.Effect.TURN_OFF || effect == WaitingChange.Effect.DELETE) return
        disableWarningGate.launch(
            Constants.WARNING_SCREEN_MODE_APP_BLOCKER,
            item.group.id,
            item.group.warningScreenConfig
        ) {
            turnOffGroup(item.group)
        }
    }

    private fun turnOffGroup(group: AppGroup) {
        TemporaryDisableDialog.show(
            this,
            getString(R.string.temporary_disable_title, group.name)
        ) { minutes ->
            if (minutes == TemporaryDisableDialog.UNTIL_MANUALLY_ENABLED) {
                viewModel.setGroupActive(group.id, false)
            } else {
                viewLifecycleOwner.lifecycleScope.launch {
                    if (!viewModel.requestBreak(group.id, emptyList(), minutes.toInt())) {
                        Toast.makeText(requireContext(), R.string.break_already, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private fun appNames(packages: List<String>): String {
        val manager = requireContext().packageManager
        return packages.joinToString(", ") { pkg ->
            runCatching { manager.getApplicationLabel(manager.getApplicationInfo(pkg, 0)).toString() }
                .getOrDefault(pkg)
        }
    }

    private fun showOptionsMenu(anchor: View) {
        val popup = PopupMenu(requireContext(), anchor)
        popup.menuInflater.inflate(R.menu.menu_keyword_blocker, popup.menu)
        popup.menu.findItem(R.id.menu_help).isVisible = false
        popup.menu.findItem(R.id.menu_block_unsupported_browsers).isChecked =
            viewModel.blockUnsupportedBrowsers.value
        popup.setOnMenuItemClickListener { item ->
            if (item.itemId == R.id.menu_connect_browser) {
                connectBrowser()
                return@setOnMenuItemClickListener true
            }
            if (item.itemId != R.id.menu_block_unsupported_browsers) return@setOnMenuItemClickListener false
            viewModel.setBlockUnsupportedBrowsers(!item.isChecked)
            true
        }
        popup.show()
    }

    private fun openCreateGroup() {
        startActivity(Intent(requireContext(), FragmentActivity::class.java).apply {
            putExtra("fragment", CreateAppGroupFragment.FRAGMENT_ID)
        })
    }

    private fun connectBrowser() {
        WebFilter.enable(requireContext())
        val open = requireContext().packageManager.getLaunchIntentForPackage(WebFilter.BROWSER)
        if (open == null) {
            Toast.makeText(requireContext(), R.string.web_filter_no_browser, Toast.LENGTH_LONG).show()
            return
        }
        // The rules are sent as soon as the accessibility service sees the browser.
        startActivity(open)
    }

    private fun openGroup(groupId: String) {
        val intent = Intent(requireContext(), FragmentActivity::class.java).apply {
            putExtra("fragment", CreateAppGroupFragment.FRAGMENT_ID)
            putExtra("group_id", groupId)
        }
        startActivity(intent)
    }

}

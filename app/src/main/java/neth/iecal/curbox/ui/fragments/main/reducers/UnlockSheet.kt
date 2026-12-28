package neth.iecal.curbox.ui.fragments.main.reducers

import android.content.Context
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.Toast
import androidx.core.view.isVisible
import androidx.core.widget.ImageViewCompat
import androidx.fragment.app.FragmentManager
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.transition.AutoTransition
import androidx.transition.TransitionManager
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.color.MaterialColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import neth.iecal.curbox.Constants
import neth.iecal.curbox.CrashLogger
import neth.iecal.curbox.R
import neth.iecal.curbox.data.models.AppGroup
import neth.iecal.curbox.data.models.GroupBreak
import neth.iecal.curbox.data.models.canBeUnlocked
import neth.iecal.curbox.data.models.appUnlockTargets
import neth.iecal.curbox.data.models.withUnlockRule
import neth.iecal.curbox.data.models.AppBlockerWarningScreenConfig
import neth.iecal.curbox.data.models.changeDelayMinutes
import neth.iecal.curbox.data.models.hasUnlockTask
import neth.iecal.curbox.data.models.unlockDelayMinutes
import neth.iecal.curbox.data.models.hasWebsites
import neth.iecal.curbox.data.models.BreakWait
import neth.iecal.curbox.data.models.upgradeLegacyAppGroupConfigs
import neth.iecal.curbox.databinding.BottomSheetUnlockBinding
import neth.iecal.curbox.databinding.ItemUnlockRowBinding
import neth.iecal.curbox.ui.fragments.main.reducers.blockertools.appBlocker.AppBlockerSettingViewModel
import neth.iecal.curbox.ui.fragments.main.reducers.blockertools.shared.DisableWarningGate
import neth.iecal.curbox.utils.TemporaryDisableDialog
import neth.iecal.curbox.utils.SettingsChangeDelayUtils
import neth.iecal.curbox.utils.DataStoreManager
import neth.iecal.curbox.utils.activeWindow
import java.text.NumberFormat

/**
 * The one way to open something for a while: a group, an app or a group's websites. A group's
 * task is asked when the whole group or its websites are unlocked. An app unlocked by itself is
 * only ever asked to wait, and is listed with the apps unlocked most often first.
 */
class UnlockSheet : BottomSheetDialogFragment() {

    companion object {
        const val TAG = "unlock"

        fun show(fragments: FragmentManager) {
            if (fragments.isStateSaved || fragments.findFragmentByTag(TAG) != null) return
            UnlockSheet().show(fragments, TAG)
        }
    }

    private class AppRow(
        val packageName: String,
        val label: String,
        val icon: Drawable,
        /** What unlocking it opens, or null when it can't be unlocked by itself. */
        val targets: Map<String, List<String>>?,
        val status: String,
        val isPinned: Boolean
    )

    private class Rows(
        val groups: List<AppGroup>,
        val apps: List<AppRow>,
        val websites: List<AppGroup>
    )

    private var _binding: BottomSheetUnlockBinding? = null
    private val binding get() = _binding!!

    private val viewModel: AppBlockerSettingViewModel by viewModels()
    private val gate = DisableWarningGate(this)

    /** The turned on groups as saved, without the delay applied to their warning screens. */
    private var activeGroups: List<AppGroup> = emptyList()
    private var changeDelayMinutes = 0
    private var unlockCounts: Map<String, Int> = emptyMap()
    private var pinnedApps: List<String> = emptyList()
    private var clockMs = 0L

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        _binding = BottomSheetUnlockBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        load()
    }

    private fun load() {
        val context = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val rows = try {
                loadRows(context)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                CrashLogger(context).logNonFatalError(e)
                Rows(emptyList(), emptyList(), emptyList())
            }
            render(rows)
        }
    }

    override fun onStart() {
        super.onStart()
        // Set after the dialog is shown so the sheet opens from the bottom at its real height.
        (dialog as? BottomSheetDialog)?.behavior?.apply {
            skipCollapsed = true
            state = BottomSheetBehavior.STATE_EXPANDED
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    /** True when its schedule is on and it blocks on every open or its usage limit is used up. */
    private suspend fun isBlocking(group: AppGroup): Boolean {
        if (group.config?.schedule?.activeWindow() == null) return false
        if (group.warningScreenConfig.isOnOpenConfig) return true
        val left = viewModel.getRemainingUsageMillis(group) ?: return false
        return left <= 0L
    }

    private suspend fun loadRows(context: Context): Rows {
        val settings = DataStoreManager(context).settings.first()
        activeGroups = settings.blockedAppGroups.upgradeLegacyAppGroupConfigs().filter { it.isActive }
        changeDelayMinutes = settings.changeDelayMinutes
        unlockCounts = settings.unlockCounts
        pinnedApps = settings.pinnedUnlockApps
        clockMs = settings.waitClock.now().timeMs
        val blocking = activeGroups
            .filter { isBlocking(it.withUnlockRule(changeDelayMinutes)) }
            .map { it.id }
            .toSet()
        val apps = withContext(Dispatchers.IO) { appRows(context.packageManager, blocking) }
        val openable = activeGroups.filter { it.canBeUnlocked }
        return Rows(
            openable.filter { it.showInUnlock && it.selectedPackages.isNotEmpty() },
            apps,
            openable.filter { it.hasWebsites }
        )
    }

    private fun appRows(packageManager: PackageManager, blocking: Set<String>): List<AppRow> {
        val packages = activeGroups.flatMap { it.selectedPackages.map(String::trim) }.distinct()
        return packages.mapNotNull { packageName ->
            // An app removed from the phone can stay in a group, but there is nothing to unlock.
            val info = try {
                packageManager.getApplicationInfo(packageName, 0)
            } catch (_: PackageManager.NameNotFoundException) {
                return@mapNotNull null
            }
            val targets = appUnlockTargets(activeGroups, packageName, clockMs) { it.id in blocking }
            AppRow(
                packageName,
                packageManager.getApplicationLabel(info).toString(),
                packageManager.getApplicationIcon(info),
                targets,
                if (targets != null) delayText(delayOfApp(packageName)) else refusalText(packageName, blocking),
                packageName in pinnedApps
            )
        }.sortedWith(
            compareByDescending<AppRow> { it.isPinned }
                .thenByDescending { unlockCounts[it.packageName] ?: 0 }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.label }
        )
    }

    private fun refusalText(packageName: String, blocking: Set<String>): String {
        val holding = activeGroups.filter { group -> group.selectedPackages.any { it.trim() == packageName } }
        holding.find { !it.canBeUnlocked }?.let { return getString(R.string.unlock_row_never, it.name) }
        holding.find { it.isPriority && it.id in blocking && holding.size > 1 }
            ?.let { return getString(R.string.unlock_row_priority, it.name) }
        holding.filter { it.unlockableAtMs > clockMs }.minByOrNull { it.unlockableAtMs }
            ?.let { return activationText(it) }
        return getString(R.string.unlock_row_group_only)
    }

    private fun render(rows: Rows) {
        TransitionManager.beginDelayedTransition(binding.sheet, AutoTransition().setDuration(200))
        binding.tvEmpty.isVisible = rows.apps.isEmpty() && rows.websites.isEmpty() && rows.groups.isEmpty()
        binding.tvEmpty.setText(R.string.unlock_sheet_empty)
        binding.tvGroupsHeader.isVisible = rows.groups.isNotEmpty()
        binding.tvAppsHeader.isVisible = rows.apps.isNotEmpty()
        binding.tvWebsitesHeader.isVisible = rows.websites.isNotEmpty()
        binding.listGroups.removeAllViews()
        binding.listApps.removeAllViews()
        binding.listWebsites.removeAllViews()

        for (group in rows.groups) {
            val item = addRow(binding.listGroups, group.name, groupText(group), canUnlock = group.unlockableAtMs <= clockMs) {
                unlockGroup(group, emptyList())
            }
            item.ivIcon.setImageResource(R.drawable.ic_app_blocker_aesthetic)
        }
        for (row in rows.apps) {
            val item = addRow(binding.listApps, row.label, row.status, canUnlock = row.targets != null) {
                row.targets?.let(::unlockApp)
            }
            item.ivIcon.setImageDrawable(row.icon)
            item.btnPin.isVisible = true
            item.btnPin.setImageResource(if (row.isPinned) R.drawable.ic_pin else R.drawable.ic_pin_outline)
            item.btnPin.contentDescription =
                getString(if (row.isPinned) R.string.unlock_unpin else R.string.unlock_pin)
            ImageViewCompat.setImageTintList(
                item.btnPin,
                ColorStateList.valueOf(
                    MaterialColors.getColor(item.btnPin, com.google.android.material.R.attr.colorOnSurfaceVariant)
                )
            )
            item.btnPin.setOnClickListener {
                val context = requireContext().applicationContext
                viewLifecycleOwner.lifecycleScope.launch {
                    DataStoreManager(context).togglePinnedUnlockApp(row.packageName)
                    load()
                }
            }
        }
        for (group in rows.websites) {
            val item = addRow(binding.listWebsites, websiteSummary(group), groupText(group), canUnlock = group.unlockableAtMs <= clockMs) {
                unlockGroup(group, listOf(GroupBreak.WEBSITES))
            }
            item.ivIcon.setImageResource(R.drawable.baseline_public_24)
            ImageViewCompat.setImageTintList(
                item.ivIcon,
                ColorStateList.valueOf(
                    MaterialColors.getColor(item.ivIcon, com.google.android.material.R.attr.colorOnSurfaceVariant)
                )
            )
            // Drawn smaller than an app icon, which fills its whole square.
            val padding = (8 * resources.displayMetrics.density).toInt()
            item.ivIcon.setPadding(padding, padding, padding, padding)
        }
    }

    private fun addRow(
        list: LinearLayout,
        name: String,
        status: String,
        canUnlock: Boolean,
        onUnlock: () -> Unit
    ): ItemUnlockRowBinding {
        val item = ItemUnlockRowBinding.inflate(layoutInflater, list, false)
        item.tvName.text = name
        item.tvStatus.text = status
        item.ivOpen.isVisible = canUnlock
        if (canUnlock) {
            item.root.setOnClickListener { onUnlock() }
        } else {
            item.ivIcon.alpha = 0.6f
            item.tvName.alpha = 0.6f
        }
        list.addView(item.root)
        return item
    }

    private fun delayOf(targets: Map<String, List<String>>): Int = activeGroups
        .filter { it.id in targets.keys }
        .maxOfOrNull { it.unlockDelayMinutes(changeDelayMinutes) } ?: 0

    private fun delayOfApp(packageName: String): Int = activeGroups
        .filter { group -> group.selectedPackages.any { it.trim() == packageName } }
        .maxOfOrNull { it.unlockDelayMinutes(changeDelayMinutes) } ?: 0

    private fun activationText(group: AppGroup): String = getString(
        R.string.unlock_row_activating,
        SettingsChangeDelayUtils.formatWait(group.unlockableAtMs - clockMs)
    )

    private fun delayText(minutes: Int): String =
        if (minutes <= 0) getString(R.string.unlock_row_now)
        else getString(R.string.unlock_row_delay, SettingsChangeDelayUtils.formatWait(minutes * 60_000L))

    private fun groupText(group: AppGroup): String {
        if (group.unlockableAtMs > clockMs) return activationText(group)
        val delay = delayText(group.unlockDelayMinutes(changeDelayMinutes))
        return if (group.warningScreenConfig.hasUnlockTask) getString(R.string.unlock_row_task, delay) else delay
    }

    private fun unlockGroup(group: AppGroup, packages: List<String>) {
        unlock(mapOf(group.id to packages), listOf(group))
    }

    private fun unlockApp(targets: Map<String, List<String>>) {
        // A group with a task is opened along with the others, without its task or its screen.
        val checked = activeGroups.filter { it.id in targets.keys && !it.warningScreenConfig.hasUnlockTask }
        unlock(targets, checked)
    }

    private fun unlock(targets: Map<String, List<String>>, checked: List<AppGroup>) {
        val delay = targets.values.flatten().filter { it != GroupBreak.WEBSITES }
            .fold(delayOf(targets)) { longest, app -> maxOf(longest, delayOfApp(app)) }
        val isDelayed = delay > 0
        passWarnings(checked.mapNotNull { warningFor(it, isDelayed) }) { askDuration(targets) }
    }

    /**
     * The warning screen to pass before asking, if the group has anything to check now. With a
     * delay, "Wait before you can go in" is left for when the unlock is started.
     */
    private fun warningFor(
        group: AppGroup,
        isDelayed: Boolean
    ): Pair<String, AppBlockerWarningScreenConfig>? {
        val config = group.warningScreenConfig
        val isNeeded = config.hasUnlockTask || config.proceedLimitEnabled ||
            config.isFocusGoalRequirementEnabled || (!isDelayed && config.proceedDelayInSecs > 0)
        if (!isNeeded) return null
        return group.id to if (isDelayed) config.copy(proceedDelayInSecs = 0) else config
    }

    /** Shows each warning screen in turn, and calls [onPassed] after the last one. */
    private fun passWarnings(
        screens: List<Pair<String, AppBlockerWarningScreenConfig>>,
        onPassed: () -> Unit
    ) {
        val (groupId, config) = screens.firstOrNull() ?: return onPassed()
        gate.launch(Constants.WARNING_SCREEN_MODE_APP_BLOCKER, groupId, config) {
            passWarnings(screens.drop(1), onPassed)
        }
    }

    private fun askDuration(targets: Map<String, List<String>>) {
        TemporaryDisableDialog.show(
            this,
            getString(R.string.unlock_duration_title),
            allowUntilEnabled = false,
            isUnlock = true
        ) { minutes ->
            viewLifecycleOwner.lifecycleScope.launch {
                if (viewModel.requestBreaks(targets, minutes.toInt(), BreakWait.UNLOCK)) {
                    finishUnlocking()
                } else {
                    Toast.makeText(requireContext(), R.string.break_already, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    /** A few of the group's websites, since an imported list can hold thousands. */
    private fun websiteSummary(group: AppGroup): String {
        val typed = group.selectedKeywords.map(String::trim).filter(String::isNotEmpty)
        val listed = group.websiteLists.sumOf { it.count }
        if (typed.isEmpty()) {
            val list = group.websiteLists.singleOrNull()
            return if (list != null) {
                resources.getQuantityString(
                    R.plurals.website_list_row,
                    list.count,
                    list.name,
                    NumberFormat.getIntegerInstance().format(list.count)
                )
            } else {
                resources.getQuantityString(R.plurals.focus_group_websites, listed, listed)
            }
        }
        val shown = typed.take(2)
        val rest = typed.size - shown.size + listed
        val text = shown.joinToString(", ")
        return if (rest > 0) getString(R.string.unlock_and_more, text, rest) else text
    }

    private fun finishUnlocking() {
        if (isAdded) dismissAllowingStateLoss()
    }
}

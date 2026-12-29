package neth.iecal.curbox.ui.fragments.main.reducers.blockertools.appBlocker

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import neth.iecal.curbox.ui.views.GroupIcons
import android.widget.TextView
import android.widget.LinearLayout
import android.widget.GridLayout
import android.widget.EditText
import android.view.Gravity
import android.icu.text.BreakIterator
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import com.google.gson.Gson
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import neth.iecal.curbox.ui.fragments.main.reducers.blockertools.shared.WarningConfigFragment
import neth.iecal.curbox.CrashLogger
import kotlinx.coroutines.flow.collectLatest
import neth.iecal.curbox.Constants
import neth.iecal.curbox.R
import neth.iecal.curbox.data.models.AppBlockerWarningScreenConfig
import neth.iecal.curbox.data.models.AppGroup
import neth.iecal.curbox.data.models.AppGroupConfig
import neth.iecal.curbox.data.models.AppUsageConfig
import neth.iecal.curbox.data.models.WebsiteContent
import neth.iecal.curbox.data.models.GroupUnlockOptions
import neth.iecal.curbox.databinding.FragmentCreateAppGroupBinding
import neth.iecal.curbox.ui.activity.SelectAppsActivity
import neth.iecal.curbox.ui.fragments.main.reducers.blockertools.shared.DisableWarningGate
import neth.iecal.curbox.utils.scheduleConflictsWith
import neth.iecal.curbox.ui.openScreenOver
import neth.iecal.curbox.utils.TemporaryDisableDialog
import java.util.UUID

class CreateAppGroupFragment : Fragment() {
    companion object {
        const val FRAGMENT_ID = "create_app_group"
        private val ICON_CHOICES = listOf("🎮", "📺", "💬", "🎵", "🛒", "📰", "💼", "📚", "😴", "⚽", "💰", "📱")
    }

    private var _binding: FragmentCreateAppGroupBinding? = null
    private val binding get() = _binding!!

    private var selectedApps: ArrayList<String> = arrayListOf()
    private var isPrefilled = false
    private var autoAddNewApps = false
    private val viewModel: AppBlockerSettingViewModel by activityViewModels()
    private val disableWarningGate = DisableWarningGate(this)

    private val selectAppsLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == AppCompatActivity.RESULT_OK) {
            val apps = result.data?.getStringArrayListExtra("SELECTED_APPS")
            if (apps != null) {
                selectedApps = apps
                autoAddNewApps = result.data?.getBooleanExtra(SelectAppsActivity.EXTRA_AUTO_ADD_NEW_APPS, false) == true
                updateSelectAppsButton()
            }
        }
    }

    private var isDeleting = false

    private val iconImageLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@registerForActivityResult
        val context = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val saved = withContext(Dispatchers.IO) { runCatching { GroupIcons.save(context, uri) }.getOrNull() }
            if (saved == null) {
                Toast.makeText(context, R.string.group_icon_unreadable, Toast.LENGTH_SHORT).show()
            } else {
                setGroupIcon(saved)
            }
        }
    }

    private fun setGroupIcon(icon: String) {
        viewModel.groupIcon = icon
        showGroupIcon()
    }

    /** The icon as it will look: the chosen one, or the one made from what is selected. */
    private fun showGroupIcon() {
        val binding = _binding ?: return
        val context = binding.root.context
        val group = AppGroup(
            selectedPackages = selectedApps.toList(),
            selectedKeywords = viewModel.selectedKeywords.toList(),
            icon = viewModel.groupIcon
        )
        val picture = GroupIcons.of(binding.root, group) { pkg ->
            runCatching { context.packageManager.getApplicationIcon(pkg) }.getOrNull()
        }
        if (picture != null) binding.ivGroupIconPreview.setImageDrawable(picture)
        else binding.ivGroupIconPreview.setImageResource(R.drawable.ic_app_blocker_aesthetic)
    }

    private fun chooseIcon() {
        val context = requireContext()
        val density = resources.displayMetrics.density
        val padding = (20 * density).toInt()
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding / 2, padding, 0)
        }
        val grid = GridLayout(context).apply { columnCount = 5 }
        val input = EditText(context).apply { hint = getString(R.string.group_icon_any_emoji) }
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.group_icon)
            .setView(content)
            .setNeutralButton(R.string.group_icon_automatic) { _, _ -> setGroupIcon("") }
            .setNegativeButton(R.string.group_icon_image) { _, _ -> iconImageLauncher.launch("image/*") }
            .setPositiveButton(android.R.string.ok) { _, _ ->
                firstEmoji(input.text.toString())?.let { setGroupIcon(GroupIcons.EMOJI + it) }
            }
            .create()
        val cell = (52 * density).toInt()
        ICON_CHOICES.forEach { emoji ->
            grid.addView(TextView(context).apply {
                text = emoji
                textSize = 28f
                gravity = Gravity.CENTER
                layoutParams = ViewGroup.LayoutParams(cell, cell)
                setOnClickListener {
                    setGroupIcon(GroupIcons.EMOJI + emoji)
                    dialog.dismiss()
                }
            })
        }
        content.addView(grid)
        content.addView(input)
        dialog.show()
    }

    /** The first emoji typed, or null for plain text. */
    private fun firstEmoji(text: String): String? {
        val typed = text.trim()
        if (typed.isEmpty() || Character.isLetter(typed.codePointAt(0))) return null
        val characters = BreakIterator.getCharacterInstance().apply { setText(typed) }
        val end = characters.next()
        return if (end == BreakIterator.DONE) null else typed.substring(0, end)
    }

    private val hasWebsites: Boolean
        get() = viewModel.allowsOnlyWebsites || viewModel.selectedKeywords.isNotEmpty() ||
            viewModel.websiteLists.isNotEmpty() || viewModel.websiteCategories.isNotEmpty()

    /** Time spent on a website can't be limited, since the browser blocks them by itself. */
    private fun showUsageLimitChoice() {
        binding.btnConfigureUsage.isEnabled = !hasWebsites
        binding.btnConfigureUsage.alpha = if (hasWebsites) 0.38f else 1f
        binding.btnConfigureUsage.setIconResource(
            if (hasWebsites) R.drawable.baseline_lock_24 else R.drawable.ic_reducers
        )
        binding.btnConfigureUsage.setText(
            if (hasWebsites) R.string.usage_limit_off_with_websites else R.string.configure_group_usage
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val groupId = requireActivity().intent.getStringExtra("group_id") ?: arguments?.getString("group_id")
        // A new group must not take over the choices of the group edited before it.
        if (groupId == null && savedInstanceState == null) {
            viewModel.unlockOptions = GroupUnlockOptions()
            viewModel.allowsOnlyWebsites = false
            viewModel.groupIcon = ""
            viewModel.blockedContent = WebsiteContent.PAGE
            viewModel.websiteCategories = linkedSetOf()
            viewModel.websiteExceptions = linkedSetOf()
            viewModel.selectedKeywords = linkedSetOf()
            viewModel.websiteLists = mutableListOf()
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentCreateAppGroupBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        var isEditing = false
        val groupId = requireActivity().intent.getStringExtra("group_id") ?: arguments?.getString("group_id")
        val prefillPackage = requireActivity().intent.getStringExtra("prefill_package")
        binding.btnDeleteGroup.visibility = View.GONE

        if (groupId == null && !isPrefilled && prefillPackage != null) {
            isPrefilled = true
            selectedApps = arrayListOf(prefillPackage)
            updateSelectAppsButton()
        }

        if (groupId != null) {
            viewLifecycleOwner.lifecycleScope.launch {
                viewModel.groups.collectLatest { groups ->
                    val group = groups.find { it.id == groupId }
                    if (group != null && !isEditing) {
                        isEditing = true
                        binding.textView2.text = getString(R.string.app_group_edit_title)
                        binding.etGroupName.setText(group.name)
                        selectedApps = ArrayList(group.selectedPackages)
                        autoAddNewApps = group.autoAddNewApps
                        updateSelectAppsButton()
                        viewModel.selectedKeywords = group.selectedKeywords.toCollection(LinkedHashSet())
                        viewModel.websiteLists = group.websiteLists.toMutableList()
                        viewModel.allowsOnlyWebsites = group.allowsOnlyWebsites
                        viewModel.groupIcon = group.icon
                        showGroupIcon()
                        viewModel.blockedContent = group.blockedContent
                        viewModel.websiteCategories = LinkedHashSet(group.websiteCategories)
                        viewModel.websiteExceptions = LinkedHashSet(group.websiteExceptions)
                        updateWebsitesButton()

                        binding.btnDeleteGroup.visibility = View.VISIBLE
                        binding.btnDeleteGroup.setOnClickListener {
                            val stored = viewModel.groups.value.find { it.id == group.id }
                            if (stored?.isActive == true) {
                                disableWarningGate.launch(
                                    Constants.WARNING_SCREEN_MODE_APP_BLOCKER,
                                    stored.id,
                                    stored.warningScreenConfig
                                ) {
                                    deleteGroup(group.id)
                                }
                            } else {
                                deleteGroup(group.id)
                            }
                        }

                        group.config?.let { config ->
                            viewModel.currentTimeConfig = config.schedule
                            viewModel.currentUsageConfig = config.usage
                        }
                        viewModel.warningScrnConfig = group.warningScreenConfig
                        viewModel.unlockOptions = GroupUnlockOptions(
                            group.hasCustomDelay, group.delayMinutes, group.isPriority, group.showInUnlock,
                            group.showsBlockScreen, group.isSoftBlock
                        )
                    }
                }
            }
        }

        binding.btnGroupIcon.setOnClickListener { chooseIcon() }
        showGroupIcon()
        binding.btnSelectApps.setOnClickListener { openAppSelector() }
        binding.btnSelectWebsites.setOnClickListener { openWebsitesEditor() }
        updateWebsitesButton()

        binding.btnConfigureSchedule.setOnClickListener { openScheduleEditor() }
        binding.btnConfigureUsage.setOnClickListener { openUsageEditor() }
        binding.configureWarningScreen.setOnClickListener {
            val configFragment = neth.iecal.curbox.ui.fragments.main.reducers.blockertools.shared.WarningConfigFragment.newInstance(
                viewModel.warningScrnConfig, 
                "result_warning_config",
                isNew = groupId == null,
                supportsOnEachOpen = !hasWebsites,
                groupOptions = viewModel.unlockOptions
            )
            parentFragmentManager.openScreenOver(this, configFragment)
        }

        parentFragmentManager.setFragmentResultListener("result_warning_config", viewLifecycleOwner) { _, bundle ->
            val configStr = bundle.getString("result_config")
            if (configStr != null) {
                viewModel.warningScrnConfig =
                    Gson().fromJson(configStr, AppBlockerWarningScreenConfig::class.java)
                bundle.getString(WarningConfigFragment.RESULT_GROUP_OPTIONS)?.let {
                    viewModel.unlockOptions = Gson().fromJson(it, GroupUnlockOptions::class.java)
                }
            }
        }
        binding.fabSaveGroup.setOnClickListener {
            saveGroup()
        }
    }

    private fun saveGroup(skipConflictCheck: Boolean = false) {
        if (_binding == null || isDeleting) return
        val name = binding.etGroupName.text.toString().trim()
        if (name.isEmpty()) {
            binding.etGroupName.error = getString(R.string.group_name_required)
            return
        }

        val isEmpty = selectedApps.isEmpty() && !autoAddNewApps && !hasWebsites
        if (isEmpty) {
            Toast.makeText(requireContext(), getString(R.string.please_select_at_least_one_app_or_website), Toast.LENGTH_SHORT).show()
            return
        }

        val savedGroupId =
            requireActivity().intent.getStringExtra("group_id") ?: arguments?.getString("group_id")
        val isEditingRecord = savedGroupId != null
        val targetExistingGroup = viewModel.groups.value.find { it.id == savedGroupId }

        val newGroupId = if (isEditingRecord && targetExistingGroup != null) {
            targetExistingGroup.id
        } else {
            UUID.randomUUID().toString()
        }

        val newGroup = AppGroup(
            id = newGroupId,
            name = name,
            selectedPackages = selectedApps.toList(),
            selectedKeywords = viewModel.selectedKeywords.toList(),
            websiteLists = viewModel.websiteLists.toList(),
            blockedContent = viewModel.blockedContent,
            websiteCategories = viewModel.websiteCategories.toList(),
            websiteExceptions = viewModel.websiteExceptions.toList(),
            config = AppGroupConfig(
                schedule = viewModel.currentTimeConfig,
                usage = if (hasWebsites) AppUsageConfig(uniformLimit = 0) else viewModel.currentUsageConfig
            ),
            isActive =
                if (isEditingRecord && targetExistingGroup != null) targetExistingGroup.isActive
                else true,
            temporarilyDisabledUntilMs = targetExistingGroup?.temporarilyDisabledUntilMs ?: 0L,
            warningScreenConfig =
                if (hasWebsites) viewModel.warningScrnConfig.copy(isOnOpenConfig = false)
                else viewModel.warningScrnConfig,
            autoAddNewApps = autoAddNewApps,
            hasCustomDelay = viewModel.unlockOptions.hasCustomDelay,
            delayMinutes = viewModel.unlockOptions.delayMinutes,
            isPriority = viewModel.unlockOptions.isPriority,
            showInUnlock = viewModel.unlockOptions.showInUnlock,
            showsBlockScreen = viewModel.unlockOptions.showsBlockScreen,
            isSoftBlock = viewModel.unlockOptions.isSoftBlock,
            allowsOnlyWebsites = viewModel.allowsOnlyWebsites,
            icon = viewModel.groupIcon,
            autoAddCheckedUntilMs =
                if (autoAddNewApps && targetExistingGroup?.autoAddNewApps == true) targetExistingGroup.autoAddCheckedUntilMs
                else System.currentTimeMillis()
        )

        val conflicts = newGroup.scheduleConflictsWith(viewModel.groups.value)
        if (!skipConflictCheck && conflicts.isNotEmpty()) {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.schedule_conflict_title)
                .setMessage(requireContext().appGroupConflictMessage(conflicts))
                .setNegativeButton(R.string.schedule_conflict_edit_apps) { _, _ ->
                    openAppSelector()
                }
                .setNeutralButton(R.string.schedule_conflict_edit_schedule) { _, _ ->
                    openScheduleEditor()
                }
                .setPositiveButton(R.string.schedule_conflict_keep_both) { _, _ ->
                    saveGroup(skipConflictCheck = true)
                }
                .show()
            return
        }

        val removed = targetExistingGroup
            ?.takeIf { isEditingRecord && it.isActive }
            ?.selectedPackages.orEmpty() - newGroup.selectedPackages.toSet()
        if (removed.isEmpty()) {
            persistGroup(newGroup, targetExistingGroup.takeIf { isEditingRecord }, emptyList(), 0)
            return
        }
        TemporaryDisableDialog.show(this, getString(R.string.break_remove_title)) { minutes ->
            if (_binding == null) return@show
            if (minutes == TemporaryDisableDialog.UNTIL_MANUALLY_ENABLED) {
                persistGroup(newGroup, targetExistingGroup, emptyList(), 0)
            } else {
                // The apps stay in the group, which is only paused for them for a while.
                val kept = newGroup.copy(selectedPackages = newGroup.selectedPackages + removed)
                persistGroup(kept, targetExistingGroup, removed, minutes.toInt())
            }
        }
    }

    private fun persistGroup(
        newGroup: AppGroup,
        targetExistingGroup: AppGroup?,
        breakPackages: List<String>,
        breakMinutes: Int
    ) {
        binding.fabSaveGroup.isEnabled = false
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                if (targetExistingGroup != null) {
                    viewModel.updateGroupById(newGroup)
                } else {
                    viewModel.addGroupAndWait(newGroup)
                    if (arguments == null) {
                        arguments = Bundle()
                    }
                    arguments?.putString("group_id", newGroup.id)
                }

                // A change that has to wait is announced by the settings change delay.
                if (breakPackages.isNotEmpty() &&
                    !viewModel.requestBreak(newGroup.id, breakPackages, breakMinutes)
                ) {
                    Toast.makeText(requireContext(), R.string.break_already, Toast.LENGTH_LONG).show()
                    return@launch
                }
                if (!viewModel.hasWaitingChange(newGroup.id)) {
                    Toast.makeText(requireContext(), getString(R.string.group_saved_successfully), Toast.LENGTH_SHORT).show()
                }
                requireActivity().finish()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                CrashLogger(requireContext().applicationContext).logNonFatalError(e)
                Toast.makeText(requireContext(), R.string.settings_save_failed, Toast.LENGTH_SHORT).show()
            } finally {
                _binding?.fabSaveGroup?.isEnabled = true
            }
        }
    }

    private fun openAppSelector() {
        val intent = Intent(requireContext(), SelectAppsActivity::class.java).apply {
            putStringArrayListExtra("PRE_SELECTED_APPS", selectedApps)
            putExtra(SelectAppsActivity.EXTRA_AUTO_ADD_NEW_APPS, autoAddNewApps)
        }
        selectAppsLauncher.launch(intent)
    }

    private fun updateSelectAppsButton() {
        showGroupIcon()
        binding.btnSelectApps.text = getString(
            if (autoAddNewApps) R.string.select_apps_count_plus_new else R.string.select_apps_count,
            selectedApps.size
        )
    }

    private fun openWebsitesEditor() {
        parentFragmentManager.openScreenOver(this, GroupWebsitesFragment())
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden && _binding != null) updateWebsitesButton()
    }

    private fun updateWebsitesButton() {
        showGroupIcon()
        showUsageLimitChoice()
        val count = viewModel.selectedKeywords.size + viewModel.websiteLists.sumOf { it.count } +
            viewModel.websiteCategories.size
        binding.btnSelectWebsites.text = if (count == 0) {
            getString(R.string.add_websites_and_keywords)
        } else {
            getString(R.string.websites_and_keywords_count, count)
        }
    }

    private fun openScheduleEditor() {
        TimeBasedSettingsFragment().show(
            parentFragmentManager,
            TimeBasedSettingsFragment.FRAGMENT_ID
        )
    }

    private fun openUsageEditor() {
        UsageBasedSettingsFragment().show(
            parentFragmentManager,
            UsageBasedSettingsFragment.FRAGMENT_ID
        )
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private fun deleteGroup(groupId: String) {
        isDeleting = true
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.deleteGroup(groupId)
            if (!viewModel.hasWaitingChange(groupId)) {
                Toast.makeText(requireContext(), getString(R.string.group_deleted), Toast.LENGTH_SHORT).show()
            }
            requireActivity().finish()
        }
    }
}

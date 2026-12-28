package neth.iecal.curbox.ui.fragments.main.reducers.blockertools.appBlocker

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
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
import neth.iecal.curbox.data.models.isWebsiteGroup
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
        /** Set on a new group that blocks websites rather than apps. */
        const val EXTRA_WEBSITES = "group_websites"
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
    private var isWebsiteKind = false

    /** Apps and websites are blocked by separate groups. */
    private fun showKind() {
        binding.tvBlockedSection.setText(if (isWebsiteKind) R.string.websites_to_block else R.string.apps_to_block)
        binding.btnSelectApps.isVisible = !isWebsiteKind
        binding.btnSelectWebsites.isVisible = isWebsiteKind
        // Time spent on a website can't be limited, since the browser blocks them by itself.
        binding.btnConfigureUsage.isVisible = !isWebsiteKind
        if (!isEditingGroup) {
            binding.textView2.setText(
                if (isWebsiteKind) R.string.website_group_create_title else R.string.create_app_group_title
            )
        }
    }

    private var isEditingGroup = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val groupId = requireActivity().intent.getStringExtra("group_id") ?: arguments?.getString("group_id")
        // A new group must not take over the choices of the group edited before it.
        if (groupId == null && savedInstanceState == null) {
            viewModel.unlockOptions = GroupUnlockOptions()
            viewModel.allowsOnlyWebsites = false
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
        isWebsiteKind = requireActivity().intent.getBooleanExtra(EXTRA_WEBSITES, false)
        isEditingGroup = groupId != null
        showKind()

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
                        viewModel.blockedContent = group.blockedContent
                        viewModel.websiteCategories = LinkedHashSet(group.websiteCategories)
                        viewModel.websiteExceptions = LinkedHashSet(group.websiteExceptions)
                        isWebsiteKind = group.isWebsiteGroup
                        showKind()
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
                            group.showsBlockScreen
                        )
                    }
                }
            }
        }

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
                supportsOnEachOpen = !isWebsiteKind,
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

        val isEmpty = if (isWebsiteKind) {
            viewModel.selectedKeywords.isEmpty() && viewModel.websiteLists.isEmpty() &&
                !viewModel.allowsOnlyWebsites && viewModel.websiteCategories.isEmpty()
        } else {
            selectedApps.isEmpty() && !autoAddNewApps
        }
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
            selectedPackages = if (isWebsiteKind) emptyList() else selectedApps.toList(),
            selectedKeywords = if (isWebsiteKind) viewModel.selectedKeywords.toList() else emptyList(),
            websiteLists = if (isWebsiteKind) viewModel.websiteLists.toList() else emptyList(),
            blockedContent = viewModel.blockedContent,
            websiteCategories = if (isWebsiteKind) viewModel.websiteCategories.toList() else emptyList(),
            websiteExceptions = if (isWebsiteKind) viewModel.websiteExceptions.toList() else emptyList(),
            config = AppGroupConfig(
                schedule = viewModel.currentTimeConfig,
                usage = if (isWebsiteKind) AppUsageConfig(uniformLimit = 0) else viewModel.currentUsageConfig
            ),
            isActive =
                if (isEditingRecord && targetExistingGroup != null) targetExistingGroup.isActive
                else true,
            temporarilyDisabledUntilMs = targetExistingGroup?.temporarilyDisabledUntilMs ?: 0L,
            warningScreenConfig =
                if (isWebsiteKind) viewModel.warningScrnConfig.copy(isOnOpenConfig = false)
                else viewModel.warningScrnConfig,
            autoAddNewApps = autoAddNewApps && !isWebsiteKind,
            hasCustomDelay = viewModel.unlockOptions.hasCustomDelay,
            delayMinutes = viewModel.unlockOptions.delayMinutes,
            isPriority = viewModel.unlockOptions.isPriority,
            showInUnlock = viewModel.unlockOptions.showInUnlock,
            showsBlockScreen = viewModel.unlockOptions.showsBlockScreen,
            allowsOnlyWebsites = isWebsiteKind && viewModel.allowsOnlyWebsites,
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

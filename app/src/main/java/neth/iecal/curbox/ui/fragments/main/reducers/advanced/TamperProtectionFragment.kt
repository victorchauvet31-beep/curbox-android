package neth.iecal.curbox.ui.fragments.main.reducers.advanced

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.transition.AutoTransition
import android.transition.TransitionManager
import android.text.SpannableStringBuilder
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.core.view.children
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import neth.iecal.curbox.BuildConfig
import neth.iecal.curbox.R
import neth.iecal.curbox.data.models.GatedSettingsField
import neth.iecal.curbox.data.models.LOCK_RULE_PREFIX
import neth.iecal.curbox.data.models.LockMethod
import neth.iecal.curbox.data.models.LockPassword
import neth.iecal.curbox.data.models.LockRule
import neth.iecal.curbox.data.models.PendingSettingsChange
import neth.iecal.curbox.data.models.Settings
import neth.iecal.curbox.data.models.applyLockChange
import neth.iecal.curbox.data.models.passwordOpensAtMs
import neth.iecal.curbox.data.models.SettingsChangeDelayConfig
import neth.iecal.curbox.data.models.WaitClock
import neth.iecal.curbox.databinding.DialogLockPasswordBinding
import neth.iecal.curbox.databinding.DialogLockRuleBinding
import neth.iecal.curbox.databinding.FragmentTamperProtectionBinding
import neth.iecal.curbox.databinding.ItemLockRuleBinding
import neth.iecal.curbox.databinding.ItemPendingSettingsChangeBinding
import neth.iecal.curbox.ui.views.WaitingChangeText
import neth.iecal.curbox.utils.AntiUninstallBridge
import neth.iecal.curbox.utils.DataStoreManager
import neth.iecal.curbox.utils.SettingsChangeDelayUtils
import neth.iecal.curbox.utils.ViewUtils

/**
 * Everything that makes Curbox harder to undo: the Commitment Lock app that keeps it
 * installed, when a weaker settings change starts, and the changes waiting right now. A weaker
 * change can wait out a delay or that app's lock, which the user sees as one choice. That choice
 * goes through the same gate, so weakening it has to wait too. Since a stray tap could hold changes
 * back for days, a tapped choice is only a preview until it is saved.
 */
class TamperProtectionFragment : Fragment() {

    companion object {
        const val FRAGMENT_ID = "tamper_protection"
    }

    private var _binding: FragmentTamperProtectionBinding? = null
    private val binding get() = _binding!!
    private lateinit var dataStore: DataStoreManager

    private var waitClock = WaitClock()
    /** The delay that is enforced right now. */
    private var liveDelay = SettingsChangeDelayConfig()
    /** Whether the Commitment Lock app is locked. It can only change in that app, so it is read on resume. */
    private var isLocked = false
    /** The delay as the user last asked for it, including changes that are still waiting. */
    private var requestedDelay: SettingsChangeDelayConfig? = null
    private var pendingChanges: List<PendingSettingsChange> = emptyList()
    /** What each waiting change will do, by the name of its field. */
    private var pendingDetails: Map<String, CharSequence> = emptyMap()
    /** The choice the user tapped but has not saved, or [View.NO_ID]. */
    private var unsavedChip = View.NO_ID

    private var renderedPendingKey = ""
    private var renderedSections: List<Boolean>? = null
    private val countdownViews = mutableMapOf<String, TextView>()
    private val passwordButtons = mutableMapOf<String, View>()
    /** The rules on screen, so the rows are only rebuilt when one changes. */
    private var renderedRules: List<Any>? = null

    private val delayChips = mapOf(
        R.id.rule_none to 0,
        R.id.rule_10m to 10,
        R.id.rule_1h to 60,
        R.id.rule_4h to 240,
        R.id.rule_12h to 720,
        R.id.rule_1d to 1440,
        R.id.rule_2d to 2880,
        R.id.rule_7d to 10080
    )

    private val methodChips = mapOf(
        R.id.method_delay to LockMethod.DELAY,
        R.id.method_password to LockMethod.PASSWORD,
        R.id.method_either to LockMethod.EITHER,
        R.id.method_both to LockMethod.BOTH
    )

    private val chipMinutes = mapOf(
        R.id.chip_10m to 10,
        R.id.chip_1h to 60,
        R.id.chip_4h to 240,
        R.id.chip_12h to 720,
        R.id.chip_1d to 1440,
        R.id.chip_2d to 2880
    )

    private val leaveCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = askToSave()
    }

    private val ticker = Handler(Looper.getMainLooper())
    private val tickRunnable = object : Runnable {
        override fun run() {
            render()
            applyDueChanges()
            ticker.postDelayed(this, 1000)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        _binding = FragmentTamperProtectionBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        dataStore = DataStoreManager(requireContext())
        isLocked = AntiUninstallBridge.isLocked(requireContext())

        binding.btnBack.setOnClickListener {
            requireActivity().onBackPressedDispatcher.onBackPressed()
        }
        binding.btnHelp.setOnClickListener { showHelp(it) }
        binding.switchAntiUninstall.setOnClickListener { onAntiUninstallClicked() }
        binding.chipsLoosen.children.forEach { chip -> chip.setOnClickListener { preview(chip.id) } }
        binding.btnCancelChoice.setOnClickListener { preview(View.NO_ID) }
        binding.btnSaveChoice.setOnClickListener { saveChoice() }
        binding.btnEscapeKey.setOnClickListener {
            EscapeKeyDialog.show(this) {
                isLocked = AntiUninstallBridge.isLocked(requireContext())
                renderAntiUninstall()
            }
        }

        binding.btnLockPassword.setOnClickListener { showPasswordDialog() }

        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, leaveCallback)

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    dataStore.settings.collect { settings ->
                        waitClock = settings.waitClock
                        liveDelay = settings.settingsChangeDelayConfig2
                        renderRules()
                        render()
                    }
                }
                val text = WaitingChangeText(requireContext())
                dataStore.liveAndRequested.map { settings ->
                    settings.requested.settingsChangeDelayConfig2 to GatedSettingsField.values().associate {
                        it.name to text.summary(it, settings).joinTo(SpannableStringBuilder(), "\n")
                    }
                }.flowOn(Dispatchers.Default).collect { (delay, details) ->
                    requestedDelay = delay
                    pendingDetails = details
                    pendingChanges = delay.pendingChanges.sortedBy { it.appliesAtMs }
                    render()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // The user may be back from the Commitment Lock app, so check it again.
        isLocked = AntiUninstallBridge.isLocked(requireContext())
        renderAntiUninstall()
        ticker.post(tickRunnable)
    }

    override fun onPause() {
        super.onPause()
        ticker.removeCallbacks(tickRunnable)
    }

    override fun onDestroyView() {
        renderedPendingKey = ""
        renderedSections = null
        countdownViews.clear()
        passwordButtons.clear()
        renderedRules = null
        super.onDestroyView()
        _binding = null
    }

    private fun waitNowMs() = waitClock.now().timeMs

    private fun render() {
        val delay = requestedDelay ?: return
        val savedChip = savedChip(delay)
        if (unsavedChip == savedChip) unsavedChip = View.NO_ID
        val hasUnsaved = unsavedChip != View.NO_ID
        val shownChip = if (hasUnsaved) unsavedChip else savedChip
        leaveCallback.isEnabled = hasUnsaved

        showSections(
            loosenResult = shownChip != R.id.chip_now,
            unsaved = hasUnsaved,
            pending = pendingChanges.isNotEmpty()
        )

        if (shownChip != View.NO_ID) binding.chipsLoosen.check(shownChip) else binding.chipsLoosen.clearCheck()
        binding.textLoosenResult.text = if (shownChip == R.id.chip_unlock) {
            getString(R.string.tamper_loosen_result_unlock)
        } else {
            val wait = chipText(shownChip)
                ?: SettingsChangeDelayUtils.formatRemaining(requireContext(), delay.delayMinutes * 60_000L)
            getString(R.string.tamper_loosen_result_wait, wait)
        }
        renderPending()
    }

    /**
     * Shows whether Commitment Lock is guarding Curbox right now. The switch only shows it,
     * since that app is where it is turned on and off.
     */
    private fun renderAntiUninstall() {
        binding.switchAntiUninstall.isChecked = isLocked
        binding.textAntiUninstallStatus.setText(
            if (isLocked) R.string.tamper_anti_uninstall_on else R.string.tamper_anti_uninstall_off
        )
    }

    /**
     * The chip that matches the saved settings, or [View.NO_ID] for a wait that has no chip. While
     * unlocked, "After I unlock" holds nothing, so the delay underneath it shows instead.
     */
    private fun savedChip(delay: SettingsChangeDelayConfig): Int = when {
        delay.isHeldByLock(isLocked) -> R.id.chip_unlock
        delay.isEnabled && delay.delayMinutes > 0 ->
            chipMinutes.entries.find { it.value == delay.delayMinutes }?.key ?: View.NO_ID
        else -> R.id.chip_now
    }

    private fun chipText(chipId: Int): CharSequence? = binding.chipsLoosen.findViewById<Chip>(chipId)?.text

    /** Opens and closes parts of the screen, with a transition only when something really moves. */
    private fun showSections(loosenResult: Boolean, unsaved: Boolean, pending: Boolean) {
        val sections = listOf(loosenResult, unsaved, pending)
        if (sections == renderedSections) return
        if (renderedSections != null) {
            TransitionManager.beginDelayedTransition(binding.content, AutoTransition().setDuration(200))
        }
        renderedSections = sections
        binding.textLoosenResult.isVisible = loosenResult
        binding.groupUnsaved.isVisible = unsaved
        binding.groupPending.isVisible = pending
    }

    private fun renderPending() {
        // Rows are only rebuilt when the set of waiting changes moves; other renders
        // just refresh the countdown text in place
        val key = pendingChanges.joinToString { "${it.field}@${it.appliesAtMs}:${pendingDetails[it.field]}" }
        if (key != renderedPendingKey) {
            renderedPendingKey = key
            binding.containerPending.removeAllViews()
            countdownViews.clear()
            passwordButtons.clear()
            pendingChanges.forEach { change ->
                val row = ItemPendingSettingsChangeBinding.inflate(layoutInflater, binding.containerPending, true)
                row.textPendingName.text = SettingsChangeDelayUtils.fieldLabel(requireContext(), change.field)
                row.textPendingDetails.text = pendingDetails[change.field]
                row.textPendingDetails.isVisible = !pendingDetails[change.field].isNullOrEmpty()
                row.btnCancelPending.setOnClickListener { cancelPending(change) }
                row.btnPendingPassword.setOnClickListener { askPassword(change) }
                ruleChangeText(change)?.let {
                    row.textPendingDetails.text = it
                    row.textPendingDetails.isVisible = true
                }
                passwordButtons[change.field] = row.btnPendingPassword
                countdownViews[change.field] = row.textPendingCountdown
            }
        }

        val now = waitNowMs()
        val heldByLock = liveDelay.isHeldByLock(isLocked)
        pendingChanges.forEach { change ->
            val opensAt = liveDelay.passwordOpensAtMs(change)
            passwordButtons[change.field]?.isVisible = !heldByLock && opensAt != null && now >= opensAt
            countdownViews[change.field]?.text = if (heldByLock) {
                getString(R.string.change_delay_held_by_lock)
            } else {
                getString(
                    R.string.change_delay_applies_in,
                    SettingsChangeDelayUtils.formatRemaining(requireContext(), change.appliesAtMs - now)
                )
            }
        }
    }

    private fun applyDueChanges() {
        val now = waitNowMs()
        if (liveDelay.isHeldByLock(isLocked) || pendingChanges.none { it.appliesAtMs <= now }) return
        viewLifecycleOwner.lifecycleScope.launch { dataStore.applyDuePendingChanges() }
    }

    private fun cancelPending(change: PendingSettingsChange) {
        viewLifecycleOwner.lifecycleScope.launch {
            dataStore.cancelPendingSettingsChange(change.field, change.appliesAtMs)
            Toast.makeText(requireContext(), R.string.change_delay_cancelled_toast, Toast.LENGTH_SHORT).show()
        }
    }

    private fun preview(chipId: Int) {
        unsavedChip = chipId
        render()
    }

    /**
     * Asks the gate to change when weaker changes start. Stricter values apply right away; anything
     * weaker is shown as requested while the current live value stays enforced until its deadline.
     * The preview ends by itself once the saved settings match it.
     */
    private fun saveChoice(onSaved: () -> Unit = {}) {
        val requested = requestedDelay ?: return
        // "After I unlock" means nothing until there is a lock, so the user locks first.
        if (unsavedChip == R.id.chip_unlock && !isLocked) {
            showAntiUninstallDialog(introRes = R.string.tamper_unlock_needs_lock)
            return
        }
        val delay = when (unsavedChip) {
            View.NO_ID -> return
            R.id.chip_now -> requested.copy(isEnabled = false, requireTamperProtectionOff = false)
            // The live delay is kept, so this is only ever stricter and applies right away. It also
            // means the delay takes over again once the user unlocks.
            R.id.chip_unlock -> liveDelay.copy(requireTamperProtectionOff = true)
            else -> requested.copy(
                isEnabled = true,
                delayMinutes = chipMinutes.getValue(unsavedChip),
                requireTamperProtectionOff = false
            )
        }
        viewLifecycleOwner.lifecycleScope.launch {
            dataStore.updateSettingsChangeDelay(delay.isEnabled, delay.delayMinutes, delay.requireTamperProtectionOff)
            onSaved()
        }
    }

    private fun askToSave() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.tamper_unsaved_title)
            .setMessage(getString(R.string.tamper_unsaved_message, chipText(unsavedChip)))
            .setNegativeButton(R.string.tamper_unsaved_leave) { _, _ -> leave() }
            .setPositiveButton(R.string.save) { _, _ ->
                saveChoice(onSaved = ::leave)
            }
            .show()
    }

    private fun leave() {
        leaveCallback.isEnabled = false
        requireActivity().onBackPressedDispatcher.onBackPressed()
    }

    private fun ruleFields() = GatedSettingsField.values().filter {
        when (it) {
            GatedSettingsField.UI_HIDER -> BuildConfig.SUPPORTS_UI_HIDER
            GatedSettingsField.LAUNCHER_SUSPENSION -> BuildConfig.SUPPORTS_SHIZUKU_SUSPENSION
            else -> true
        }
    }

    private fun ruleText(rule: LockRule): String {
        val wait = if (rule.delayMinutes > 0) {
            SettingsChangeDelayUtils.formatWait(rule.delayMinutes * 60_000L)
        } else {
            null
        }
        return when (rule.method) {
            LockMethod.PASSWORD -> getString(R.string.lock_rule_summary_password)
            LockMethod.DELAY ->
                if (wait == null) getString(R.string.lock_rule_no_wait)
                else getString(R.string.lock_rule_summary_wait, wait)
            LockMethod.EITHER ->
                if (wait == null) getString(R.string.lock_rule_no_wait)
                else getString(R.string.lock_rule_summary_either, wait)
            LockMethod.BOTH ->
                if (wait == null) getString(R.string.lock_rule_summary_password)
                else getString(R.string.lock_rule_summary_both, wait)
        }
    }

    /** What a waiting change to a setting's own lock will set, or null for any other change. */
    private fun ruleChangeText(change: PendingSettingsChange): String? {
        if (!change.field.startsWith(LOCK_RULE_PREFIX)) return null
        val next = Settings(settingsChangeDelayConfig2 = liveDelay).applyLockChange(change) ?: return null
        val rule = next.settingsChangeDelayConfig2.fieldRules[change.field.removePrefix(LOCK_RULE_PREFIX)]
        return rule?.let { ruleText(it) } ?: getString(R.string.lock_rule_general)
    }

    private fun renderRules() {
        binding.btnLockPassword.setText(
            if (liveDelay.passwordHash.isEmpty()) R.string.lock_password_set else R.string.lock_password_change
        )
        val shown = ruleFields().map { it to liveDelay.fieldRules[it.name] }
        if (shown == renderedRules) return
        renderedRules = shown
        binding.containerRules.removeAllViews()
        shown.forEach { (field, rule) ->
            val row = ItemLockRuleBinding.inflate(layoutInflater, binding.containerRules, true)
            row.textRuleName.text = SettingsChangeDelayUtils.fieldLabel(requireContext(), field.name)
            row.textRuleSummary.text = rule?.let { ruleText(it) } ?: getString(R.string.lock_rule_general)
            row.root.setOnClickListener { showRuleDialog(field) }
        }
    }

    private fun showRuleDialog(field: GatedSettingsField) {
        val dialog = DialogLockRuleBinding.inflate(layoutInflater)
        val rule = liveDelay.fieldRules[field.name]
        val hasPassword = liveDelay.passwordHash.isNotEmpty()
        dialog.chipsDelay.check(
            if (rule == null) R.id.rule_general
            else delayChips.entries.find { it.value == rule.delayMinutes }?.key ?: R.id.rule_none
        )
        dialog.chipsMethod.check(
            methodChips.entries.first { it.value == (rule?.method ?: LockMethod.DELAY) }.key
        )
        dialog.methodPassword.isEnabled = hasPassword
        dialog.methodEither.isEnabled = hasPassword
        dialog.methodBoth.isEnabled = hasPassword
        dialog.textNeedsPassword.isVisible = !hasPassword
        fun showMethod() {
            dialog.groupMethod.isVisible = dialog.chipsDelay.checkedChipId != R.id.rule_general
        }
        dialog.chipsDelay.children.forEach { chip ->
            chip.setOnClickListener { showMethod() }
        }
        showMethod()

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(SettingsChangeDelayUtils.fieldLabel(requireContext(), field.name))
            .setView(dialog.root)
            .setNegativeButton(R.string.anti_uninstall_cancel, null)
            .setPositiveButton(R.string.save) { _, _ ->
                val minutes = delayChips[dialog.chipsDelay.checkedChipId]
                val method = methodChips[dialog.chipsMethod.checkedChipId] ?: LockMethod.DELAY
                saveRule(field, minutes?.let { LockRule(it, method) })
            }
            .show()
    }

    private fun saveRule(field: GatedSettingsField, rule: LockRule?) {
        viewLifecycleOwner.lifecycleScope.launch {
            dataStore.updateLockRule(field, rule)
            val config = dataStore.settings.first().settingsChangeDelayConfig2
            val waiting = config.pendingChanges.find { it.field == LOCK_RULE_PREFIX + field.name }
            if (waiting != null) {
                val wait = SettingsChangeDelayUtils.formatWait(waiting.appliesAtMs - waitNowMs())
                Toast.makeText(
                    requireContext(),
                    getString(R.string.change_delay_deferred_toast, wait),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun showPasswordDialog() {
        val input = DialogLockPasswordBinding.inflate(layoutInflater)
        val hasPassword = liveDelay.passwordHash.isNotEmpty()
        input.layoutCurrent.isVisible = hasPassword
        val builder = MaterialAlertDialogBuilder(requireContext())
            .setTitle(if (hasPassword) R.string.lock_password_change else R.string.lock_password_set)
            .setView(input.root)
            .setNegativeButton(R.string.anti_uninstall_cancel, null)
            .setPositiveButton(R.string.save, null)
        if (hasPassword) builder.setNeutralButton(R.string.lock_password_forgot) { _, _ -> confirmPasswordReset() }
        val dialog = builder.show()
        // Set after show so a mistake keeps the dialog open.
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val new = input.inputNew.text?.toString().orEmpty()
            input.layoutCurrent.error = null
            input.layoutNew.error = null
            input.layoutConfirm.error = null
            when {
                new.length < LockPassword.MIN_LENGTH ->
                    input.layoutNew.error = getString(R.string.lock_password_short)
                new != input.inputConfirm.text?.toString().orEmpty() ->
                    input.layoutConfirm.error = getString(R.string.lock_password_mismatch)
                else -> viewLifecycleOwner.lifecycleScope.launch {
                    if (dataStore.setLockPassword(input.inputCurrent.text?.toString().orEmpty(), new)) {
                        dialog.dismiss()
                        Toast.makeText(requireContext(), R.string.lock_password_saved, Toast.LENGTH_SHORT).show()
                    } else {
                        input.layoutCurrent.error = getString(R.string.lock_password_wrong)
                    }
                }
            }
        }
    }

    private fun confirmPasswordReset() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.lock_password_forgot)
            .setMessage(R.string.lock_password_forgot_message)
            .setNegativeButton(R.string.anti_uninstall_cancel, null)
            .setPositiveButton(R.string.lock_password_reset_start) { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch { dataStore.requestLockPasswordReset() }
            }
            .show()
    }

    private fun askPassword(change: PendingSettingsChange) {
        val input = DialogLockPasswordBinding.inflate(layoutInflater)
        input.layoutNew.isVisible = false
        input.layoutConfirm.isVisible = false
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(SettingsChangeDelayUtils.fieldLabel(requireContext(), change.field))
            .setView(input.root)
            .setNegativeButton(R.string.anti_uninstall_cancel, null)
            .setPositiveButton(R.string.lock_password_use, null)
            .show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            viewLifecycleOwner.lifecycleScope.launch {
                val password = input.inputCurrent.text?.toString().orEmpty()
                if (dataStore.openPendingChangeWithPassword(change.field, password)) {
                    dialog.dismiss()
                } else {
                    input.layoutCurrent.error = getString(R.string.lock_password_wrong)
                }
            }
        }
    }

    /** Points to the Commitment Lock app, since the switch can't change it from here. */
    private fun onAntiUninstallClicked() {
        renderAntiUninstall()
        showAntiUninstallDialog()
    }

    /** Says how to get, lock or unlock the Commitment Lock app, after [introRes] if given. */
    private fun showAntiUninstallDialog(introRes: Int? = null) {
        val context = requireContext()
        val openApp = AntiUninstallBridge.launchIntent(context)
        fun withIntro(message: String) = if (introRes == null) message else getString(introRes) + "\n\n" + message
        // The Play Store build may not link to an app from outside the store, so it only says what to search for.
        if (openApp == null && !BuildConfig.SUPPORTS_ANTI_UNINSTALL) {
            MaterialAlertDialogBuilder(context)
                .setTitle(R.string.tamper_anti_uninstall_title)
                .setMessage(withIntro(
                    getString(R.string.anti_uninstall_search_message, getString(R.string.anti_uninstall_search_query))
                ))
                .setPositiveButton(android.R.string.ok, null)
                .show()
            return
        }
        val message = when {
            openApp == null -> R.string.anti_uninstall_get_message
            isLocked -> R.string.anti_uninstall_unlock_message
            else -> R.string.anti_uninstall_set_up_message
        }
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.anti_uninstall_app_name)
            .setMessage(withIntro(getString(message)))
            .setNegativeButton(R.string.anti_uninstall_cancel, null)
            .setPositiveButton(if (openApp == null) R.string.anti_uninstall_download else R.string.anti_uninstall_open) { _, _ ->
                try {
                    startActivity(openApp ?: Intent(Intent.ACTION_VIEW, Uri.parse(AntiUninstallBridge.DOWNLOAD_URL)))
                } catch (e: ActivityNotFoundException) {
                    Toast.makeText(context, R.string.anti_uninstall_cannot_open, Toast.LENGTH_SHORT).show()
                }
            }
            .show()
    }

    private fun showHelp(anchor: View) {
        // The tamper protection page covers getting Commitment Lock, so Play Store builds keep the delay page.
        ViewUtils.showHelpPopup(
            anchor,
            getString(R.string.tamper_help_popup),
            if (BuildConfig.SUPPORTS_ANTI_UNINSTALL) "https://curbox.app/docs/reducers/tamper-protection/"
            else "https://curbox.app/docs/reducers/settings-change-delay/"
        )
    }
}

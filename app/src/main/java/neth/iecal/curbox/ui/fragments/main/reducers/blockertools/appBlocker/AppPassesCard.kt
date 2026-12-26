package neth.iecal.curbox.ui.fragments.main.reducers.blockertools.appBlocker

import neth.iecal.curbox.utils.DelayPasswordDialog
import android.content.pm.PackageManager
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import neth.iecal.curbox.R
import neth.iecal.curbox.data.models.AppPass
import neth.iecal.curbox.data.models.Settings
import neth.iecal.curbox.utils.AntiUninstallBridge
import neth.iecal.curbox.utils.SettingsChangeDelayUtils

/** The card above the app groups that lists time passes and asks for new ones. */
class AppPassesCard(
    private val fragment: Fragment,
    root: View,
    private val viewModel: AppBlockerSettingViewModel
) {
    private val card: View = root.findViewById(R.id.card_passes)
    private val rows: LinearLayout = root.findViewById(R.id.container_passes)

    init {
        root.findViewById<Button>(R.id.btn_new_pass).setOnClickListener {
            fragment.viewLifecycleOwner.lifecycleScope.launch { askForPass() }
        }
    }

    /** Keeps the countdowns moving for as long as the caller lets it run. */
    suspend fun run() {
        viewModel.liveSettings.collectLatest { settings ->
            while (true) {
                render(settings)
                delay(1000)
            }
        }
    }

    private fun appName(packageName: String): String {
        val packageManager = fragment.requireContext().packageManager
        return try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName, 0)).toString()
        } catch (_: PackageManager.NameNotFoundException) {
            packageName
        }
    }

    private fun blockedPackages(settings: Settings): List<String> = settings.blockedAppGroups
        .filter { it.isActive }
        .flatMap { it.selectedPackages }
        .distinct()

    private fun render(settings: Settings) {
        val context = fragment.context ?: return
        val clockMs = settings.waitClock.now().timeMs
        val wallMs = System.currentTimeMillis()
        val passes = settings.appPasses.filterNot { it.isOver(clockMs, wallMs) }
        card.isVisible = passes.isNotEmpty() || blockedPackages(settings).isNotEmpty()

        // Rows are only rebuilt when the passes change, so a tap is never lost to a refresh.
        val ids = passes.map(AppPass::id)
        if (rows.tag != ids) {
            rows.tag = ids
            rows.removeAllViews()
            passes.forEach { pass ->
                val row = fragment.layoutInflater.inflate(R.layout.item_app_pass, rows, false)
                row.findViewById<TextView>(R.id.text_pass_apps).text =
                    pass.packages.joinToString(transform = ::appName)
                row.findViewById<Button>(R.id.btn_pass_password).setOnClickListener {
                    DelayPasswordDialog.ask(fragment) { viewModel.skipPassWait(pass.id, it) }
                }
                row.findViewById<Button>(R.id.btn_pass_start).setOnClickListener {
                    viewModel.startPass(pass.id)
                }
                row.findViewById<Button>(R.id.btn_pass_cancel).setOnClickListener {
                    viewModel.cancelPass(pass.id)
                }
                rows.addView(row)
            }
        }
        passes.forEachIndexed { index, pass ->
            val row = (rows as ViewGroup).getChildAt(index) ?: return@forEachIndexed
            val waiting = pass.isWaiting(clockMs)
            row.findViewById<TextView>(R.id.text_pass_status).text = when {
                waiting -> context.getString(
                    R.string.pass_ready_in,
                    SettingsChangeDelayUtils.formatRemaining(context, pass.readyAtMs - clockMs)
                )
                pass.isStarted -> context.getString(
                    R.string.pass_open_for,
                    SettingsChangeDelayUtils.formatRemaining(context, pass.remainingMs(clockMs, wallMs))
                )
                else -> context.getString(
                    R.string.pass_ready,
                    SettingsChangeDelayUtils.formatRemaining(context, pass.durationMinutes * 60_000L)
                )
            }
            row.findViewById<Button>(R.id.btn_pass_password).isVisible =
                waiting && settings.settingsChangeDelayConfig2.passwordHash.isNotEmpty()
            row.findViewById<Button>(R.id.btn_pass_start).isVisible = pass.isReady(clockMs)
            row.findViewById<Button>(R.id.btn_pass_cancel).setText(
                when {
                    waiting -> R.string.pass_cancel
                    pass.isStarted -> R.string.pass_end_now
                    else -> R.string.pass_delete
                }
            )
        }
    }

    private suspend fun askForPass() {
        val settings = viewModel.liveSettings.first()
        val context = fragment.context ?: return
        val delayConfig = settings.settingsChangeDelayConfig2
        if (delayConfig.isHeldByLock(AntiUninstallBridge.isLocked(context))) {
            Toast.makeText(context, R.string.pass_locked, Toast.LENGTH_LONG).show()
            return
        }
        val clockMs = settings.waitClock.now().timeMs
        val wallMs = System.currentTimeMillis()
        val taken = settings.appPasses
            .filterNot { it.isOver(clockMs, wallMs) }
            .flatMapTo(HashSet()) { it.packages }
        val choices = blockedPackages(settings).filterNot { it in taken }
            .map { it to appName(it) }
            .sortedBy { it.second.lowercase() }
        if (choices.isEmpty()) {
            Toast.makeText(context, R.string.pass_no_apps, Toast.LENGTH_LONG).show()
            return
        }

        val content = fragment.layoutInflater.inflate(R.layout.dialog_app_pass, null)
        val waitMinutes = if (delayConfig.isEnabled) delayConfig.delayMinutes else 0
        content.findViewById<TextView>(R.id.text_pass_wait).text = if (waitMinutes > 0) {
            context.getString(
                R.string.pass_wait_info,
                SettingsChangeDelayUtils.formatRemaining(context, waitMinutes * 60_000L)
            )
        } else {
            context.getString(R.string.pass_no_wait_info)
        }
        val appList = content.findViewById<LinearLayout>(R.id.container_pass_apps)
        val boxes = choices.map { (packageName, name) ->
            val box = CheckBox(content.context)
            box.text = name
            appList.addView(box)
            packageName to box
        }
        val durations = content.findViewById<RadioGroup>(R.id.pass_duration)
        val customLayout = content.findViewById<TextInputLayout>(R.id.layout_pass_minutes)
        val customInput = content.findViewById<TextInputEditText>(R.id.input_pass_minutes)
        val error = content.findViewById<TextView>(R.id.text_pass_error)
        durations.setOnCheckedChangeListener { _, checkedId ->
            customLayout.isVisible = checkedId == R.id.pass_custom
        }

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.pass_new)
            .setView(content)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.pass_confirm, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val packages = boxes.filter { it.second.isChecked }.map { it.first }
                val minutes = when (durations.checkedRadioButtonId) {
                    R.id.pass_30m -> 30
                    R.id.pass_1h -> 60
                    R.id.pass_2h -> 120
                    else -> customInput.text?.toString()?.toIntOrNull()
                }
                val problem = when {
                    packages.isEmpty() -> R.string.pass_error_no_app
                    minutes == null || minutes !in AppPass.MIN_MINUTES..AppPass.MAX_MINUTES ->
                        R.string.pass_error_duration
                    else -> null
                }
                if (problem != null || minutes == null) {
                    error.setText(problem ?: R.string.pass_error_duration)
                    error.isVisible = true
                    return@setOnClickListener
                }
                dialog.dismiss()
                fragment.viewLifecycleOwner.lifecycleScope.launch {
                    if (!viewModel.requestPass(packages, minutes)) {
                        Toast.makeText(context, R.string.pass_locked, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
        dialog.show()
    }
}

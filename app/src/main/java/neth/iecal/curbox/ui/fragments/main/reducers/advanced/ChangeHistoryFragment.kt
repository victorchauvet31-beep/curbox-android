package neth.iecal.curbox.ui.fragments.main.reducers.advanced

import android.content.res.ColorStateList
import android.os.Bundle
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.color.MaterialColors
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import neth.iecal.curbox.R
import neth.iecal.curbox.data.models.ChangeLogEntry
import neth.iecal.curbox.databinding.FragmentChangeHistoryBinding
import neth.iecal.curbox.databinding.ItemHistoryEntryBinding
import neth.iecal.curbox.utils.DataStoreManager
import neth.iecal.curbox.utils.SettingsChangeDelayUtils

/** The last settings changes that had to wait, newest first, under the day they happened. */
class ChangeHistoryFragment : Fragment() {

    companion object {
        const val FRAGMENT_ID = "change_history"
    }

    private var _binding: FragmentChangeHistoryBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        _binding = FragmentChangeHistoryBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        binding.btnBack.setOnClickListener {
            requireActivity().onBackPressedDispatcher.onBackPressed()
        }
        val dataStore = DataStoreManager(requireContext())
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                dataStore.settings.map { it.changeHistory }.distinctUntilChanged().collect { show(it) }
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private fun show(history: List<ChangeLogEntry>) {
        binding.groupEmpty.isVisible = history.isEmpty()
        binding.containerHistory.removeAllViews()
        var lastDay: String? = null
        history.forEach { entry ->
            val day = dayLabel(entry.atMs)
            if (day != lastDay) {
                lastDay = day
                val header = layoutInflater.inflate(
                    R.layout.item_history_day, binding.containerHistory, false
                ) as TextView
                header.text = day
                binding.containerHistory.addView(header)
            }
            addEntry(entry)
        }
    }

    private fun addEntry(entry: ChangeLogEntry) {
        val context = requireContext()
        val row = ItemHistoryEntryBinding.inflate(layoutInflater, binding.containerHistory, true)
        val (label, icon, color) = when (entry.event) {
            ChangeLogEntry.APPLIED -> Triple(
                R.string.change_history_applied, R.drawable.baseline_done_24,
                com.google.android.material.R.attr.colorPrimary
            )
            ChangeLogEntry.CANCELLED -> Triple(
                R.string.change_history_cancelled, R.drawable.baseline_close_24,
                com.google.android.material.R.attr.colorOutline
            )
            else -> Triple(
                R.string.change_history_requested, R.drawable.ic_timer_aesthetic,
                com.google.android.material.R.attr.colorTertiary
            )
        }
        val tint = MaterialColors.getColor(row.root, color)
        val onTint = MaterialColors.getColor(row.root, com.google.android.material.R.attr.colorSurface)
        row.imageHistoryEvent.setImageResource(icon)
        row.imageHistoryEvent.backgroundTintList = ColorStateList.valueOf(tint)
        row.imageHistoryEvent.imageTintList = ColorStateList.valueOf(onTint)
        row.textHistoryName.text = SettingsChangeDelayUtils.fieldLabel(context, entry.field)
        row.textHistoryTime.text =
            DateUtils.formatDateTime(context, entry.atMs, DateUtils.FORMAT_SHOW_TIME)
        row.textHistoryEvent.setText(label)
        row.textHistoryEvent.setTextColor(tint)
        row.textHistoryDetails.text = entry.details
        row.textHistoryDetails.isVisible = entry.details.isNotEmpty()
    }

    private fun dayLabel(atMs: Long): String = when {
        DateUtils.isToday(atMs) -> getString(R.string.change_history_today)
        DateUtils.isToday(atMs + DateUtils.DAY_IN_MILLIS) -> getString(R.string.change_history_yesterday)
        else -> DateUtils.formatDateTime(
            requireContext(), atMs, DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_SHOW_DATE
        )
    }
}

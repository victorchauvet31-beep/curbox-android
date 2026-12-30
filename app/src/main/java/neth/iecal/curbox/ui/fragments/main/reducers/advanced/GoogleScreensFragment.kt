package neth.iecal.curbox.ui.fragments.main.reducers.advanced

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.fragment.app.Fragment
import neth.iecal.curbox.R
import neth.iecal.curbox.databinding.FragmentGoogleScreensBinding
import neth.iecal.curbox.trackers.GoogleScreenRecorder

/** The Google app screens noted by [GoogleScreenRecorder], ready to copy. */
class GoogleScreensFragment : Fragment() {

    companion object {
        const val FRAGMENT_ID = "google_screens"
    }

    private var _binding: FragmentGoogleScreensBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        _binding = FragmentGoogleScreensBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        binding.btnBack.setOnClickListener {
            requireActivity().onBackPressedDispatcher.onBackPressed()
        }
        binding.btnClear.setOnClickListener {
            GoogleScreenRecorder.clear(requireContext())
            show()
        }
        binding.btnCopy.setOnClickListener {
            val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(
                ClipData.newPlainText(FRAGMENT_ID, GoogleScreenRecorder.read(requireContext()))
            )
            Toast.makeText(requireContext(), R.string.google_screens_copied, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onResume() {
        super.onResume()
        show()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private fun show() {
        binding.textScreens.text = GoogleScreenRecorder.read(requireContext())
            .ifEmpty { getString(R.string.google_screens_empty) }
    }
}

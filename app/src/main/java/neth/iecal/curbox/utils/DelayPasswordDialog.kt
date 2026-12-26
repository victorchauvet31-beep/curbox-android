package neth.iecal.curbox.utils

import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch
import neth.iecal.curbox.R
import neth.iecal.curbox.data.models.DelayPassword
import neth.iecal.curbox.databinding.DialogDelayPasswordBinding

object DelayPasswordDialog {
    /** Asks for a new password, typed twice. */
    fun create(fragment: Fragment, onPassword: suspend (String) -> Unit) =
        show(fragment, R.string.delay_password_set, isNew = true) { password ->
            onPassword(password)
            true
        }

    /** Asks for the password to skip a wait. The dialog stays open while [skip] refuses it. */
    fun ask(fragment: Fragment, skip: suspend (String) -> Boolean) =
        show(fragment, R.string.delay_password_use, isNew = false, skip)

    private fun show(fragment: Fragment, title: Int, isNew: Boolean, onDone: suspend (String) -> Boolean) {
        val binding = DialogDelayPasswordBinding.inflate(fragment.layoutInflater)
        binding.layoutConfirm.isVisible = isNew
        val dialog = MaterialAlertDialogBuilder(fragment.requireContext())
            .setTitle(title)
            .setView(binding.root)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val password = binding.inputPassword.text?.toString().orEmpty()
                binding.layoutPassword.error = null
                binding.layoutConfirm.error = null
                if (isNew && password.length < DelayPassword.MIN_LENGTH) {
                    binding.layoutPassword.error = fragment.getString(R.string.delay_password_short)
                } else if (isNew && password != binding.inputConfirm.text?.toString().orEmpty()) {
                    binding.layoutConfirm.error = fragment.getString(R.string.delay_password_mismatch)
                } else {
                    fragment.viewLifecycleOwner.lifecycleScope.launch {
                        if (onDone(password)) dialog.dismiss()
                        else binding.layoutPassword.error = fragment.getString(R.string.delay_password_wrong)
                    }
                }
            }
        }
        dialog.show()
    }
}

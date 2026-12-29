package neth.iecal.curbox.ui.activity

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import neth.iecal.curbox.Constants
import neth.iecal.curbox.CrashLogger
import neth.iecal.curbox.R
import neth.iecal.curbox.blockers.AppBlocker
import neth.iecal.curbox.data.models.AppGroup
import neth.iecal.curbox.databinding.ActivitySiteBlockedBinding
import neth.iecal.curbox.utils.DataStoreManager
import neth.iecal.curbox.utils.KeywordMatcher
import neth.iecal.curbox.utils.SiteAccess
import neth.iecal.curbox.utils.WebsiteLists

/** Shown over the browser after a website is blocked, with a way to ask for it to be allowed. */
class SiteBlockedActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_URL = "site_url"
        const val EXTRA_GROUP_IDS = "site_group_ids"
        const val EXTRA_ASK_NOW = "site_ask_now"
    }

    private lateinit var binding: ActivitySiteBlockedBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySiteBlockedBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val url = intent.getStringExtra(EXTRA_URL).orEmpty()
        val ids = intent.getStringArrayExtra(EXTRA_GROUP_IDS).orEmpty().toSet()
        binding.tvSite.text = SiteAccess.siteOf(url)
        binding.btnBack.setOnClickListener { finish() }
        // Nothing to show while the request is made, unless it turns out it can't be.
        val askNow = intent.getBooleanExtra(EXTRA_ASK_NOW, false)
        binding.root.isVisible = !askNow

        val groupId = intent.getStringExtra("result_id")
        binding.btnContinue.isVisible = groupId != null
        binding.btnContinue.setOnClickListener {
            startActivity(Intent(this, WarningActivity::class.java).apply {
                putExtra("mode", Constants.WARNING_SCREEN_MODE_KEYWORD_BLOCKER)
                putExtra("result_id", groupId)
                putExtra("warning_config", intent.getStringExtra("warning_config"))
            })
            finish()
        }

        lifecycleScope.launch {
            try {
                showChoice(url, ids, askNow)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                CrashLogger(applicationContext).logNonFatalError(e)
                binding.root.isVisible = true
            }
        }
    }

    // A block of another page while this one is up starts it over.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        recreate()
    }

    private suspend fun showChoice(url: String, ids: Set<String>, askNow: Boolean) {
        val dataStore = DataStoreManager(applicationContext)
        val groups = dataStore.settings.first().blockedAppGroups.filter { it.id in ids }
        if (groups.isEmpty()) {
            binding.root.isVisible = true
            return
        }
        binding.tvGroups.text = getString(R.string.site_blocked_by, groups.joinToString(", ") { it.name })
        binding.tvGroups.isVisible = true

        val stuck = withContext(Dispatchers.IO) { groups.filter { opened(it, url) == null } }
        if (stuck.isNotEmpty()) {
            binding.tvNote.text =
                getString(R.string.site_blocked_stuck, stuck.joinToString(", ") { it.name })
            binding.tvNote.isVisible = true
            binding.root.isVisible = true
            return
        }
        if (askNow) {
            allow(dataStore, url, ids)
            return
        }
        binding.btnAllow.setText(
            when {
                groups.all { it.allowsOnlyWebsites } -> R.string.site_blocked_add
                groups.none { it.allowsOnlyWebsites } -> R.string.site_blocked_remove
                else -> R.string.site_blocked_allow
            }
        )
        binding.btnAllow.isVisible = true
        binding.btnAllow.setOnClickListener {
            binding.btnAllow.isEnabled = false
            lifecycleScope.launch { allow(dataStore, url, ids) }
        }
    }

    private fun opened(group: AppGroup, url: String): AppGroup? {
        val imported = group.copy(selectedKeywords = emptyList(), allowsOnlyWebsites = false)
        val isListed = KeywordMatcher.matchesPatterns(WebsiteLists.compile(this, imported), url)
        return SiteAccess.opened(group, url, isListed)
    }

    private suspend fun allow(dataStore: DataStoreManager, url: String, ids: Set<String>) {
        try {
            // Goes through the delay like any change that weakens a group.
            val requested = withContext(Dispatchers.IO) {
                dataStore.settingsForEditing.first().blockedAppGroups
                    .map { if (it.id in ids) opened(it, url) ?: it else it }
            }
            dataStore.updateAppGroups(requested)
            sendBroadcast(Intent(AppBlocker.INTENT_ACTION_REFRESH_APP_BLOCKER).setPackage(packageName))
            val live = dataStore.settings.first().blockedAppGroups
            val isLive = requested.filter { it.id in ids }.all { wanted ->
                live.any { it.id == wanted.id && it.selectedKeywords == wanted.selectedKeywords }
            }
            val message = if (isLive) R.string.site_blocked_done else R.string.site_blocked_waiting
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            finish()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CrashLogger(applicationContext).logNonFatalError(e)
            binding.btnAllow.isEnabled = true
            binding.btnAllow.isVisible = true
            binding.root.isVisible = true
        }
    }
}

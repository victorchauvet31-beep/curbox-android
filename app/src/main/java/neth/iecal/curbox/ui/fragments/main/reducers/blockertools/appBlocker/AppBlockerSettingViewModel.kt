package neth.iecal.curbox.ui.fragments.main.reducers.blockertools.appBlocker

import android.app.Application
import android.content.Intent
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.application
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import neth.iecal.curbox.data.models.BreakWait
import neth.iecal.curbox.blockers.AppBlocker
import neth.iecal.curbox.blockers.KeywordBlocker
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import neth.iecal.curbox.data.models.AppBlockerWarningScreenConfig
import neth.iecal.curbox.data.models.AppGroup
import neth.iecal.curbox.data.models.AppTimeConfig
import neth.iecal.curbox.data.models.AppUsageConfig
import neth.iecal.curbox.data.models.WebsiteListRef
import neth.iecal.curbox.data.models.WebsiteContent
import neth.iecal.curbox.data.models.hasWebsites
import neth.iecal.curbox.utils.LiveAndRequested
import neth.iecal.curbox.utils.DataStoreManager
import neth.iecal.curbox.utils.GroupUsage
import neth.iecal.curbox.utils.ListedGroup
import neth.iecal.curbox.utils.UsageStatsHelper
import neth.iecal.curbox.utils.WebsiteLists
import neth.iecal.curbox.utils.activeWindow
import java.io.IOException
import java.util.Calendar

class AppBlockerSettingViewModel(application: Application) : AndroidViewModel(application) {
    var currentUsageConfig: AppUsageConfig = AppUsageConfig(uniformLimit = 0)
    var currentTimeConfig: AppTimeConfig = AppTimeConfig.allDay()
    var warningScrnConfig: AppBlockerWarningScreenConfig = AppBlockerWarningScreenConfig()
    var unlockOptions = neth.iecal.curbox.data.models.GroupUnlockOptions()
    // Kept here instead of in fragment arguments because website lists can be very large.
    var selectedKeywords: LinkedHashSet<String> = linkedSetOf()
    var allowsOnlyWebsites = false
    var groupIcon = ""
    var blockedContent = WebsiteContent.PAGE
    var websiteCategories: LinkedHashSet<String> = linkedSetOf()
    var websiteExceptions: LinkedHashSet<String> = linkedSetOf()
    var websiteLists: MutableList<WebsiteListRef> = mutableListOf()

    private val dataStoreManager = DataStoreManager(application)
    private val usageStats = UsageStatsHelper(application)

    /**
     * Time left in the current schedule before this group hits its usage limit, in millis.
     * Returns null while the group's schedule is not active. Usage is the combined
     * total of every app and website in the group, matching how the blockers compare it.
     */
    suspend fun getRemainingUsageMillis(group: AppGroup): Long? {
        if (group.warningScreenConfig.isOnOpenConfig || group.hasWebsites) return null
        val config = group.config ?: return null
        val window = config.schedule.activeWindow() ?: return null

        val limitMillis = limitForToday(config.usage) * 60_000L
        val packages = group.selectedPackages.map { it.trim() }.toSet()
        val used = withContext(Dispatchers.IO) {
            GroupUsage.between(
                application,
                usageStats,
                packages,
                WebsiteLists.compile(application, group),
                window.startMs,
                minOf(System.currentTimeMillis(), window.endMs)
            )
        }
        return (limitMillis - used).coerceAtLeast(0L)
    }

    private fun limitForToday(config: AppUsageConfig): Long {
        return if (config.isDailyUniform) config.uniformLimit
        else config.dailyLimits[Calendar.getInstance().get(Calendar.DAY_OF_WEEK) - 1]
    }

    /** The groups the user asked for, including changes that are still waiting. For editing. */
    private val _groups = MutableStateFlow<List<AppGroup>>(emptyList())
    val groups: StateFlow<List<AppGroup>> = _groups
    /** The groups as they work right now. For showing. */
    private val _listedGroups = MutableStateFlow<List<ListedGroup<AppGroup>>>(emptyList())
    val listedGroups: StateFlow<List<ListedGroup<AppGroup>>> = _listedGroups
    /** The settings as enforced now, for the breaks of each group. */
    private val _liveState = MutableStateFlow<LiveAndRequested?>(null)
    val liveState: StateFlow<LiveAndRequested?> = _liveState

    /** Asked through a group's switch or by removing its apps, which is turning it off for a while. */
    suspend fun requestBreak(groupId: String, packages: List<String>, durationMinutes: Int): Boolean =
        requestBreaks(mapOf(groupId to packages), durationMinutes, BreakWait.TURN_OFF)

    suspend fun requestBreaks(
        targets: Map<String, List<String>>,
        durationMinutes: Int,
        wait: BreakWait
    ): Boolean = dataStoreManager.requestGroupBreaks(targets, durationMinutes, wait).also {
        if (it) requestAppBlockerRefresh()
    }

    suspend fun skipBreakWait(id: String, password: String): Boolean =
        dataStoreManager.skipWaitWithPassword(id, password)

    fun startBreak(id: String) {
        viewModelScope.launch {
            dataStoreManager.startGroupBreak(id)
            requestAppBlockerRefresh()
        }
    }

    fun cancelBreak(id: String) {
        viewModelScope.launch {
            dataStoreManager.cancelGroupBreak(id)
            requestAppBlockerRefresh()
        }
    }

    init {
        viewModelScope.launch {
            dataStoreManager.liveAndRequested.collectLatest { settings ->
                _groups.value = settings.requested.blockedAppGroups
                _listedGroups.value = settings.appGroups()
                _liveState.value = settings
            }
        }
    }

    private fun requestAppBlockerRefresh() {
        val intent = Intent(AppBlocker.INTENT_ACTION_REFRESH_APP_BLOCKER)
        application.sendBroadcast(intent)
    }

    val blockUnsupportedBrowsers: StateFlow<Boolean> = dataStoreManager.settings
        .map { it.keywordBlockerConfig.isActive && it.keywordBlockerConfig.blockAllExceptSupported }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun setBlockUnsupportedBrowsers(enabled: Boolean) = viewModelScope.launch {
        dataStoreManager.updateKeywordBlockerConfig {
            it.copy(isActive = it.isActive || enabled, blockAllExceptSupported = enabled)
        }
        application.sendBroadcast(Intent(KeywordBlocker.INTENT_ACTION_REFRESH_CONFIG))
    }

    private suspend fun persistGroups(newGroups: List<AppGroup>) {
        dataStoreManager.updateAppGroups(newGroups)
        requestAppBlockerRefresh()
        // The save is done, so a cleanup that fails only leaves a file behind until the next one.
        try {
            dataStoreManager.deleteUnusedWebsiteLists()
        } catch (e: IOException) {
            Log.w("AppBlockerSettings", "Unable to delete unused website lists", e)
        }
    }

    /** Saves an imported list, ready to add to the group being edited. */
    suspend fun importWebsiteList(name: String, websites: Collection<String>): WebsiteListRef =
        withContext(Dispatchers.IO) { WebsiteLists.save(application, name, websites) }

    /** The websites typed into the group being edited, then those in its imported lists. */
    suspend fun allEditedWebsites(): List<String> = withContext(Dispatchers.IO) {
        selectedKeywords.toList() + websiteLists.flatMap { WebsiteLists.read(application, it.id) }
    }

    fun addGroup(group: AppGroup) = viewModelScope.launch {
        addGroupAndWait(group)
    }

    suspend fun addGroupAndWait(group: AppGroup) {
        val currentSettings = dataStoreManager.settingsForEditing.first()
        val updatedGroups = currentSettings.blockedAppGroups.toMutableList().apply { add(group) }
        persistGroups(updatedGroups)
    }

    suspend fun updateGroupById(updatedGroup: AppGroup) {
        val currentSettings = dataStoreManager.settingsForEditing.first()
        val updatedGroups = currentSettings.blockedAppGroups.toMutableList()
        val index = updatedGroups.indexOfFirst { it.id == updatedGroup.id }
        if (index != -1) {
            updatedGroups[index] = updatedGroup
            persistGroups(updatedGroups)
        }
    }

    suspend fun deleteGroup(groupId: String) {
        val currentSettings = dataStoreManager.settingsForEditing.first()
        val updatedGroups = currentSettings.blockedAppGroups.filterNot { it.id == groupId }
        persistGroups(updatedGroups)
    }

    fun setGroupActive(groupId: String, isActive: Boolean) {
        viewModelScope.launch {
            dataStoreManager.setAppGroupActive(groupId, isActive)
            requestAppBlockerRefresh()
        }
    }

    fun undoWaitingChange(groupId: String, requestedAtMs: Long) {
        viewModelScope.launch { dataStoreManager.undoWaitingAppGroup(groupId, requestedAtMs) }
    }

    suspend fun hasWaitingChange(groupId: String): Boolean =
        dataStoreManager.liveAndRequested.first().appGroups()
            .any { it.group.id == groupId && it.waiting != null }
}

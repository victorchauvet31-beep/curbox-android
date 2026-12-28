package neth.iecal.curbox.utils

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Browser
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.google.android.material.color.MaterialColors
import com.google.gson.Gson
import neth.iecal.curbox.data.models.AppGroup
import neth.iecal.curbox.data.models.FocusBlockMode
import neth.iecal.curbox.data.models.GroupBreak
import neth.iecal.curbox.data.models.Settings
import neth.iecal.curbox.data.models.TimeInterval
import neth.iecal.curbox.data.models.hasWebsites
import neth.iecal.curbox.data.models.runningFocusGroup
import java.io.ByteArrayOutputStream
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.zip.GZIPOutputStream

/** The website rules as the extension in extension/ reads them. */
data class WebFilterGroup(
    val id: String = "",
    val name: String = "",
    val mode: String = "block",
    val content: String = "page",
    val entries: List<String> = emptyList(),
    val categories: List<String> = emptyList(),
    val exceptions: List<String> = emptyList(),
    val schedule: WebFilterSchedule? = null,
    /** Until when an unlock keeps it open, on the phone's clock. */
    val openUntil: Long = 0L,
    /** When it stops by itself, or 0. */
    val until: Long = 0L,
    /** Can't be asked open from the blocked page, such as a focus session. */
    val fixed: Boolean = false
)

/** Intervals in minutes of the day, one list per day from Sunday, or one for every day. */
data class WebFilterSchedule(val everyday: Boolean = true, val days: List<List<List<Int>>> = emptyList())

object WebFilterRules {
    /** Imported lists travel inside an address, which can only be so long. */
    private const val MAX_IMPORTED = 10_000

    fun groups(
        settings: Settings,
        clockMs: Long,
        wallMs: Long,
        readList: (String) -> List<String>
    ): List<WebFilterGroup> {
        var room = MAX_IMPORTED
        val rules = settings.blockedAppGroups.filter { it.isActive && it.hasWebsites }.map { group ->
            val imported = group.websiteLists.flatMap { readList(it.id) }.take(room)
            room -= imported.size
            WebFilterGroup(
                id = group.id,
                name = group.name,
                mode = if (group.allowsOnlyWebsites) "allow" else "block",
                content = group.blockedContent,
                entries = group.selectedKeywords + imported,
                categories = group.websiteCategories,
                exceptions = group.websiteExceptions,
                schedule = schedule(group),
                openUntil = openUntil(settings.appBreaks, group.id, clockMs, wallMs)
            )
        }
        val focus = settings.runningFocusGroup()?.takeIf { it.keywords.isNotEmpty() } ?: return rules
        return rules + WebFilterGroup(
            id = "focus",
            name = focus.groupName,
            mode = if (focus.blockMode == FocusBlockMode.BLOCK_SELECTED) "block" else "allow",
            entries = focus.keywords.sorted(),
            until = settings.activeManualFocusGroupId.second,
            fixed = true
        )
    }

    private fun openUntil(breaks: List<GroupBreak>, groupId: String, clockMs: Long, wallMs: Long): Long =
        breaks.filter {
            it.groupId == groupId && (it.isWholeGroup || it.isWebsites) && it.isRunning(clockMs, wallMs)
        }.maxOfOrNull {
            // Rounded, so the same unlock reads the same each time it is looked at.
            (wallMs + it.remainingMs(clockMs, wallMs)) / 10_000L * 10_000L
        } ?: 0L

    private fun schedule(group: AppGroup): WebFilterSchedule? {
        val schedule = group.config?.schedule ?: return null
        fun minutes(intervals: List<TimeInterval>?) = intervals.orEmpty().map {
            listOf(it.startHour * 60 + it.startMinute, it.endHour * 60 + it.endMinute)
        }
        return WebFilterSchedule(
            schedule.isEveryday,
            if (schedule.isEveryday) listOf(minutes(schedule.everydayIntervals))
            else (0..6).map { minutes(schedule.dailyIntervals[it]) }
        )
    }
}

/**
 * Sends the website rules to Bare Browser by opening an address there that the extension reads.
 * They are signed with a key that never leaves this phone's keystore, so the extension, which
 * keeps the first key it sees, takes rules from nobody else.
 */
object WebFilter {
    const val BROWSER = "org.barebrowser"
    const val HOST = "curbox.invalid"
    private const val KEY_ALIAS = "curbox_web_filter"
    private const val RESEND_AFTER_MS = 6 * 60 * 60_000L

    private fun prefs(context: Context) = context.getSharedPreferences("web_filter", Context.MODE_MULTI_PROCESS)

    fun isEnabled(context: Context) = prefs(context).getBoolean("enabled", false)

    /** True once the extension has answered, after which it does the blocking in Bare. */
    fun isPaired(context: Context) = prefs(context).getBoolean("paired", false)

    fun enable(context: Context) {
        prefs(context).edit().putBoolean("enabled", true).remove("sent_rules").commit()
    }

    /** The answer must carry the number sent with the rules, so a link alone can't claim it. */
    fun confirmPaired(context: Context, proof: String?): Boolean {
        val expected = prefs(context).getString("proof", null)
        if (!isEnabled(context) || expected == null || proof != expected) return false
        prefs(context).edit().putBoolean("paired", true).commit()
        return true
    }

    /** Sends the rules when they changed since last time, or a while has passed. */
    fun send(context: Context, groups: List<WebFilterGroup>) {
        val prefs = prefs(context)
        val rules = Gson().toJson(groups)
        val colors = colors(context)
        val content = rules + Gson().toJson(colors)
        val now = System.currentTimeMillis()
        val sentAt = prefs.getLong("sent_at", 0L)
        if (content.hashCode().toString() == prefs.getString("sent_rules", null) &&
            now - sentAt in 0 until RESEND_AFTER_MS
        ) return

        val version = maxOf(now, prefs.getLong("version", 0L) + 1)
        val proof = prefs.getString("proof", null)
            ?: base64(ByteArray(18).also(SecureRandom()::nextBytes))
        val state = mapOf(
            "version" to version,
            "app" to context.packageName,
            "proof" to proof,
            "theme" to colors,
            "groups" to groups
        )
        val packed = ByteArrayOutputStream().also { out ->
            GZIPOutputStream(out).use { it.write(Gson().toJson(state).toByteArray()) }
        }.toByteArray()

        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!store.containsAlias(KEY_ALIAS)) createKey()
        val signature = Signature.getInstance("SHA256withECDSA").run {
            initSign(store.getKey(KEY_ALIAS, null) as PrivateKey)
            update(packed)
            sign()
        }
        val publicKey = store.getCertificate(KEY_ALIAS).publicKey.encoded
        val data = "${base64(packed)}.${base64(derToRaw(signature))}.${base64(publicKey)}"

        prefs.edit().putLong("version", version).putString("proof", proof).commit()
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://$HOST/s#$data")).apply {
            setPackage(BROWSER)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
            // Reuses one tab instead of adding one each time.
            putExtra(Browser.EXTRA_APPLICATION_ID, context.packageName)
        })
        prefs.edit().putString("sent_rules", content.hashCode().toString()).putLong("sent_at", now).commit()
    }

    private fun createKey() {
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply {
            initialize(
                KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_SIGN)
                    .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .build()
            )
        }.generateKeyPair()
    }

    private fun base64(bytes: ByteArray) =
        Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

    /** Android signs in DER, while the browser expects the two numbers side by side. */
    fun derToRaw(der: ByteArray): ByteArray {
        val raw = ByteArray(64)
        var at = if (der[1].toInt() and 0x80 != 0) 3 else 2
        for (part in 0..1) {
            val length = der[at + 1].toInt()
            val number = der.copyOfRange(at + 2, at + 2 + length).dropWhile { it == 0.toByte() }.toByteArray()
            number.copyInto(raw, (part + 1) * 32 - number.size)
            at += 2 + length
        }
        return raw
    }

    /** The colors of the theme the user picked, for the extension's pages. */
    private fun colors(context: Context): Map<String, String> {
        val themed = AppThemes.wrap(context)
        fun color(attribute: Int) = String.format("#%06x", 0xFFFFFF and MaterialColors.getColor(themed, attribute, 0))
        return mapOf(
            "bg" to color(com.google.android.material.R.attr.colorSurface),
            "card" to color(com.google.android.material.R.attr.colorSurfaceContainer),
            "text" to color(com.google.android.material.R.attr.colorOnSurface),
            "muted" to color(com.google.android.material.R.attr.colorOnSurfaceVariant),
            "primary" to color(com.google.android.material.R.attr.colorPrimary),
            "on-primary" to color(com.google.android.material.R.attr.colorOnPrimary)
        )
    }
}

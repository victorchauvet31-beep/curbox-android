package neth.iecal.curbox.ui.activity

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import neth.iecal.curbox.CrashLogger
import neth.iecal.curbox.R
import neth.iecal.curbox.utils.WebFilter

/**
 * Takes the links of the extension's pages. Anything can open them, so a website is asked for
 * at once only with the number the extension was sent. Otherwise the user confirms on the next
 * screen. The delay applies either way.
 */
class WebFilterLinkActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            handle()
        } catch (e: Exception) {
            CrashLogger(applicationContext).logNonFatalError(e)
        }
        finish()
    }

    private fun handle() {
        val link = intent.data ?: return
        when (link.host) {
            // Sends the rules again. Anything can open this, which only sends the browser the real rules.
            "connect" -> {
                WebFilter.enable(this)
                packageManager.getLaunchIntentForPackage(WebFilter.BROWSER)?.let(::startActivity)
            }

            "paired" -> if (WebFilter.confirmPaired(this, link.getQueryParameter("proof"))) {
                Toast.makeText(this, R.string.web_filter_connected, Toast.LENGTH_LONG).show()
            }

            "allow" -> {
                val url = link.getQueryParameter("url")?.take(2_000)?.substringAfter("://") ?: return
                val groups = link.getQueryParameter("groups")?.split(',')?.take(50) ?: return
                startActivity(Intent(this, SiteBlockedActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                    putExtra(SiteBlockedActivity.EXTRA_URL, url)
                    putExtra(SiteBlockedActivity.EXTRA_GROUP_IDS, groups.toTypedArray())
                    // The tap on the extension's page was the confirmation.
                    putExtra(
                        SiteBlockedActivity.EXTRA_ASK_NOW,
                        WebFilter.isFromExtension(this@WebFilterLinkActivity, link.getQueryParameter("proof"))
                    )
                })
            }
        }
    }
}

package neth.iecal.curbox.blockers

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleAssistantOnlyTest {
    private val robin = "com.google.android.apps.search.assistant.surfaces.voice.robin"

    @Test
    fun onlyTheAssistantPanelStaysOpen() {
        assertTrue(GoogleAssistantOnly.isAllowedScreen("$robin.ui.floaty.activity.FloatyActivity"))
        assertFalse(GoogleAssistantOnly.isAllowedScreen("$robin.main.MainActivity"))
        assertFalse(GoogleAssistantOnly.isAllowedScreen("com.google.android.apps.search.googleapp.activity.GoogleAppActivity"))
    }
}

package neth.iecal.curbox.antiuninstall

import android.content.Context

/**
 * Asked for by the owner of this fork to test without waiting: the first time the app opens with
 * this file in it, an existing lock opens. It works once, and the next build leaves it out.
 */
object OneTimeUnlock {
    fun run(context: Context) {
        val prefs = context.getSharedPreferences("one_time_unlock", Context.MODE_PRIVATE)
        if (prefs.getBoolean("used", false)) return
        // Used up even when nothing is locked, so it can't be kept for later.
        prefs.edit().putBoolean("used", true).commit()
        if (Lock.isLocked(context)) Lock.unlock(context)
    }
}

package neth.iecal.curbox.antiuninstall

import androidx.annotation.RequiresApi
import android.os.PersistableBundle
import android.os.Build
import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent

class AdminReceiver : DeviceAdminReceiver() {
    override fun onEnabled(context: Context, intent: Intent) {
        GuardService.start(context)
    }

    @RequiresApi(Build.VERSION_CODES.P)
    override fun onTransferOwnershipComplete(context: Context, bundle: PersistableBundle?) {
        val app = context.applicationContext
        val pending = goAsync()
        Thread {
            try {
                OwnershipTransfer.dropInheritedRules(app)
                GuardService.start(app)
            } finally {
                pending.finish()
            }
        }.start()
    }
}

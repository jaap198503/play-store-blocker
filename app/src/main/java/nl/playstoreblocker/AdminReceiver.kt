package nl.playstoreblocker

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * Apparaatbeheerder zonder beleidsregels. Zolang hij actief is, weigert Android de app te
 * verwijderen; je moet hem eerst uitzetten. Dat uitzetten gebeurt in Instellingen, en die
 * schermen bewaakt de toegankelijkheidsservice met de pincode.
 */
class AdminReceiver : DeviceAdminReceiver() {

    override fun onEnabled(context: Context, intent: Intent) {
        Log.i(Config.TAG, "device admin enabled")
    }

    override fun onDisableRequested(context: Context, intent: Intent): CharSequence =
        context.getString(R.string.admin_disable_warning)

    override fun onDisabled(context: Context, intent: Intent) {
        Log.w(Config.TAG, "device admin disabled")
    }

    companion object {
        fun component(context: Context) = ComponentName(context, AdminReceiver::class.java)

        fun isActive(context: Context): Boolean =
            dpm(context).isAdminActive(component(context))

        /** Scherm van Android waarin de ouder de apparaatbeheerder aanzet. */
        fun activationIntent(context: Context): Intent =
            Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, component(context))
                .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, context.getString(R.string.admin_explanation))

        /**
         * Zet de apparaatbeheerder uit en opent daarna de verwijderdialoog van Android.
         * Alleen aanroepen na een juiste pincode.
         */
        fun uninstallApp(context: Context) {
            val appContext = context.applicationContext
            if (isActive(appContext)) dpm(appContext).removeActiveAdmin(component(appContext))
            // removeActiveAdmin werkt asynchroon; wacht tot Android hem echt kwijt is.
            val handler = Handler(Looper.getMainLooper())
            var tries = 0
            fun openUninstall() {
                if (isActive(appContext) && tries++ < 30) {
                    handler.postDelayed({ openUninstall() }, 100L)
                    return
                }
                Log.i(Config.TAG, "opening uninstall dialog; admin active=${isActive(appContext)}")
                appContext.startActivity(
                    Intent(Intent.ACTION_DELETE, Uri.parse("package:${appContext.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            openUninstall()
        }

        private fun dpm(context: Context) =
            context.getSystemService(DevicePolicyManager::class.java)
    }
}

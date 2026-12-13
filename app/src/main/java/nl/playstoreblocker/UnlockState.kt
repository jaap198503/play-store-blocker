package nl.playstoreblocker

import android.content.Context
import android.os.SystemClock
import android.provider.Settings

/**
 * Twee aparte ontgrendelvensters:
 * - [playStore]: het kind mag de Play Store even gebruiken.
 * - [settings]: de ouder mag even bij de beschermde instellingen (service uitzetten, app-info,
 *   apparaatbeheer, verwijderen). Een open Play Store geeft dus géén toegang tot die instellingen.
 */
object UnlockState {
    val playStore = UnlockWindow("unlock_state")
    val settings = UnlockWindow("settings_unlock_state")
}

/**
 * Bewaart wanneer een venster voor het laatst is geopend.
 *
 * Het venster loopt op SystemClock.elapsedRealtime(): die telt ook diepe slaap mee en
 * verandert niet als iemand de klok verzet. elapsedRealtime begint na een herstart weer bij 0,
 * daarom bewaren we ook de boot-teller. Een ontgrendeling van vóór een herstart telt dan niet meer
 * (de blokkade valt dus altijd terug op "dicht").
 */
class UnlockWindow(private val prefsName: String) {

    fun unlock(context: Context, minutes: Int) {
        val clamped = minutes.coerceIn(1, Config.MAX_UNLOCK_MINUTES)
        prefs(context).edit()
            .putLong(KEY_DURATION_MS, clamped * 60_000L)
            .putLong(KEY_UNLOCKED_AT, SystemClock.elapsedRealtime())
            .putInt(KEY_BOOT_COUNT, bootCount(context))
            .commit()
    }

    /** Resterende milliseconden van het venster; 0 als het dicht hoort te zijn. */
    fun remainingMs(context: Context): Long {
        val prefs = prefs(context)
        val unlockedAt = prefs.getLong(KEY_UNLOCKED_AT, -1L)
        if (unlockedAt < 0L) return 0L
        if (prefs.getInt(KEY_BOOT_COUNT, -1) != bootCount(context)) return 0L

        val elapsed = SystemClock.elapsedRealtime() - unlockedAt
        if (elapsed < 0L) return 0L
        val duration = prefs.getLong(KEY_DURATION_MS, 0L)
        return (duration - elapsed).coerceAtLeast(0L)
    }

    fun isUnlocked(context: Context): Boolean = remainingMs(context) > 0L

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    private fun bootCount(context: Context): Int =
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)

    private companion object {
        const val KEY_UNLOCKED_AT = "unlocked_at_elapsed"
        const val KEY_BOOT_COUNT = "boot_count"
        const val KEY_DURATION_MS = "duration_ms"
    }
}

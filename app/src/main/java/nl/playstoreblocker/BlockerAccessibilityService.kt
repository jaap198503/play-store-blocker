package nl.playstoreblocker

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import nl.playstoreblocker.Config.TAG

/**
 * Blokkeert de Play Store: zodra een venster van een geblokkeerd pakket voorop komt en er geen
 * actief ontgrendelvenster is, gaan we naar het startscherm en tonen we het pincodescherm.
 *
 * Bewaakt ook zichzelf: toont Instellingen (of een andere systeemapp uit
 * [Config.PROTECTED_SETTINGS_PACKAGES]) een scherm met de naam van deze app, dan kan het kind daar
 * de service uitzetten, de app stoppen, de apparaatbeheerder uitzetten of de app verwijderen. Dan
 * gaan we ook naar het startscherm en vragen we de pincode.
 */
class BlockerAccessibilityService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private val expiryCheck = Runnable { checkAtExpiry() }
    private val settingsCheck = Runnable { checkSettingsScreen() }

    private var lastBlockAt = 0L
    private var expiryRetries = 0

    /**
     * Staat het scherm open waarin de ouder de apparaatbeheerder aanzet? Samsung legt daar een
     * dialoog overheen, dus we onthouden het tot er een ander scherm dan zo'n dialoog voorop komt.
     */
    private var adminActivationOpen = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Log.i(TAG, "service connected; pin set = ${PinStore.isSet(this)}; admin = ${AdminReceiver.isActive(this)}")
        // De service kan herstarten terwijl een ontgrendelvenster nog loopt.
        scheduleExpiryCheck()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName) return

        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                Log.d(TAG, "window: $pkg / ${event.className}")
                val cls = event.className?.toString().orEmpty()
                if (cls.contains("DeviceAdminAdd")) {
                    adminActivationOpen = true
                } else if (!(pkg == "com.android.settings" && cls.contains("Dialog"))) {
                    // Elk ander scherm (ook een ander scherm in Instellingen) sluit de uitzondering.
                    adminActivationOpen = false
                }

                if (pkg in Config.BLOCKED_PACKAGES && !UnlockState.playStore.isUnlocked(this)) {
                    // Zonder ingestelde pincode kan niemand ontgrendelen: dan blokkeren we nog niet.
                    if (!PinStore.isSet(this)) {
                        Log.w(TAG, "no pin set yet; not blocking (open the app to set one)")
                        return
                    }
                    block("window event from $pkg", BlockActivity.MODE_PLAY_STORE, pkg)
                } else if (pkg in Config.PROTECTED_SETTINGS_PACKAGES) {
                    handler.removeCallbacks(settingsCheck)
                    checkSettingsScreen()
                    // Lijsten in Instellingen vullen zich pas na het openen, en Samsung meldt dat
                    // niet altijd met een inhoudswijziging. Kijk daarom nog een paar keer.
                    for (delay in SETTINGS_RECHECK_DELAYS_MS) handler.postDelayed(settingsCheck, delay)
                }
            }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                // Instellingen wisselt vaak van scherm binnen hetzelfde venster, of je scrolt onze
                // naam in beeld. Die events komen in groten getale: één controle per korte periode.
                if (pkg in Config.PROTECTED_SETTINGS_PACKAGES && !handler.hasCallbacks(settingsCheck)) {
                    handler.postDelayed(settingsCheck, SETTINGS_CHECK_DELAY_MS)
                }
            }
        }
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        Log.w(TAG, "service unbound")
        if (instance === this) instance = null
        handler.removeCallbacks(expiryCheck)
        handler.removeCallbacks(settingsCheck)
        return super.onUnbind(intent)
    }

    /** Aangeroepen door BlockActivity na een juiste pincode. */
    fun onUnlocked() {
        scheduleExpiryCheck()
    }

    /**
     * Staat er een scherm van een beschermde systeemapp voorop dat over deze app gaat, en is er geen
     * ontgrendelvenster voor de instellingen? Dan blokkeren.
     */
    private fun checkSettingsScreen() {
        if (!PinStore.isSet(this) || UnlockState.settings.isUnlocked(this)) return
        // Samsung-Instellingen meldt lang niet elke inhoudswijziging, dus de node-cache van deze
        // service kan een leeg, oud scherm bevatten. Vraag het scherm vers op.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) clearCache()
        // Op een tablet toont Instellingen twee panelen naast elkaar, elk in een eigen venster.
        // Daarom kijken we in alle vensters op het scherm, niet alleen in het actieve.
        val adminListTitles = deviceAdminListTitles()
        val match = settingsWindows().firstOrNull { (title, root) ->
            showsThisApp(root) || title?.toString()?.trim() in adminListTitles
        } ?: return
        val pkg = match.second.packageName.toString()

        // Het scherm waarin de ouder de apparaatbeheerder aanzet, laten we door. Hetzelfde scherm
        // dient ook om hem uit te zetten; dat kan alleen als hij al aan staat.
        if (adminActivationOpen && pkg == "com.android.settings" && !AdminReceiver.isActive(this)) {
            Log.i(TAG, "device admin activation screen; not blocking")
            return
        }
        block("settings screen about this app in $pkg", BlockActivity.MODE_SETTINGS, pkg)
    }

    /** Vensters (met hun inhoud) van beschermde systeemapps die nu op het scherm staan. */
    private fun settingsWindows(): List<Pair<CharSequence?, AccessibilityNodeInfo>> {
        val found: List<Pair<CharSequence?, AccessibilityNodeInfo>> = windows
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .mapNotNull { w -> w.root?.let { w.title to it } }
            .ifEmpty { listOfNotNull(rootInActiveWindow?.let { null to it }) }
        return found.filter { it.second.packageName?.toString() in Config.PROTECTED_SETTINGS_PACKAGES }
    }

    /**
     * Titels van de lijst "Apps voor apparaatbeheer" in de taal van het toestel. Op die lijst zet je
     * de verwijderbeveiliging uit, maar Android verbergt de regels ervan voor toegankelijkheidsservices
     * (gevoelige gegevens), zodat we onze naam er niet in zien. We herkennen het scherm daarom aan de
     * venstertitel, die we uit de teksten van Instellingen zelf halen.
     */
    private fun deviceAdminListTitles(): Set<String> {
        cachedAdminTitles?.let { return it }
        val titles = HashSet<String>()
        try {
            val res = packageManager.getResourcesForApplication("com.android.settings")
            for (name in DEVICE_ADMIN_TITLE_RESOURCES) {
                val id = res.getIdentifier(name, "string", "com.android.settings")
                if (id != 0) titles.add(res.getString(id).trim())
            }
        } catch (e: Exception) {
            Log.w(TAG, "could not read settings titles", e)
        }
        Log.i(TAG, "device admin list titles: $titles")
        cachedAdminTitles = titles
        return titles
    }

    private var cachedAdminTitles: Set<String>? = null

    /** Andere taal ingesteld: titels opnieuw ophalen. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        cachedAdminTitles = null
    }

    private fun showsThisApp(root: AccessibilityNodeInfo): Boolean {
        val needles = setOf(getString(R.string.app_name), getString(R.string.service_label), packageName)
        return needles.any { root.findAccessibilityNodeInfosByText(it).isNotEmpty() }
    }

    private fun scheduleExpiryCheck() {
        handler.removeCallbacks(expiryCheck)
        val remaining = listOf(UnlockState.playStore.remainingMs(this), UnlockState.settings.remainingMs(this))
            .filter { it > 0L }
            .minOrNull() ?: return
        expiryRetries = 0
        handler.postDelayed(expiryCheck, remaining + EXPIRY_MARGIN_MS)
        Log.i(TAG, "next unlock window closes in ${remaining / 1000}s")
    }

    /**
     * Een venster is verlopen. Staat de Play Store of een beschermd scherm nog voorop, dan komt er
     * geen venster-event meer vanzelf, dus kijken we zelf welke app voorop staat.
     */
    private fun checkAtExpiry() {
        val foreground = rootInActiveWindow?.packageName?.toString()
        Log.i(TAG, "unlock window check; foreground=$foreground")
        when {
            foreground != null && foreground in Config.BLOCKED_PACKAGES ->
                if (!UnlockState.playStore.isUnlocked(this) && PinStore.isSet(this)) {
                    block("unlock window expired", BlockActivity.MODE_PLAY_STORE, foreground)
                }
            foreground != null && foreground in Config.PROTECTED_SETTINGS_PACKAGES -> checkSettingsScreen()
            foreground == null && expiryRetries < MAX_EXPIRY_RETRIES -> {
                expiryRetries++
                handler.postDelayed(expiryCheck, EXPIRY_RETRY_MS)
                return
            }
        }
        // Loopt het andere venster nog, plan dan de volgende controle.
        scheduleExpiryCheck()
    }

    private fun block(reason: String, mode: String, pkg: String) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastBlockAt < BLOCK_DEBOUNCE_MS) return
        lastBlockAt = now

        Log.i(TAG, "blocking: $reason")
        performGlobalAction(GLOBAL_ACTION_HOME)
        // Pas na de HOME-overgang starten, anders overdekt het startscherm het pincodescherm.
        handler.postDelayed({ showBlockScreen(mode, pkg) }, SHOW_BLOCK_DELAY_MS)
    }

    private fun showBlockScreen(mode: String, pkg: String) {
        try {
            startActivity(
                Intent(this, BlockActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(BlockActivity.EXTRA_MODE, mode)
                    .putExtra(BlockActivity.EXTRA_RETURN_PACKAGE, pkg)
            )
        } catch (e: Exception) {
            Log.e(TAG, "could not start BlockActivity", e)
        }
    }

    companion object {
        private const val BLOCK_DEBOUNCE_MS = 400L
        private const val SHOW_BLOCK_DELAY_MS = 350L
        private const val SETTINGS_CHECK_DELAY_MS = 150L
        private val DEVICE_ADMIN_TITLE_RESOURCES = listOf(
            "device_admin_settings_title",
            "manage_device_admin",
            "sec_device_admin_settings_title",
        )
        private val SETTINGS_RECHECK_DELAYS_MS = longArrayOf(300L, 800L, 1_500L, 3_000L)
        private const val EXPIRY_MARGIN_MS = 250L
        private const val EXPIRY_RETRY_MS = 1_000L
        private const val MAX_EXPIRY_RETRIES = 3

        @Volatile
        var instance: BlockerAccessibilityService? = null
            private set
    }
}

package nl.playstoreblocker

object Config {
    const val TAG = "PSBlocker"

    const val PLAY_STORE_PACKAGE = "com.android.vending"

    /** Pakketten die alleen binnen een ontgrendelvenster open mogen. */
    val BLOCKED_PACKAGES: Set<String> = setOf(PLAY_STORE_PACKAGE)

    /** Standaardduur in minuten zolang de ouder er geen eigen waarde voor heeft ingesteld. */
    const val FALLBACK_UNLOCK_MINUTES = 10

    /** Maximaal aantal minuten dat de ouder kan invullen. */
    const val MAX_UNLOCK_MINUTES = 180

    /**
     * Systeemapps waarin je deze app kunt uitzetten, stoppen, laten slapen of verwijderen.
     * Toont een van deze apps een scherm met de naam van deze app, dan vragen we eerst de pincode.
     */
    val PROTECTED_SETTINGS_PACKAGES: Set<String> = setOf(
        "com.android.settings",                // Instellingen (ook op Samsung), app-info, apparaatbeheer
        "com.samsung.accessibility",           // Toegankelijkheid op Samsung (One UI)
        "com.android.settings.intelligence",   // Zoeken in Instellingen
        "com.google.android.packageinstaller", // Verwijderdialoog
        "com.android.packageinstaller",
        "com.samsung.android.lool",            // Apparaatonderhoud: apps in slaap zetten
        "com.samsung.android.sm.devicesecurity",
        "com.google.android.apps.wellbeing",   // Digitaal welzijn: app pauzeren
        "com.samsung.android.forest",          // Digitaal welzijn op Samsung
    )

    /** Zoveel minuten blijven de beschermde instellingen open na een juiste pincode. */
    const val SETTINGS_UNLOCK_MINUTES = 5
}

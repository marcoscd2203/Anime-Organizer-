package com.animeorganizer.data

import android.content.Context

data class AppSettings(
    /** Confianza mínima (0–1) para considerar que aparece un personaje. */
    val threshold: Float = DEFAULT_THRESHOLD,
    /** Si no se encuentra en la imagen completa, analizar recortes (más lento). */
    val deepScan: Boolean = false,
    /** Cuántos fotogramas de cada GIF animado se analizan. */
    val gifFrames: Int = 6,
    val enabled: Set<AnimeCharacter> = AnimeCharacter.entries.toSet(),
) {
    companion object {
        const val DEFAULT_THRESHOLD = 0.60f
    }
}

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun load(): AppSettings = AppSettings(
        threshold = prefs.getFloat("threshold", AppSettings.DEFAULT_THRESHOLD),
        deepScan = prefs.getBoolean("deepScan", false),
        gifFrames = prefs.getInt("gifFrames", 6),
        enabled = AnimeCharacter.entries.filter { prefs.getBoolean("char_${it.name}", true) }.toSet(),
    )

    fun save(settings: AppSettings) {
        prefs.edit().apply {
            putFloat("threshold", settings.threshold)
            putBoolean("deepScan", settings.deepScan)
            putInt("gifFrames", settings.gifFrames)
            AnimeCharacter.entries.forEach { putBoolean("char_${it.name}", it in settings.enabled) }
        }.apply()
    }
}

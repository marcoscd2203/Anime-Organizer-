package com.animeorganizer.data

import android.content.Context

enum class DeepMode(val label: String, val description: String) {
    AUTO("Auto", "Revisa recortes solo cuando una imagen queda cerca de coincidir."),
    ALWAYS("Siempre", "Revisa recortes en toda imagen que no coincida. Mucho más lento."),
    NEVER("Nunca", "Solo la imagen completa. Lo más rápido."),
}

data class AppSettings(
    /** Confianza mínima (0–1) para considerar que aparece un personaje. */
    val threshold: Float = DEFAULT_THRESHOLD,
    val enabled: Set<AnimeCharacter> = AnimeCharacter.entries.toSet(),
    /** Reconocer también por rasgos (colores, peinado, accesorios). */
    val useTraits: Boolean = true,
    /** Mostrar las imágenes que quedaron cerca del umbral, sin marcarlas. */
    val showDoubtful: Boolean = true,
    val deepMode: DeepMode = DeepMode.AUTO,
    /** Cuántos fotogramas de cada GIF animado se analizan. */
    val gifFrames: Int = 6,
) {
    companion object {
        const val DEFAULT_THRESHOLD = 0.60f
    }
}

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun load(): AppSettings = AppSettings(
        threshold = prefs.getFloat("threshold", AppSettings.DEFAULT_THRESHOLD),
        enabled = AnimeCharacter.entries.filter { prefs.getBoolean("char_${it.name}", true) }.toSet(),
        useTraits = prefs.getBoolean("useTraits", true),
        showDoubtful = prefs.getBoolean("showDoubtful", true),
        deepMode = runCatching { DeepMode.valueOf(prefs.getString("deepMode", null) ?: "AUTO") }
            .getOrDefault(DeepMode.AUTO),
        gifFrames = prefs.getInt("gifFrames", 6),
    )

    fun save(s: AppSettings) {
        prefs.edit().apply {
            putFloat("threshold", s.threshold)
            AnimeCharacter.entries.forEach { putBoolean("char_${it.name}", it in s.enabled) }
            putBoolean("useTraits", s.useTraits)
            putBoolean("showDoubtful", s.showDoubtful)
            putString("deepMode", s.deepMode.name)
            putInt("gifFrames", s.gifFrames)
        }.apply()
    }
}

package com.animeorganizer.data

import android.content.Context

/** Equilibrio entre velocidad y exhaustividad de la búsqueda. */
enum class SearchMode(
    val label: String,
    val description: String,
    /** Descartar antes de usar la IA las imágenes sin los colores de los personajes. */
    val colorFilter: Boolean,
    /** Descartar imágenes en blanco y negro (manga, bocetos) en el filtro de color. */
    val skipGrayscale: Boolean,
    /** Máximo de fotogramas por GIF. */
    val gifFrames: Int,
    /** Recortes que se analizan cuando una imagen queda cerca de coincidir (0 = ninguno). */
    val crops: Int,
    /** Desde qué puntuación una imagen "queda cerca" y vale la pena mirar recortes/fotogramas. */
    val nearMissFloor: Float,
    /**
     * Proporción mínima de píxeles turquesa o rojos para pasar el filtro de color.
     * Medido con imágenes reales: ninguna con Miku/Teto quedó por debajo de 1,9 %;
     * con 1,2 % se descartan ~47 % de las fotos comunes, con 0,4 % ~32 %.
     */
    val colorMin: Float,
    /**
     * Resolución del análisis. Medido con imágenes reales: a 384 px se conservaron todas las
     * de Miku/Teto sin falsos positivos nuevos y es ~26 % más rápido; a 352 o menos aparecen errores.
     */
    val imageSize: Int,
) {
    FAST(
        "Rápido",
        "Filtra por color y analiza a 384 px, sin recortes y con pocos fotogramas de GIF. Lo más veloz.",
        colorFilter = true, skipGrayscale = true, gifFrames = 3, crops = 0, nearMissFloor = 0.20f,
        colorMin = 0.012f, imageSize = 384,
    ),
    BALANCED(
        "Equilibrado",
        "Filtra por color, pero incluye manga en blanco y negro. Revisa 2 recortes si una imagen queda cerca.",
        colorFilter = true, skipGrayscale = false, gifFrames = 4, crops = 2, nearMissFloor = 0.30f,
        colorMin = 0.004f, imageSize = 448,
    ),
    THOROUGH(
        "Exhaustivo",
        "Analiza todas las imágenes con la IA y revisa 5 recortes si una queda cerca. Mucho más lento.",
        colorFilter = false, skipGrayscale = false, gifFrames = 8, crops = 5, nearMissFloor = 0.15f,
        colorMin = 0f, imageSize = 448,
    ),
}

data class AppSettings(
    /** Confianza mínima (0–1) para considerar que aparece un personaje. */
    val threshold: Float = DEFAULT_THRESHOLD,
    val enabled: Set<AnimeCharacter> = AnimeCharacter.entries.toSet(),
    /** Reconocer también por rasgos (colores, peinado, accesorios). */
    val useTraits: Boolean = true,
    /** Mostrar las imágenes que quedaron cerca del umbral, sin marcarlas. */
    val showDoubtful: Boolean = true,
    val searchMode: SearchMode = SearchMode.FAST,
    /** Carpetas (RELATIVE_PATH) que no se revisan. */
    val excludedFolders: Set<String> = emptySet(),
    /** false hasta que se aplica la exclusión inicial de las fotos de la cámara. */
    val foldersInitialized: Boolean = false,
    /** Imágenes que la IA analiza juntas por pasada. */
    val batchSize: Int = DEFAULT_BATCH,
    /** Carpeta principal (RELATIVE_PATH) donde quedan todas las imágenes organizadas. */
    val baseFolder: String = DEFAULT_BASE,
) {
    companion object {
        const val DEFAULT_THRESHOLD = 0.60f
        const val DEFAULT_BATCH = 1
        const val DEFAULT_BASE = "Pictures/"
        val BATCH_OPTIONS = listOf(1, 3, 5)
    }
}

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun load(): AppSettings = AppSettings(
        threshold = prefs.getFloat("threshold", AppSettings.DEFAULT_THRESHOLD),
        enabled = AnimeCharacter.entries.filter { prefs.getBoolean("char_${it.name}", true) }.toSet(),
        useTraits = prefs.getBoolean("useTraits", true),
        showDoubtful = prefs.getBoolean("showDoubtful", true),
        searchMode = runCatching { SearchMode.valueOf(prefs.getString("searchMode", null) ?: "FAST") }
            .getOrDefault(SearchMode.FAST),
        excludedFolders = prefs.getStringSet("excludedFolders", emptySet())?.toSet() ?: emptySet(),
        foldersInitialized = prefs.getBoolean("foldersInitialized", false),
        batchSize = prefs.getInt("batchSize2", AppSettings.DEFAULT_BATCH),
        baseFolder = prefs.getString("baseFolder", null)?.let(MediaRepository::validBase) ?: AppSettings.DEFAULT_BASE,
    )

    fun save(s: AppSettings) {
        prefs.edit().apply {
            putFloat("threshold", s.threshold)
            AnimeCharacter.entries.forEach { putBoolean("char_${it.name}", it in s.enabled) }
            putBoolean("useTraits", s.useTraits)
            putBoolean("showDoubtful", s.showDoubtful)
            putString("searchMode", s.searchMode.name)
            putStringSet("excludedFolders", s.excludedFolders)
            putBoolean("foldersInitialized", s.foldersInitialized)
            putInt("batchSize2", s.batchSize)
            putString("baseFolder", s.baseFolder)
        }.apply()
    }
}

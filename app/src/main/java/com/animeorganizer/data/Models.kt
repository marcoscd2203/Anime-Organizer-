package com.animeorganizer.data

import android.net.Uri

/**
 * Rasgos visuales que el modelo detecta como etiquetas generales. Sirven para
 * reconocer al personaje cuando la etiqueta del personaje es débil (fan art,
 * chibi, 3D, cosplay): por ejemplo, pelo turquesa + coletas.
 */
class TraitRule(
    /** Color de pelo característico (al menos uno debe aparecer). */
    val colors: List<String>,
    /** Peinado característico (al menos uno debe aparecer). */
    val styles: List<String>,
    /** Detalles que refuerzan la coincidencia. */
    val extras: List<String>,
    /** Explicación para el usuario. */
    val description: String,
)

/**
 * Versión del personaje que el modelo reconoce con su propia etiqueta (Snow Miku, Sakura Miku…).
 * En esas imágenes la etiqueta principal a veces sale baja: la de la versión cuenta igual.
 */
class Variant(val tag: String, val name: String)

/** Personajes que la app sabe reconocer. `tag` es la etiqueta del modelo WD. */
enum class AnimeCharacter(
    val tag: String,
    val displayName: String,
    val shortName: String,
    val traits: TraitRule,
    val variants: List<Variant> = emptyList(),
) {
    MIKU(
        "hatsune_miku", "Hatsune Miku", "Miku",
        variants = listOf(
            Variant("yuki_miku", "Snow Miku"),
            Variant("sakura_miku", "Sakura Miku"),
            Variant("hatsune_miku_(append)", "Miku Append"),
            Variant("magical_mirai_miku", "Magical Mirai"),
            Variant("racing_miku", "Racing Miku"),
            Variant("chibi_miku", "Chibi Miku"),
        ),
        traits = TraitRule(
            colors = listOf("aqua_hair"),
            styles = listOf("twintails"),
            extras = listOf(
                "very_long_hair", "headset", "necktie", "aqua_necktie",
                "detached_sleeves", "aqua_eyes", "number_tattoo", "shoulder_tattoo",
            ),
            description = "pelo turquesa y coletas",
        ),
    ),
    TETO(
        "kasane_teto", "Kasane Teto", "Teto",
        traits = TraitRule(
            colors = listOf("red_hair"),
            styles = listOf("twin_drills", "drill_hair"),
            extras = listOf("red_eyes", "ahoge", "detached_sleeves", "medium_hair"),
            description = "pelo rojo y tirabuzones",
        ),
    ),
}

/** Una imagen tal como la informa MediaStore. */
data class MediaImage(
    val uri: Uri,
    val name: String,
    val relativePath: String,
    val mimeType: String,
    val sizeBytes: Long,
    val dateModified: Long,
    /** App que creó el archivo (Android 11+), si el sistema lo sabe. */
    val ownerPackage: String? = null,
) {
    val isGif: Boolean get() = mimeType == "image/gif"

    /** Cambia si el archivo se modifica: así se sabe si hay que volver a analizarlo. */
    /**
     * Identifica la imagen en la memoria de escaneo por nombre, tamaño y fecha, no por su
     * URI: así se reconoce aunque se mueva de carpeta o Android vuelva a indexar la galería.
     */
    val cacheKey: String get() = "$name|$sizeBytes|$dateModified"
}

/** Lo que el modelo vio en una imagen, sin aplicar todavía ningún umbral. */
class ImageResult(
    val image: MediaImage,
    /** Probabilidad de cada etiqueta de `TrackedTags.all`. */
    val tags: FloatArray,
    val frames: Int,
    val dHash: Long,
    val sha: String?,
)

/** Huella de una imagen que ya está en la carpeta de destino. */
class Fingerprint(val sha: String?, val dHash: Long, val name: String)

enum class Confidence(val title: String, val description: String) {
    SURE("Seguras", "El modelo reconoce al personaje con claridad."),
    LIKELY("Probables", "Coinciden, pero conviene darles un vistazo."),
    DOUBTFUL("Dudosas", "Quedaron cerca del umbral. Revisalas: no se marcan solas."),
}

/**
 * Puntuación final de un personaje y si se obtuvo por sus rasgos.
 * [variant]: versión del personaje que el modelo reconoció en la imagen, si hay una.
 */
class Evidence(val score: Float, val viaTraits: Boolean, val variant: Variant? = null)

enum class DuplicateKind { NONE, EXACT, SIMILAR }

/** Imagen que pasó el filtro con los ajustes actuales. */
class Candidate(
    val result: ImageResult,
    /** Indexado por [AnimeCharacter.ordinal]. */
    private val evidence: Array<Evidence>,
    val confidence: Confidence,
    val duplicate: DuplicateKind,
    val duplicateOf: String?,
) {
    val image: MediaImage get() = result.image
    val uri: Uri get() = result.image.uri
    fun evidence(character: AnimeCharacter): Evidence = evidence[character.ordinal]
    fun score(character: AnimeCharacter): Float = evidence[character.ordinal].score
}

data class ScanProgress(
    val phase: String,
    val done: Int,
    val total: Int,
    val etaSeconds: Long? = null,
    /** Imágenes por segundo (contando las descartadas por el filtro y las de memoria). */
    val perSecond: Float? = null,
    val analyzedByAi: Int = 0,
    val skippedByFilter: Int = 0,
)

data class ScanSummary(
    val scanned: Int,
    val fromMemory: Int,
    val errors: Int,
    val alreadyOrganized: Int,
    val seconds: Long,
    val cancelled: Boolean = false,
    val analyzedByAi: Int = 0,
    val skippedByFilter: Int = 0,
    val excludedByFolder: Int = 0,
)

/** Una carpeta del teléfono con imágenes. */
data class FolderInfo(val path: String, val count: Int) {
    val isCamera: Boolean get() = path.startsWith("DCIM/", ignoreCase = true)
    val displayName: String get() = path.trimEnd('/').ifEmpty { "(raíz)" }
}

/** Para poder deshacer un movimiento. */
class MovedImage(val uri: Uri, val originalPath: String, val originalName: String)

data class MoveReport(val moved: Int, val failed: Int, val undone: Boolean = false)

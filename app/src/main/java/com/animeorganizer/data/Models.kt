package com.animeorganizer.data

import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap

/** Personajes que la app sabe reconocer. `tag` es la etiqueta del modelo WD. */
enum class AnimeCharacter(val tag: String, val displayName: String, val shortName: String) {
    MIKU("hatsune_miku", "Hatsune Miku", "Miku"),
    TETO("kasane_teto", "Kasane Teto", "Teto"),
}

/** Una imagen tal como la informa MediaStore. */
data class MediaImage(
    val uri: Uri,
    val name: String,
    val relativePath: String,
    val mimeType: String,
    val sizeBytes: Long,
) {
    val isGif: Boolean get() = mimeType == "image/gif"
}

enum class DuplicateKind { NONE, EXACT, SIMILAR }

/** Imagen en la que se encontró al menos un personaje. */
class Candidate(
    val image: MediaImage,
    /** Puntuación por personaje, indexada por [AnimeCharacter.ordinal]. */
    private val scores: FloatArray,
    val thumbnail: ImageBitmap,
    val duplicate: DuplicateKind,
    /** Nombre del archivo del que esta imagen sería copia, si corresponde. */
    val duplicateOf: String?,
    val framesAnalyzed: Int,
) {
    fun score(character: AnimeCharacter): Float = scores[character.ordinal]
}

data class ScanProgress(val phase: String, val done: Int, val total: Int, val found: Int)

data class ScanSummary(
    val scanned: Int,
    val found: Int,
    val errors: Int,
    val alreadyOrganized: Int,
    val cancelled: Boolean = false,
)

data class MoveReport(val moved: Int, val failed: Int)

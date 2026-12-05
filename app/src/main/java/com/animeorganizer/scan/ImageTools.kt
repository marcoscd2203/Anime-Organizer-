package com.animeorganizer.scan

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Movie
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import java.security.MessageDigest
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object ImageTools {
    /** Los GIF más grandes que esto se analizan solo por su primer fotograma. */
    private const val MAX_GIF_BYTES = 40L * 1024 * 1024

    /** Decodifica una imagen reducida para que su lado mayor no supere [maxSide]. */
    fun decodeStill(resolver: ContentResolver, uri: Uri, maxSide: Int): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val w = info.size.width
            val h = info.size.height
            val f = min(1f, maxSide.toFloat() / max(w, h))
            if (f < 1f) {
                decoder.setTargetSize(max(1, (w * f).roundToInt()), max(1, (h * f).roundToInt()))
            }
        }

    /**
     * Extrae [count] fotogramas repartidos a lo largo de un GIF animado.
     * Devuelve una lista vacía si no se puede leer como animación.
     */
    @Suppress("DEPRECATION")
    fun decodeGifFrames(resolver: ContentResolver, uri: Uri, sizeBytes: Long, count: Int, maxSide: Int): List<Bitmap> {
        if (sizeBytes > MAX_GIF_BYTES) return emptyList()
        val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: return emptyList()
        val movie = Movie.decodeByteArray(bytes, 0, bytes.size) ?: return emptyList()
        val w = movie.width()
        val h = movie.height()
        if (w <= 0 || h <= 0) return emptyList()
        val duration = movie.duration()
        val scale = min(1f, maxSide.toFloat() / max(w, h))
        val bw = max(1, (w * scale).roundToInt())
        val bh = max(1, (h * scale).roundToInt())
        val n = if (duration <= 0) 1 else count.coerceAtLeast(1)
        return List(n) { i ->
            movie.setTime(if (n == 1) 0 else (duration.toLong() * i / n).toInt())
            Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888).also { frame ->
                val canvas = Canvas(frame)
                canvas.drawColor(Color.WHITE)
                canvas.scale(scale, scale)
                movie.draw(canvas, 0f, 0f)
            }
        }
    }

    /** Cuatro esquinas y centro, cada uno de 2/3 del tamaño: ayuda con grupos. */
    fun crops(source: Bitmap): List<Bitmap> {
        val w = source.width
        val h = source.height
        if (w < 8 || h < 8) return emptyList()
        val cw = w * 2 / 3
        val ch = h * 2 / 3
        val origins = listOf(0 to 0, w - cw to 0, 0 to h - ch, w - cw to h - ch, (w - cw) / 2 to (h - ch) / 2)
        return origins.map { (x, y) -> Bitmap.createBitmap(source, x, y, cw, ch) }
    }

    /**
     * Miniatura cuadrada (recorte central) para la vista previa. Usa RGB_565
     * (la mitad de memoria) porque puede haber miles de resultados en pantalla.
     */
    fun thumbnail(source: Bitmap, side: Int): Bitmap {
        val s = min(source.width, source.height)
        val x = (source.width - s) / 2
        val y = (source.height - s) / 2
        val out = Bitmap.createBitmap(side, side, Bitmap.Config.RGB_565)
        Canvas(out).apply {
            drawColor(Color.WHITE)
            drawBitmap(source, Rect(x, y, x + s, y + s), Rect(0, 0, side, side), Paint(Paint.FILTER_BITMAP_FLAG))
        }
        return out
    }

    /**
     * Huella perceptual (dHash de 64 bits): imágenes iguales aunque estén
     * redimensionadas o recomprimidas dan huellas casi idénticas.
     */
    fun dHash(source: Bitmap): Long {
        val small = Bitmap.createScaledBitmap(source, 9, 8, true)
        val px = IntArray(72)
        small.getPixels(px, 0, 9, 0, 0, 9, 8)
        if (small !== source) small.recycle()
        var hash = 0L
        var bit = 0
        for (y in 0 until 8) {
            for (x in 0 until 8) {
                if (luma(px[y * 9 + x]) > luma(px[y * 9 + x + 1])) hash = hash or (1L shl bit)
                bit++
            }
        }
        return hash
    }

    fun hammingDistance(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)

    private fun luma(p: Int) = (Color.red(p) * 299 + Color.green(p) * 587 + Color.blue(p) * 114) / 1000

    /** SHA-256 del archivo completo: detecta copias exactas. */
    fun sha256(resolver: ContentResolver, uri: Uri): String {
        val digest = MessageDigest.getInstance("SHA-256")
        resolver.openInputStream(uri)?.use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        } ?: error("No se pudo abrir $uri")
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

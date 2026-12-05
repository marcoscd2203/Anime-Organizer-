package com.animeorganizer.scan

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Movie
import android.net.Uri
import android.util.Size
import java.security.MessageDigest
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object ImageTools {
    /** Los GIF más grandes que esto se analizan solo por su primer fotograma. */
    private const val MAX_GIF_BYTES = 40L * 1024 * 1024

    /**
     * Carga rápida usando la miniatura que Android ya tiene guardada (no abre la
     * foto completa). Si no hay miniatura, decodifica la imagen reducida.
     */
    fun loadPreview(resolver: ContentResolver, uri: Uri, side: Int): Bitmap {
        val thumb = runCatching { resolver.loadThumbnail(uri, Size(side, side), null) }.getOrNull()
        // Algunas miniaturas del sistema son muy chicas: en ese caso se decodifica la imagen.
        if (thumb != null && (thumb.width >= side / 2 || thumb.height >= side / 2)) {
            return toSoftware(thumb)
        }
        thumb?.recycle()
        return decodeStill(resolver, uri, side)
    }

    /** Los bitmaps "de hardware" no permiten leer píxeles: se copian a memoria normal. */
    private fun toSoftware(bitmap: Bitmap): Bitmap {
        if (bitmap.config != Bitmap.Config.HARDWARE) return bitmap
        val copy = bitmap.copy(Bitmap.Config.ARGB_8888, false)
        bitmap.recycle()
        return copy
    }

    /** Proporción de píxeles de cada color que interesa, medida en una versión chica. */
    class ColorProfile(val aqua: Float, val red: Float, val grayscale: Boolean)

    /**
     * Filtro previo: ¿hay pelo turquesa/celeste (Miku, Snow Miku) o rojo/rosa
     * (Teto, Sakura Miku)? Tarda unos milisegundos, frente a ~1 s de la IA.
     */
    fun colorProfile(source: Bitmap): ColorProfile {
        val w = 96
        val h = max(1, source.height * w / max(1, source.width))
        val small = Bitmap.createScaledBitmap(source, w, h, false)
        val px = IntArray(w * h)
        small.getPixels(px, 0, w, 0, 0, w, h)
        if (small !== source) small.recycle()
        val hsv = FloatArray(3)
        var aqua = 0
        var red = 0
        var satSum = 0f
        for (p in px) {
            Color.colorToHSV(p, hsv)
            val hue = hsv[0]
            val sat = hsv[1]
            val v = hsv[2]
            satSum += sat
            if (sat < 0.22f || v < 0.2f) continue
            if (hue in 155f..215f) aqua++
            if ((hue >= 320f || hue <= 14f) && sat >= 0.3f) red++
        }
        val n = px.size.toFloat()
        return ColorProfile(aqua / n, red / n, grayscale = satSum / n < 0.07f)
    }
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

    /**
     * Recortes para encontrar personajes pequeños o en grupos.
     * 2: dos mitades superpuestas a lo largo del lado mayor. 5: cuatro esquinas y centro.
     */
    fun crops(source: Bitmap, count: Int): List<Bitmap> {
        val w = source.width
        val h = source.height
        if (w < 8 || h < 8 || count <= 0) return emptyList()
        if (count <= 2) {
            return if (w >= h) {
                val cw = w * 3 / 5
                listOf(Bitmap.createBitmap(source, 0, 0, cw, h), Bitmap.createBitmap(source, w - cw, 0, cw, h))
            } else {
                val ch = h * 3 / 5
                listOf(Bitmap.createBitmap(source, 0, 0, w, ch), Bitmap.createBitmap(source, 0, h - ch, w, ch))
            }
        }
        val cw = w * 2 / 3
        val ch = h * 2 / 3
        val origins = listOf(0 to 0, w - cw to 0, 0 to h - ch, w - cw to h - ch, (w - cw) / 2 to (h - ch) / 2)
        return origins.map { (x, y) -> Bitmap.createBitmap(source, x, y, cw, ch) }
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

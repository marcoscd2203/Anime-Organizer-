package com.animeorganizer.ml

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import com.animeorganizer.data.AnimeCharacter
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.max

/**
 * Reconocimiento multietiqueta con WD v1.4 ConvNext v2 (SmilingWolf) en ONNX Runtime.
 * Entrada: 1×448×448×3, BGR, valores 0–255, imagen centrada sobre fondo blanco.
 * Salida: probabilidad (0–1) de cada etiqueta de `selected_tags.csv`.
 */
class Tagger private constructor(
    private val env: OrtEnvironment,
    private val session: OrtSession,
    private val inputName: String,
    private val size: Int,
    /** Posición en la salida del modelo de cada etiqueta de [TrackedTags.all], o -1 si no existe. */
    private val outputIndex: IntArray,
) : Closeable {

    private val input: FloatBuffer = ByteBuffer
        .allocateDirect(size * size * 3 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
    private val pixels = IntArray(size * size)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

    /** Devuelve la probabilidad de cada etiqueta de [TrackedTags.all]. */
    @Synchronized
    fun score(source: Bitmap): FloatArray {
        val n = size
        val square = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        val scale = n.toFloat() / max(source.width, source.height)
        val w = source.width * scale
        val h = source.height * scale
        Canvas(square).apply {
            drawColor(Color.WHITE)
            drawBitmap(source, null, RectF((n - w) / 2, (n - h) / 2, (n + w) / 2, (n + h) / 2), paint)
        }
        square.getPixels(pixels, 0, n, 0, 0, n, n)
        square.recycle()

        input.clear()
        for (p in pixels) {
            input.put(Color.blue(p).toFloat())
            input.put(Color.green(p).toFloat())
            input.put(Color.red(p).toFloat())
        }
        input.rewind()

        OnnxTensor.createTensor(env, input, longArrayOf(1, n.toLong(), n.toLong(), 3)).use { tensor ->
            session.run(mapOf(inputName to tensor)).use { result ->
                @Suppress("UNCHECKED_CAST")
                val out = (result[0].value as Array<FloatArray>)[0]
                return FloatArray(outputIndex.size) { i -> outputIndex[i].let { if (it >= 0) out[it] else 0f } }
            }
        }
    }

    override fun close() {
        session.close()
    }

    companion object {
        private const val MODEL_ASSET = "model.onnx"
        private const val TAGS_ASSET = "selected_tags.csv"

        /** Carga el modelo incluido en la app. Lento la primera vez (copia ~400 MB). */
        fun load(context: Context): Tagger {
            val modelFile = ensureModelFile(context)
            val tags = readTags(context)
            AnimeCharacter.entries.forEach { character ->
                if (character.tag !in tags) throw IOException("El modelo no tiene la etiqueta ${character.tag}")
            }
            // Los rasgos que el modelo no conozca simplemente valen 0.
            val position = tags.withIndex().associate { it.value to it.index }
            val outputIndex = TrackedTags.all.map { position[it] ?: -1 }.toIntArray()

            val env = OrtEnvironment.getEnvironment()
            val session = OrtSession.SessionOptions().use { options ->
                options.setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(1, 4))
                options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                env.createSession(modelFile.absolutePath, options)
            }
            val inputName = session.inputNames.first()
            val shape = (session.inputInfo.getValue(inputName).info as TensorInfo).shape
            val size = shape.getOrNull(1)?.toInt()?.takeIf { it > 0 } ?: 448
            return Tagger(env, session, inputName, size, outputIndex)
        }

        private fun ensureModelFile(context: Context): File {
            val file = File(context.filesDir, MODEL_ASSET)
            val expected = try {
                context.assets.openFd(MODEL_ASSET).use { it.length }
            } catch (e: IOException) {
                -1L // El asset está comprimido; no se puede medir sin leerlo.
            }
            if (file.exists() && (expected < 0 || file.length() == expected)) return file

            val tmp = File(context.filesDir, "$MODEL_ASSET.tmp")
            try {
                context.assets.open(MODEL_ASSET).use { input ->
                    tmp.outputStream().use { output -> input.copyTo(output, 1 shl 16) }
                }
            } catch (e: IOException) {
                tmp.delete()
                throw IOException("No se encontró el modelo dentro de la app (${e.message})", e)
            }
            file.delete()
            if (!tmp.renameTo(file)) throw IOException("No se pudo guardar el modelo")
            return file
        }

        private fun readTags(context: Context): List<String> =
            context.assets.open(TAGS_ASSET).bufferedReader().useLines { lines ->
                // Formato: tag_id,name,category,count
                lines.drop(1).map { line ->
                    line.split(',', limit = 4).getOrElse(1) { "" }.trim('"')
                }.toList()
            }
    }
}

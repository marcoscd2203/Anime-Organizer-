package com.animeorganizer.ml

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import ai.onnxruntime.providers.NNAPIFlags
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.os.SystemClock
import com.animeorganizer.data.AnimeCharacter
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.EnumSet
import kotlin.math.abs
import kotlin.math.max

/** Motores de ejecución que se prueban para elegir el más rápido en cada celular. */
enum class Backend(val label: String) {
    CPU("Procesador"),
    XNNPACK("Procesador optimizado (XNNPACK)"),
    NNAPI("Acelerador de IA del celular (NNAPI)"),
}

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
    val backend: Backend,
    /** Tiempo medido por imagen al elegir el motor. */
    val msPerImage: Long,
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
        val out = run(session, env, inputName, source)
        return FloatArray(outputIndex.size) { i -> outputIndex[i].let { if (it >= 0) out[it] else 0f } }
    }

    private fun run(session: OrtSession, env: OrtEnvironment, inputName: String, source: Bitmap): FloatArray =
        infer(session, env, inputName, size, source, input, pixels, paint)

    override fun close() {
        session.close()
    }

    companion object {
        private const val MODEL_ASSET = "model.onnx"
        private const val TAGS_ASSET = "selected_tags.csv"
        private const val PREFS = "engine"

        /**
         * Carga el modelo incluido en la app. La primera vez (o si cambia el modelo
         * o el sistema) prueba los motores disponibles y se queda con el más rápido
         * que da los mismos resultados que el procesador.
         */
        fun load(context: Context, onStatus: (String) -> Unit = {}): Tagger {
            onStatus("Preparando el modelo…")
            val modelFile = ensureModelFile(context)
            val tags = readTags(context)
            AnimeCharacter.entries.forEach { character ->
                if (character.tag !in tags) throw IOException("El modelo no tiene la etiqueta ${character.tag}")
            }
            // Los rasgos que el modelo no conozca simplemente valen 0.
            val position = tags.withIndex().associate { it.value to it.index }
            val outputIndex = TrackedTags.all.map { position[it] ?: -1 }.toIntArray()
            val env = OrtEnvironment.getEnvironment()

            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val key = "${modelFile.length()}|${Build.FINGERPRINT}|2"
            val saved = prefs.getString("backend", null)
                ?.takeIf { prefs.getString("key", null) == key }
                ?.let { runCatching { Backend.valueOf(it) }.getOrNull() }

            if (saved != null) {
                val session = runCatching { createSession(env, modelFile, saved) }.getOrNull()
                if (session != null) {
                    return build(env, session, outputIndex, saved, prefs.getLong("ms", 0))
                }
            }

            // Prueba de motores con una imagen sintética colorida.
            val probe = probeImage()
            var reference: FloatArray? = null
            var best: Triple<Backend, OrtSession, Long>? = null
            for (backend in Backend.entries) {
                onStatus("Buscando el motor más rápido para tu celular: ${backend.label}…")
                val session = runCatching { createSession(env, modelFile, backend) }.getOrNull() ?: continue
                try {
                    val name = session.inputNames.first()
                    val size = inputSize(session, name)
                    val buf = ByteBuffer.allocateDirect(size * size * 12).order(ByteOrder.nativeOrder()).asFloatBuffer()
                    val px = IntArray(size * size)
                    val paint = Paint(Paint.FILTER_BITMAP_FLAG)
                    val first = infer(session, env, name, size, probe, buf, px, paint) // calentamiento
                    val t0 = SystemClock.elapsedRealtime()
                    repeat(2) { infer(session, env, name, size, probe, buf, px, paint) }
                    val ms = (SystemClock.elapsedRealtime() - t0) / 2

                    val ref = reference
                    val consistent = if (ref == null) {
                        reference = first
                        true
                    } else {
                        outputIndex.filter { it >= 0 }.all { abs(first[it] - ref[it]) < 0.05f }
                    }
                    if (consistent && (best == null || ms < best.third)) {
                        best?.second?.close()
                        best = Triple(backend, session, ms)
                    } else {
                        session.close()
                    }
                } catch (e: Throwable) {
                    session.close()
                }
            }
            probe.recycle()
            val chosen = best ?: throw IOException("Ningún motor pudo ejecutar el modelo")
            prefs.edit().putString("backend", chosen.first.name).putString("key", key)
                .putLong("ms", chosen.third).apply()
            return build(env, chosen.second, outputIndex, chosen.first, chosen.third)
        }

        private fun build(env: OrtEnvironment, session: OrtSession, outputIndex: IntArray, backend: Backend, ms: Long): Tagger {
            val name = session.inputNames.first()
            return Tagger(env, session, name, inputSize(session, name), outputIndex, backend, ms)
        }

        private fun inputSize(session: OrtSession, name: String): Int {
            val shape = (session.inputInfo.getValue(name).info as TensorInfo).shape
            return shape.getOrNull(1)?.toInt()?.takeIf { it > 0 } ?: 448
        }

        private fun createSession(env: OrtEnvironment, model: File, backend: Backend): OrtSession {
            val threads = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
            return OrtSession.SessionOptions().use { options ->
                options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                when (backend) {
                    Backend.CPU -> options.setIntraOpNumThreads(threads)
                    Backend.XNNPACK -> {
                        // XNNPACK usa su propio grupo de hilos.
                        options.setIntraOpNumThreads(1)
                        options.addConfigEntry("session.intra_op.allow_spinning", "0")
                        options.addXnnpack(mapOf("intra_op_num_threads" to threads.toString()))
                    }
                    Backend.NNAPI -> {
                        options.setIntraOpNumThreads(threads)
                        options.addNnapi(EnumSet.of(NNAPIFlags.USE_FP16))
                    }
                }
                env.createSession(model.absolutePath, options)
            }
        }

        /** Preprocesa e infiere. Devuelve la salida completa del modelo. */
        private fun infer(
            session: OrtSession,
            env: OrtEnvironment,
            inputName: String,
            n: Int,
            source: Bitmap,
            input: FloatBuffer,
            pixels: IntArray,
            paint: Paint,
        ): FloatArray {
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
                input.put((p and 0xFF).toFloat()) // azul
                input.put((p shr 8 and 0xFF).toFloat()) // verde
                input.put((p shr 16 and 0xFF).toFloat()) // rojo
            }
            input.rewind()

            OnnxTensor.createTensor(env, input, longArrayOf(1, n.toLong(), n.toLong(), 3)).use { tensor ->
                session.run(mapOf(inputName to tensor)).use { result ->
                    @Suppress("UNCHECKED_CAST")
                    return (result[0].value as Array<FloatArray>)[0]
                }
            }
        }

        /** Imagen de prueba con colores y formas variadas, para comparar motores. */
        private fun probeImage(): Bitmap {
            val bmp = Bitmap.createBitmap(448, 448, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            c.drawColor(Color.WHITE)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            val colors = intArrayOf(0xFF39C5BB.toInt(), 0xFFD7263D.toInt(), 0xFF202040.toInt(), 0xFFF5D0B5.toInt())
            for (i in 0 until 24) {
                paint.color = colors[i % colors.size]
                val x = (i * 97 % 448).toFloat()
                val y = (i * 53 % 448).toFloat()
                c.drawCircle(x, y, 20f + (i * 13 % 60), paint)
            }
            return bmp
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

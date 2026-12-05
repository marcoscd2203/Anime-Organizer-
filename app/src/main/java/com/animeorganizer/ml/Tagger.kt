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
 * Entrada: N×448×448×3, BGR, valores 0–255, imagen centrada sobre fondo blanco.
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
    /** Imágenes que se analizan juntas en una sola pasada del modelo. */
    val batch: Int,
    /** El modelo admite varias imágenes por pasada (si no, siempre de a una). */
    val supportsBatch: Boolean,
    /** Núcleos del procesador que usa la IA. */
    val threads: Int,
) : Closeable {
    /** Resolución con la que se analiza cada imagen. */
    val imageSize: Int get() = size


    private val input: FloatBuffer = ByteBuffer
        .allocateDirect(batch * size * size * 3 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
    private val pixels = IntArray(size * size)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

    /** Devuelve la probabilidad de cada etiqueta de [TrackedTags.all]. */
    fun score(source: Bitmap): FloatArray = scoreAll(listOf(source)).first()

    /** Analiza varias imágenes, de a [batch] por pasada del modelo. */
    @Synchronized
    fun scoreAll(sources: List<Bitmap>): List<FloatArray> {
        val out = ArrayList<FloatArray>(sources.size)
        for (chunk in sources.chunked(batch)) {
            for (raw in infer(session, env, inputName, size, chunk, input, pixels, paint)) {
                out += FloatArray(outputIndex.size) { i -> outputIndex[i].let { if (it >= 0) raw[it] else 0f } }
            }
        }
        return out
    }

    override fun close() {
        session.close()
    }

    companion object {
        private const val MODEL_ASSET = "model.onnx"
        private const val TAGS_ASSET = "selected_tags.csv"
        private const val PREFS = "engine"
        /** Nombre del tamaño de lote variable del modelo (ver scripts/quantize_model.py). */
        private const val BATCH_DIM = "batch"
        const val DEFAULT_SIZE = 448

        /**
         * Carga el modelo incluido en la app. La primera vez (o si cambia el modelo, el
         * sistema o las imágenes por vez) prueba los motores disponibles y se queda con
         * el más rápido que da los mismos resultados que el procesador.
         *
         * Con [maxBatch] = 1 el lote queda fijo en 1, como necesita el acelerador (NNAPI).
         * Si el modelo trae el lote fijo en 1, siempre se analiza de a una.
         */
        fun load(
            context: Context,
            maxBatch: Int,
            banned: Set<String> = emptySet(),
            /** Resolución del análisis (si el modelo admite tamaño variable). */
            imageSize: Int = DEFAULT_SIZE,
            onStatus: (String) -> Unit = {},
        ): Tagger {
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
            val wanted = maxBatch.coerceAtLeast(1)
            val candidates = Backend.entries.filter { it.name !in banned }
                .ifEmpty { listOf(Backend.CPU) }
            val threadOptions = Cpu.threadOptions()

            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val key = "${modelFile.length()}|${Build.FINGERPRINT}|5|$wanted|$imageSize|${banned.sorted()}"
            val saved = prefs.getString("backend", null)
                ?.takeIf { prefs.getString("key", null) == key }
                ?.let { runCatching { Backend.valueOf(it) }.getOrNull() }
                ?.takeIf { it in candidates }

            if (saved != null) {
                val threads = prefs.getInt("threads", threadOptions.first())
                val session = runCatching { createSession(env, modelFile, saved, wanted, threads, imageSize) }.getOrNull()
                if (session != null) {
                    return build(env, session, outputIndex, saved, prefs.getLong("ms", 0), wanted, prefs, threads, imageSize)
                }
            }

            // Prueba de motores y de cuántos núcleos usar, con una imagen sintética colorida.
            // En procesadores con pocos núcleos rápidos (p. ej. 2 rápidos + 6 lentos), usar
            // también los lentos hace que todo vaya al ritmo del más lento.
            val probe = probeImage()
            var reference: FloatArray? = null
            var best: Choice? = null
            for (backend in candidates) {
                val counts = if (backend == Backend.NNAPI) listOf(threadOptions.first()) else threadOptions
                for (threads in counts) {
                    onStatus("Buscando la forma más rápida para tu celular: ${backend.label}, $threads núcleos…")
                    val session = runCatching { createSession(env, modelFile, backend, wanted, threads, imageSize) }
                        .getOrNull() ?: continue
                    try {
                        val name = session.inputNames.first()
                        if (backend != Backend.NNAPI) {
                            val dim = (session.inputInfo.getValue(name).info as TensorInfo).shape.firstOrNull() ?: 1L
                            prefs.edit().putBoolean("supportsBatch", dim <= 0).apply()
                        }
                        val size = inputSize(session, name, imageSize)
                        val n = effectiveBatch(session, name, wanted)
                        val timed = List(minOf(n, 4)) { probe }
                        val buf = ByteBuffer.allocateDirect(timed.size * size * size * 12)
                            .order(ByteOrder.nativeOrder()).asFloatBuffer()
                        val px = IntArray(size * size)
                        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
                        val first = infer(session, env, name, size, listOf(probe), buf, px, paint).first() // calentamiento
                        val t0 = SystemClock.elapsedRealtime()
                        infer(session, env, name, size, timed, buf, px, paint)
                        val ms = (SystemClock.elapsedRealtime() - t0) / timed.size

                        val ref = reference
                        val consistent = if (ref == null) {
                            reference = first
                            true
                        } else {
                            outputIndex.filter { it >= 0 }.all { abs(first[it] - ref[it]) < 0.05f }
                        }
                        if (consistent && (best == null || ms < best.ms)) {
                            best?.session?.close()
                            best = Choice(backend, session, ms, threads)
                        } else {
                            session.close()
                        }
                    } catch (e: Throwable) {
                        session.close()
                    }
                }
            }
            probe.recycle()
            val chosen = best ?: throw IOException("Ningún motor pudo ejecutar el modelo")
            prefs.edit().putString("backend", chosen.backend.name).putString("key", key)
                .putLong("ms", chosen.ms).putInt("threads", chosen.threads).apply()
            return build(env, chosen.session, outputIndex, chosen.backend, chosen.ms, wanted, prefs, chosen.threads, imageSize)
        }

        private class Choice(val backend: Backend, val session: OrtSession, val ms: Long, val threads: Int)

        private fun build(
            env: OrtEnvironment, session: OrtSession, outputIndex: IntArray, backend: Backend, ms: Long, wanted: Int,
            prefs: android.content.SharedPreferences, threads: Int, imageSize: Int,
        ): Tagger {
            val name = session.inputNames.first()
            val first = (session.inputInfo.getValue(name).info as TensorInfo).shape.firstOrNull() ?: 1L
            return Tagger(
                env, session, name, inputSize(session, name, imageSize), outputIndex, backend, ms,
                effectiveBatch(session, name, wanted),
                // Con el acelerador el lote queda fijo y no se puede saber: se usa lo visto antes.
                supportsBatch = if (backend == Backend.NNAPI && first == 1L) {
                    prefs.getBoolean("supportsBatch", false)
                } else {
                    (first <= 0).also { prefs.edit().putBoolean("supportsBatch", it).apply() }
                },
                threads = threads,
            )
        }

        /** Tamaño fijo del modelo, o el pedido si el modelo admite cualquiera. */
        private fun inputSize(session: OrtSession, name: String, wanted: Int): Int {
            val shape = (session.inputInfo.getValue(name).info as TensorInfo).shape
            return shape.getOrNull(1)?.toInt()?.takeIf { it > 0 } ?: wanted
        }

        /** Un modelo con lote fijo en 1 (versiones viejas) solo admite de a una imagen. */
        private fun effectiveBatch(session: OrtSession, name: String, wanted: Int): Int {
            val first = (session.inputInfo.getValue(name).info as TensorInfo).shape.firstOrNull() ?: 1L
            return if (first > 0) first.toInt().coerceAtMost(wanted) else wanted
        }

        private fun createSession(
            env: OrtEnvironment, model: File, backend: Backend, batch: Int, threads: Int, size: Int,
        ): OrtSession {
            return OrtSession.SessionOptions().use { options ->
                options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                // El acelerador necesita tamaños fijos: de a una imagen y resolución elegida.
                if (backend == Backend.NNAPI) {
                    if (batch == 1) runCatching { options.setSymbolicDimensionValue(BATCH_DIM, 1L) }
                    runCatching { options.setSymbolicDimensionValue("height", size.toLong()) }
                    runCatching { options.setSymbolicDimensionValue("width", size.toLong()) }
                }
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

        /**
         * Preprocesa e infiere un lote. Devuelve la salida completa del modelo por imagen.
         * [input] debe tener lugar para todas las imágenes de [sources].
         */
        private fun infer(
            session: OrtSession,
            env: OrtEnvironment,
            inputName: String,
            n: Int,
            sources: List<Bitmap>,
            input: FloatBuffer,
            pixels: IntArray,
            paint: Paint,
        ): List<FloatArray> {
            input.clear()
            val square = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
            try {
                val canvas = Canvas(square)
                for (source in sources) {
                    val scale = n.toFloat() / max(source.width, source.height)
                    val w = source.width * scale
                    val h = source.height * scale
                    canvas.drawColor(Color.WHITE)
                    canvas.drawBitmap(source, null, RectF((n - w) / 2, (n - h) / 2, (n + w) / 2, (n + h) / 2), paint)
                    square.getPixels(pixels, 0, n, 0, 0, n, n)
                    for (p in pixels) {
                        input.put((p and 0xFF).toFloat()) // azul
                        input.put((p shr 8 and 0xFF).toFloat()) // verde
                        input.put((p shr 16 and 0xFF).toFloat()) // rojo
                    }
                }
            } finally {
                square.recycle()
            }
            input.flip()

            val shape = longArrayOf(sources.size.toLong(), n.toLong(), n.toLong(), 3)
            OnnxTensor.createTensor(env, input, shape).use { tensor ->
                session.run(mapOf(inputName to tensor)).use { result ->
                    @Suppress("UNCHECKED_CAST")
                    return (result[0].value as Array<FloatArray>).toList()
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

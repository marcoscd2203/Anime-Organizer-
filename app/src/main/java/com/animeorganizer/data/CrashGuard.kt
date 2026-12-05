package com.animeorganizer.data

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/**
 * Detecta si una búsqueda terminó porque la app se cerró sola (falta de memoria,
 * error del motor de IA o de una imagen dañada) y prepara la recuperación:
 *  - Se retoma sola la búsqueda (lo analizado ya está en la memoria de escaneo).
 *  - Se analizan menos imágenes por vez y, si falló el acelerador, se usa el procesador.
 *  - Las imágenes que se estaban procesando se revisan de a una al final; si una sola
 *    vuelve a cerrar la app, se marca como dañada y no se toca más.
 */
class CrashGuard(private val context: Context) {

    /** Qué pasó en la búsqueda anterior. */
    data class Interruption(
        val reason: String,
        /** Falta de memoria: conviene analizar menos imágenes por vez. */
        val lowMemory: Boolean,
        /** Error en código nativo (motor de IA o decodificador). */
        val nativeCrash: Boolean,
        val details: String,
    )

    private val prefs = context.getSharedPreferences("guard", Context.MODE_PRIVATE)
    private val inflightFile = File(context.filesDir, "inflight.txt")
    private val crashFile = File(context.filesDir, "last_crash.txt")
    private val inflight = LinkedHashSet<String>()
    private var solo = false

    /** Imágenes en proceso cuando se cerró la app: se revisan de a una al final. */
    var suspects: Set<String> = emptySet()
        private set

    /** Imagen que cerró la app estando sola: se marca como dañada. */
    var broken: String? = null
        private set

    /** Lee (una sola vez, al abrir la app) el estado de la búsqueda anterior. */
    fun check(): Interruption? {
        val wasScanning = prefs.getBoolean("scanning", false)
        val lines = runCatching { inflightFile.readLines() }.getOrDefault(emptyList())
        inflightFile.delete()
        val javaCrash = runCatching { crashFile.readText() }.getOrNull()
        crashFile.delete()
        if (!wasScanning) return null

        val keys = lines.drop(1).filter { it.isNotBlank() }
        if (lines.firstOrNull() == "solo" && keys.size == 1) broken = keys.first()
        else suspects = keys.toSet()

        val exit = runCatching {
            val am = context.getSystemService(ActivityManager::class.java)
            am.getHistoricalProcessExitReasons(context.packageName, 0, 1).firstOrNull()
                ?.takeIf { it.timestamp >= prefs.getLong("started", 0) }
        }.getOrNull()

        val oom = javaCrash?.contains("OutOfMemoryError") == true
        val (reason, lowMemory, native) = when (exit?.reason) {
            ApplicationExitInfo.REASON_LOW_MEMORY -> Triple("el celular se quedó sin memoria", true, false)
            ApplicationExitInfo.REASON_CRASH_NATIVE -> Triple("falló el motor de IA o una imagen dañada", true, true)
            ApplicationExitInfo.REASON_CRASH ->
                if (oom) Triple("falta de memoria", true, false) else Triple("un error de la app", false, false)
            ApplicationExitInfo.REASON_ANR -> Triple("la app dejó de responder", false, false)
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> Triple("Android la frenó por usar muchos recursos", true, false)
            ApplicationExitInfo.REASON_SIGNALED, ApplicationExitInfo.REASON_OTHER ->
                Triple("Android cerró la app (ahorro de batería o memoria)", true, false)
            ApplicationExitInfo.REASON_USER_REQUESTED, ApplicationExitInfo.REASON_USER_STOPPED ->
                Triple("se forzó el cierre de la app", false, false)
            else -> Triple("motivo desconocido", true, false)
        }
        val details = buildString {
            exit?.let { append("Android: motivo ${it.reason}, ${it.description ?: "sin descripción"}") }
            javaCrash?.let { append("\n").append(it.lineSequence().take(6).joinToString("\n")) }
        }.trim()
        return Interruption(reason, lowMemory, native, details)
    }

    /** Veces seguidas que la búsqueda se cortó sin terminar. */
    val consecutiveFailures: Int get() = prefs.getInt("failures", 0)

    fun scanStarted() {
        prefs.edit().putBoolean("scanning", true).putLong("started", System.currentTimeMillis()).commit()
    }

    /** La búsqueda terminó o se canceló normalmente. */
    fun scanEnded() {
        prefs.edit().putBoolean("scanning", false).putInt("failures", 0).commit()
        synchronized(inflight) { inflight.clear() }
        inflightFile.delete()
        suspects = emptySet()
        broken = null
    }

    fun recordFailure() {
        prefs.edit().putInt("failures", consecutiveFailures + 1).commit()
    }

    /** Límite de imágenes por vez tras quedarse sin memoria (0 = sin límite). */
    var batchCap: Int
        get() = prefs.getInt("batchCap", 0)
        set(value) { prefs.edit().putInt("batchCap", value).commit() }

    /** Motores de IA que cerraron la app: no se vuelven a usar. */
    var bannedBackends: Set<String>
        get() = prefs.getStringSet("banned", emptySet()) ?: emptySet()
        set(value) { prefs.edit().putStringSet("banned", value).commit() }

    fun begin(keys: Collection<String>, alone: Boolean = false) = synchronized(inflight) {
        inflight.addAll(keys)
        solo = alone
        write()
    }

    fun end(keys: Collection<String>) = synchronized(inflight) {
        inflight.removeAll(keys.toSet())
        write()
    }

    private fun write() {
        // Escritura directa (sin esperar al disco): basta para sobrevivir al cierre del proceso.
        runCatching {
            inflightFile.writeText((if (solo) "solo" else "multi") + "\n" + inflight.joinToString("\n"))
        }
    }

    companion object {
        /** Guarda los errores de Kotlin/Java para mostrarlos al volver a abrir la app. */
        fun installCrashLogger(context: Context) {
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            val file = File(context.filesDir, "last_crash.txt")
            Thread.setDefaultUncaughtExceptionHandler { thread, error ->
                runCatching {
                    val text = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
                    file.writeText(text.take(4000))
                }
                previous?.uncaughtException(thread, error)
            }
        }
    }
}

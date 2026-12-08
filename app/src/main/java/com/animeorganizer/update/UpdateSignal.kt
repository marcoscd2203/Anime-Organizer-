package com.animeorganizer.update

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext

/**
 * Aviso instantáneo de versión nueva. Al publicar una Release, el CI manda la versión al
 * canal de ntfy.sh ([TOPIC]); mientras la app está a la vista queda escuchando ese canal y,
 * si la versión es más nueva que la instalada, revisa GitHub en el momento en lugar de
 * esperar la revisión periódica. Lo que se instala sigue saliendo solo de GitHub y con la
 * firma comprobada: el aviso únicamente adelanta la revisión.
 *
 * Al conectarse pide los avisos de las últimas 12 horas, así que una versión publicada con
 * la app cerrada se detecta apenas se abre.
 */
object UpdateSignal {
    private const val TOPIC = "anime-organizer-releases-k7q2m9x4"
    private const val URL_STREAM = "https://ntfy.sh/$TOPIC/json?since=12h"
    private val VERSION = Regex("""\d+(\.\d+)+""")

    /** Versiones que ya dispararon una revisión en esta sesión. */
    private val handled = HashSet<String>()

    /** Escucha hasta que se cancela (la app deja de estar a la vista). */
    suspend fun listen(updater: Updater) = withContext(Dispatchers.IO) {
        var wait = 5_000L
        while (true) {
            coroutineContext.ensureActive()
            val connected = runCatching { stream(updater) }.isSuccess
            // La conexión se corta cada tanto: reconecta rápido si venía bien y espaciado si no hay red.
            wait = if (connected) 5_000L else (wait * 2).coerceAtMost(5 * 60_000L)
            delay(wait)
        }
    }

    private suspend fun stream(updater: Updater) {
        val conn = (URL(URL_STREAM).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            // ntfy manda un "keepalive" cada 45 s: si pasa más tiempo, la conexión murió.
            readTimeout = 90_000
            setRequestProperty("User-Agent", "AnimeOrganizer/${updater.currentVersion}")
        }
        try {
            conn.inputStream.bufferedReader().use { reader ->
                while (true) {
                    coroutineContext.ensureActive()
                    val line = reader.readLine() ?: break
                    onLine(line, updater)
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun onLine(line: String, updater: Updater) {
        val event = runCatching { JSONObject(line) }.getOrNull() ?: return
        if (event.optString("event") != "message") return
        val version = event.optString("message").trim()
        if (!VERSION.matches(version)) return
        if (Updater.compareVersions(version, updater.currentVersion) <= 0) return
        synchronized(handled) { if (!handled.add(version)) return }
        Log.i("UpdateSignal", "Aviso de versión $version: revisando ahora")
        updater.checkSoon()
    }
}

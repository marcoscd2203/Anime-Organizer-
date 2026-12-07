package com.animeorganizer.search

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Lo que el buscador consulta por internet:
 * - Danbooru (la misma base de etiquetas con la que se entrenó el modelo): qué es un nombre
 *   (personaje, serie o rasgo) y cómo es un personaje (sus etiquetas más frecuentes).
 * - MyMemory: traducción del español al inglés de lo que no está en el diccionario.
 *
 * Solo se envía el texto buscado, nunca imágenes ni datos del teléfono. Las respuestas se
 * guardan: la misma búsqueda después funciona sin conexión.
 */
internal class OnlineLookup(context: Context) {
    private val prefs = context.getSharedPreferences("search_cache", Context.MODE_PRIVATE)
    private val userAgent = "AnimeOrganizer/" + runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }.getOrNull().orEmpty().ifEmpty { "1" }

    /** Una sugerencia del autocompletado de Danbooru. */
    class Hit(
        val type: String,
        val name: String,
        /** 0 rasgo, 1 artista, 3 serie, 4 personaje, 5 meta. */
        val category: Int,
        val postCount: Int,
        /** Si es un alias: lo que se escribió (la etiqueta real es [name]). */
        val antecedent: String?,
        val words: List<String>,
    )

    class Related(val name: String, val cosine: Float, val frequency: Float)

    /** null = sin conexión o error (distinto de "no hay resultados"). */
    suspend fun autocomplete(query: String): List<Hit>? {
        val q = query.trim().lowercase().replace(' ', '_')
        if (q.isEmpty()) return emptyList()
        val json = cached("a:$q") {
            get("$DANBOORU/autocomplete.json?search%5Bquery%5D=${enc(q)}&search%5Btype%5D=tag_query&version=1&limit=12")
        } ?: return null
        return runCatching {
            val arr = JSONArray(json)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val name = o.optString("value").ifEmpty { return@mapNotNull null }
                val words = o.optJSONObject("tag")?.optJSONArray("words")
                Hit(
                    type = o.optString("type"),
                    name = name,
                    category = o.optInt("category", -1),
                    postCount = o.optInt("post_count", 0),
                    antecedent = o.optString("antecedent").takeIf { it.isNotEmpty() && it != "null" },
                    words = words?.let { w -> (0 until w.length()).map { w.optString(it) } } ?: name.split('_'),
                )
            }
        }.getOrNull()
    }

    /**
     * Etiquetas que más acompañan a [tag] en Danbooru. Con [category] "general" describe a un
     * personaje (pelo, ojos, ropa); con "character" da los personajes de una serie.
     */
    suspend fun related(tag: String, category: String): List<Related>? {
        val json = cached("r:$category:$tag") {
            get("$DANBOORU/related_tag.json?search%5Bquery%5D=${enc(tag)}&search%5Bcategory%5D=$category&limit=40")
        } ?: return null
        return runCatching {
            val arr = JSONObject(json).optJSONArray("related_tags") ?: JSONArray()
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val name = o.optJSONObject("tag")?.optString("name").orEmpty()
                if (name.isEmpty() || name == tag) return@mapNotNull null
                Related(name, o.optDouble("cosine_similarity", 0.0).toFloat(), o.optDouble("frequency", 0.0).toFloat())
            }
        }.getOrNull()
    }

    /** Traduce del español al inglés. null si no hay conexión o el servicio no responde. */
    suspend fun translate(text: String): String? {
        val t = text.trim().lowercase()
        if (t.isEmpty()) return null
        val json = cached("t:$t") {
            get("$MYMEMORY?q=${enc(t)}&langpair=es%7Cen")?.takeIf { body ->
                runCatching { JSONObject(body).optInt("responseStatus") == 200 }.getOrDefault(false)
            }
        } ?: return null
        return runCatching {
            JSONObject(json).getJSONObject("responseData").getString("translatedText")
        }.getOrNull()?.takeIf { it.isNotBlank() && !it.contains("MYMEMORY", ignoreCase = true) }
    }

    private suspend fun cached(key: String, fetch: () -> String?): String? {
        prefs.getString(key, null)?.let { return it }
        val body = withContext(Dispatchers.IO) { runCatching(fetch).getOrNull() } ?: return null
        val editor = prefs.edit()
        if (prefs.all.size > MAX_CACHE) editor.clear()
        editor.putString(key, body).apply()
        return body
    }

    private fun get(url: String): String? {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            setRequestProperty("User-Agent", userAgent)
            setRequestProperty("Accept", "application/json")
        }
        return try {
            if (conn.responseCode != 200) null else conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private companion object {
        const val DANBOORU = "https://danbooru.donmai.us"
        const val MYMEMORY = "https://api.mymemory.translated.net/get"
        const val TIMEOUT_MS = 6000
        const val MAX_CACHE = 600
    }
}

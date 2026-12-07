package com.animeorganizer.cloud

import android.content.Context
import com.animeorganizer.data.MediaImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Sube imágenes directo a Google Drive, Google Fotos u OneDrive, a una carpeta (o álbum) con
 * el nombre de la búsqueda dentro de "Anime Organizer".
 */
class CloudUploader(context: Context) {
    private val resolver = context.contentResolver

    class Result(val uploaded: Int, val failed: Int, val error: String?)

    /**
     * @param token permiso vigente (se pide de nuevo si el servidor dice que venció).
     */
    suspend fun upload(
        dest: CloudDest,
        images: List<MediaImage>,
        folder: String,
        token: suspend () -> String?,
        onProgress: (Int) -> Unit,
    ): Result = withContext(Dispatchers.IO) {
        var access = token() ?: return@withContext Result(0, images.size, "No se pudo iniciar sesión.")
        var uploaded = 0
        var failed = 0
        var lastError: String? = null
        val target = runCatching {
            when (dest) {
                CloudDest.DRIVE -> driveFolder(access, folder)
                CloudDest.PHOTOS -> photosAlbum(access, folder)
                CloudDest.ONEDRIVE -> folder
            }
        }.getOrElse {
            return@withContext Result(0, images.size, it.message)
        }
        val photosBatch = ArrayList<Pair<String, String>>() // token de subida, nombre
        fun flushPhotos() {
            if (photosBatch.isEmpty()) return
            val ok = runCatching { photosCreate(access, target, photosBatch) }
            ok.onSuccess { n ->
                uploaded += n
                failed += photosBatch.size - n
            }.onFailure {
                failed += photosBatch.size
                lastError = it.message
            }
            photosBatch.clear()
        }
        for ((i, image) in images.withIndex()) {
            ensureActive()
            var tries = 0
            while (true) {
                try {
                    when (dest) {
                        CloudDest.DRIVE -> driveUpload(access, target, image)
                        CloudDest.ONEDRIVE -> oneDriveUpload(access, target, image)
                        CloudDest.PHOTOS -> photosBatch += photosUpload(access, image) to image.name
                    }
                    if (dest != CloudDest.PHOTOS) uploaded++
                    break
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Unauthorized) {
                    // Venció el permiso: se renueva una vez.
                    if (tries++ > 0) {
                        failed++
                        lastError = "Permiso vencido."
                        break
                    }
                    access = token() ?: return@withContext Result(uploaded, images.size - uploaded, "Hay que volver a iniciar sesión.")
                } catch (e: Throwable) {
                    // Un corte de red se reintenta; un archivo dañado se saltea.
                    if (e is IOException && tries++ < 2) continue
                    failed++
                    lastError = e.message
                    break
                }
            }
            if (photosBatch.size >= PHOTOS_BATCH) flushPhotos()
            onProgress(i + 1)
        }
        flushPhotos()
        Result(uploaded, failed, lastError)
    }

    // ---------- Google Drive ----------

    private fun driveFolder(token: String, name: String): String {
        val root = driveFind(token, ROOT_NAME, "root") ?: driveCreateFolder(token, ROOT_NAME, "root")
        return driveFind(token, name, root) ?: driveCreateFolder(token, name, root)
    }

    private fun driveFind(token: String, name: String, parent: String): String? {
        val q = "name = '${name.replace("\\", "\\\\").replace("'", "\\'")}' and mimeType = '$FOLDER' and '$parent' in parents and trashed = false"
        val json = request("GET", "https://www.googleapis.com/drive/v3/files?q=${enc(q)}&fields=files(id)&spaces=drive", token)
        return json.optJSONArray("files")?.optJSONObject(0)?.optString("id")?.ifEmpty { null }
    }

    private fun driveCreateFolder(token: String, name: String, parent: String): String =
        request(
            "POST", "https://www.googleapis.com/drive/v3/files?fields=id", token,
            JSONObject().put("name", name).put("mimeType", FOLDER).put("parents", JSONArray().put(parent)),
        ).getString("id")

    private fun driveUpload(token: String, folder: String, image: MediaImage) {
        // Subida reanudable: sirve para cualquier tamaño.
        val start = open("POST", "https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable", token).apply {
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("X-Upload-Content-Type", image.mimeType)
            doOutput = true
        }
        val location = try {
            start.outputStream.use {
                it.write(JSONObject().put("name", image.name).put("parents", JSONArray().put(folder)).toString().toByteArray())
            }
            check(start)
            start.getHeaderField("Location") ?: throw IOException("Drive no dio dónde subir")
        } finally {
            start.disconnect()
        }
        sendFile(open("PUT", location, token), image)
    }

    // ---------- Google Fotos ----------

    private fun photosAlbum(token: String, name: String): String =
        request(
            "POST", "https://photoslibrary.googleapis.com/v1/albums", token,
            JSONObject().put("album", JSONObject().put("title", "$ROOT_NAME - $name")),
        ).getString("id")

    private fun photosUpload(token: String, image: MediaImage): String {
        val conn = open("POST", "https://photoslibrary.googleapis.com/v1/uploads", token).apply {
            setRequestProperty("X-Goog-Upload-Content-Type", image.mimeType)
            setRequestProperty("X-Goog-Upload-Protocol", "raw")
        }
        return sendFile(conn, image, "application/octet-stream").trim()
    }

    /** Devuelve cuántas quedaron en Fotos. */
    private fun photosCreate(token: String, album: String, items: List<Pair<String, String>>): Int {
        val list = JSONArray()
        for ((upload, name) in items) {
            list.put(JSONObject().put("simpleMediaItem", JSONObject().put("uploadToken", upload).put("fileName", name)))
        }
        val json = request(
            "POST", "https://photoslibrary.googleapis.com/v1/mediaItems:batchCreate", token,
            JSONObject().put("albumId", album).put("newMediaItems", list),
        )
        val results = json.optJSONArray("newMediaItemResults") ?: return 0
        return (0 until results.length()).count { results.getJSONObject(it).has("mediaItem") }
    }

    // ---------- OneDrive ----------

    private fun oneDriveUpload(token: String, folder: String, image: MediaImage) {
        val path = listOf(ROOT_NAME, folder, image.name).joinToString("/") { enc(it).replace("+", "%20") }
        val session = request(
            "POST", "https://graph.microsoft.com/v1.0/me/drive/root:/$path:/createUploadSession", token,
            JSONObject().put("item", JSONObject().put("@microsoft.graph.conflictBehavior", "rename")),
        ).getString("uploadUrl")
        // De a partes (múltiplos de 320 KB), como pide OneDrive.
        val size = image.sizeBytes
        val input = resolver.openInputStream(image.uri) ?: throw IOException("No se pudo leer ${image.name}")
        input.use { stream ->
            val buffer = ByteArray(CHUNK)
            var offset = 0L
            while (offset < size) {
                var n = 0
                while (n < CHUNK) {
                    val r = stream.read(buffer, n, CHUNK - n)
                    if (r < 0) break
                    n += r
                }
                if (n == 0) throw IOException("${image.name} terminó antes de lo esperado")
                val conn = (URL(session).openConnection() as HttpURLConnection).apply {
                    requestMethod = "PUT"
                    doOutput = true
                    connectTimeout = 20_000
                    readTimeout = 60_000
                    setFixedLengthStreamingMode(n)
                    setRequestProperty("Content-Range", "bytes $offset-${offset + n - 1}/$size")
                }
                try {
                    conn.outputStream.use { it.write(buffer, 0, n) }
                    check(conn)
                } finally {
                    conn.disconnect()
                }
                offset += n
            }
        }
    }

    // ---------- HTTP ----------

    private class Unauthorized : IOException("401")

    private fun open(method: String, url: String, token: String) =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 20_000
            readTimeout = 60_000
            setRequestProperty("Authorization", "Bearer $token")
        }

    private fun check(conn: HttpURLConnection): String {
        val code = conn.responseCode
        val text = (if (code < 400) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
        if (code == 401) throw Unauthorized()
        if (code >= 500 || code == 429) throw IOException("El servidor respondió $code")
        if (code >= 400) {
            val msg = runCatching { JSONObject(text).getJSONObject("error").optString("message") }.getOrNull()
            throw IllegalStateException("Error $code" + (msg?.let { ": $it" } ?: ""))
        }
        return text
    }

    private fun request(method: String, url: String, token: String, body: JSONObject? = null): JSONObject {
        val conn = open(method, url, token)
        try {
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                conn.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            return JSONObject(check(conn).ifBlank { "{}" })
        } finally {
            conn.disconnect()
        }
    }

    private fun sendFile(conn: HttpURLConnection, image: MediaImage, type: String = image.mimeType): String {
        try {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", type)
            if (image.sizeBytes > 0) conn.setFixedLengthStreamingMode(image.sizeBytes) else conn.setChunkedStreamingMode(64 * 1024)
            val input = resolver.openInputStream(image.uri) ?: throw IOException("No se pudo leer ${image.name}")
            input.use { src -> conn.outputStream.use { src.copyTo(it, 64 * 1024) } }
            return check(conn)
        } finally {
            conn.disconnect()
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private companion object {
        const val ROOT_NAME = "Anime Organizer"
        const val FOLDER = "application/vnd.google-apps.folder"
        const val PHOTOS_BATCH = 50
        const val CHUNK = 320 * 1024 * 10
    }
}

package com.animeorganizer.update

import android.app.ActivityManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.FileProvider
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.animeorganizer.MainActivity
import com.animeorganizer.R
import com.animeorganizer.ScanService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

/** Estado de las actualizaciones, para mostrar en Ajustes. */
data class UpdateState(
    val auto: Boolean = true,
    val wifiOnly: Boolean = true,
    val busy: Boolean = false,
    /** 0–1 mientras se descarga. */
    val progress: Float? = null,
    val status: String = "",
    val lastCheck: Long = 0,
    /** Hay una descarga en curso o en pausa (se puede cancelar). */
    val downloading: Boolean = false,
    /** Versión ya descargada y verificada, lista para abrir el instalador. */
    val ready: String? = null,
    /** Versión publicada más nueva que la instalada (para el indicador de la interfaz). */
    val available: String? = null,
)

/**
 * Actualizaciones automáticas desde GitHub Releases:
 *  - Consulta la última versión principal (las que publica GitHub con la firma fija).
 *  - Descarga la APK (por defecto solo con Wi-Fi) y comprueba que esté firmada con la
 *    misma clave que la app instalada; si no, no la instala.
 *  - La instala con el instalador normal de Android (la pantalla de "¿Querés actualizar
 *    esta app?"): se abre sola si la app está a la vista y siempre queda una notificación
 *    y un botón "Instalar" en Ajustes. Antes usaba PackageInstaller en sesión, que en varios
 *    teléfonos fallaba o se cortaba sin mostrar nada.
 *  - Nunca instala en medio de una búsqueda: espera a que termine.
 */
class Updater(private val context: Context) {
    private val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)

    // Antes que el estado: se usa para saber si la versión anunciada ya está instalada.
    val currentVersion: String =
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?"

    private val _state = MutableStateFlow(
        UpdateState(
            auto = prefs.getBoolean("auto", true),
            wifiOnly = prefs.getBoolean("wifiOnly", true),
            status = prefs.getString("status", null) ?: "",
            lastCheck = prefs.getLong("lastCheck", 0),
            ready = prefs.getString("verified", null),
            available = prefs.getString("available", null)?.takeIf { compareVersions(it, currentVersion) > 0 },
        ),
    )
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private val downloads get() = context.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS)
        ?: throw IOException("no hay almacenamiento para descargar")

    private fun apkFor(version: String) = File(downloads, "AnimeOrganizer-$version.apk")

    private val downloadManager get() = context.getSystemService(android.app.DownloadManager::class.java)

    /** Programa la revisión periódica (o la cancela si se desactivó). */
    fun schedule() {
        val wm = WorkManager.getInstance(context)
        if (!_state.value.auto) {
            wm.cancelUniqueWork(PERIODIC)
            return
        }
        val request = PeriodicWorkRequestBuilder<UpdateWorker>(CHECK_MINUTES, TimeUnit.MINUTES)
            .setConstraints(constraints())
            .build()
        wm.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    /** Revisar ahora (botón de Ajustes). */
    fun checkNow() {
        val request = OneTimeWorkRequestBuilder<UpdateWorker>()
            .setInputData(androidx.work.workDataOf(UpdateWorker.MANUAL to true))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(ONCE, ExistingWorkPolicy.KEEP, request)
    }

    /**
     * Revisar ya porque llegó el aviso de versión nueva ([UpdateSignal]). Respeta las mismas
     * opciones que la revisión periódica (actualización automática y "Solo con Wi-Fi").
     */
    fun checkSoon() {
        val request = OneTimeWorkRequestBuilder<UpdateWorker>()
            .setConstraints(constraints())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(SIGNAL, ExistingWorkPolicy.KEEP, request)
    }

    // La consulta a GitHub es chica: se hace con cualquier conexión para que el indicador de versión
    // nueva esté al día. La descarga grande sigue respetando "Solo con Wi-Fi".
    private fun constraints() = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .setRequiresStorageNotLow(true)
        .build()

    fun setAuto(on: Boolean) {
        prefs.edit().putBoolean("auto", on).apply()
        _state.update { it.copy(auto = on) }
        schedule()
    }

    fun setWifiOnly(on: Boolean) {
        prefs.edit().putBoolean("wifiOnly", on).apply()
        _state.update { it.copy(wifiOnly = on) }
        schedule()
    }

    /** Android exige permitir "instalar apps desconocidas" para que la app se actualice. */
    fun canInstall(): Boolean = context.packageManager.canRequestPackageInstalls()

    /** Recuerda la versión nueva publicada (o que no hay ninguna) para el indicador. */
    private fun available(version: String?) {
        prefs.edit().putString("available", version).apply()
        _state.update { it.copy(available = version) }
    }

    private fun status(text: String) {
        prefs.edit().putString("status", text).apply()
        _state.update { it.copy(status = text) }
    }

    /** Todo el ciclo: buscar, descargar, verificar e instalar. Lo llama [UpdateWorker]. */
    suspend fun run(manual: Boolean): Boolean = withContext(Dispatchers.IO) {
        _state.update { it.copy(busy = true, progress = null) }
        try {
            status("Buscando actualizaciones…")
            val release = latestRelease()
            val now = System.currentTimeMillis()
            prefs.edit().putLong("lastCheck", now).apply()
            _state.update { it.copy(lastCheck = now) }
            available(release?.version?.takeIf { compareVersions(it, currentVersion) > 0 })
            if (release == null) {
                status("Todavía no hay versiones publicadas con la firma fija.")
                return@withContext true
            }
            if (compareVersions(release.version, currentVersion) <= 0) {
                status("Tenés la última versión ($currentVersion).")
                return@withContext true
            }
            if (!manual && _state.value.wifiOnly && isMetered()) {
                status("Versión ${release.version} disponible: se descarga cuando haya Wi-Fi.")
                return@withContext true // Se vuelve a mirar en la próxima revisión.
            }
            if (manual) {
                prefs.edit().remove("cancelledVersion").apply()
            } else if (prefs.getString("cancelledVersion", null) == release.version) {
                status("Versión ${release.version} disponible (descarga cancelada): tocá \"Buscar ahora\" para bajarla.")
                return@withContext true
            }
            val apk = apkFor(release.version)
            if (!isDownloaded(release, apk)) {
                // La descarga la hace Android (sigue aunque se cierre la app y retoma si se corta).
                if (!downloadInProgress(release.version)) startDownload(release, apk, manual)
            }
            if (!isDownloaded(release, apk)) {
                status("Descargando la versión ${release.version}… (ver la notificación)")
                return@withContext true
            }
            if (prefs.getString("verified", null) != release.version) {
                verify(release.version, apk)
                prefs.edit().putString("verified", release.version).apply()
                _state.update { it.copy(ready = release.version) }
            }
            if (isScanning()) {
                status("Versión ${release.version} lista: se instala cuando termine la búsqueda.")
                return@withContext false // WorkManager reintenta más tarde.
            }
            if (!canInstall()) {
                status("Versión ${release.version} lista: falta permitir que la app instale actualizaciones.")
                notifyPermission(release.version)
                return@withContext true
            }
            // Con revisiones cada 30 minutos, el aviso automático de instalar sale una sola vez por versión:
            // después queda el indicador y el botón "Instalar" de Ajustes.
            if (!manual && prefs.getString("announced", null) == release.version) {
                status("Versión ${release.version} lista: tocá \"Instalar\" y confirmá en la pantalla de Android.")
                return@withContext true
            }
            install(release.version, apk)
            prefs.edit().putString("announced", release.version).apply()
            true
        } catch (e: Exception) {
            status("No se pudo actualizar: ${e.message ?: e.javaClass.simpleName}")
            false
        } finally {
            _state.update { it.copy(busy = false, progress = null) }
        }
    }

    private class Release(val version: String, val url: String, val size: Long)

    /** Última versión principal (GitHub no cuenta las de prueba como "latest"). */
    private fun latestRelease(): Release? {
        val conn = (URL(API_LATEST).openConnection() as HttpURLConnection).apply {
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "AnimeOrganizer-Updater")
            connectTimeout = 15_000
            readTimeout = 15_000
        }
        try {
            if (conn.responseCode == 404) return null
            if (conn.responseCode != 200) throw IOException("GitHub respondió ${conn.responseCode}")
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val version = json.getString("tag_name").removePrefix("v")
            val assets = json.getJSONArray("assets")
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.getString("name").endsWith(".apk")) {
                    return Release(version, a.getString("browser_download_url"), a.optLong("size", -1))
                }
            }
            return null
        } finally {
            conn.disconnect()
        }
    }

    private fun isDownloaded(release: Release, apk: File): Boolean =
        prefs.getString("downloaded", null) == release.version && apk.exists() &&
            (release.size <= 0 || apk.length() == release.size)

    /** Hay una descarga de esta versión en curso (o en pausa esperando red). */
    private fun downloadInProgress(version: String): Boolean {
        val id = prefs.getLong("downloadId", -1)
        if (id < 0 || prefs.getString("downloadVersion", null) != version) return false
        return when (queryDownload(id)?.first) {
            android.app.DownloadManager.STATUS_PENDING,
            android.app.DownloadManager.STATUS_RUNNING,
            android.app.DownloadManager.STATUS_PAUSED -> true
            android.app.DownloadManager.STATUS_SUCCESSFUL -> {
                prefs.edit().putString("downloaded", version).apply()
                true // El receptor de la descarga sigue con la instalación.
            }
            else -> false
        }
    }

    private fun startDownload(release: Release, apk: File, manual: Boolean) {
        // Se borran descargas viejas o fallidas.
        prefs.getLong("downloadId", -1).takeIf { it >= 0 }?.let { runCatching { downloadManager.remove(it) } }
        downloads.listFiles()?.forEach { it.delete() }
        val request = android.app.DownloadManager.Request(android.net.Uri.parse(release.url))
            .setTitle("Anime Organizer ${release.version}")
            .setDescription("Actualización")
            .setMimeType("application/vnd.android.package-archive")
            .setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE)
            .setAllowedOverMetered(manual || !_state.value.wifiOnly)
            .setAllowedOverRoaming(false)
            .setDestinationUri(android.net.Uri.fromFile(apk))
        val id = downloadManager.enqueue(request)
        prefs.edit().putLong("downloadId", id).putString("downloadVersion", release.version)
            .remove("downloaded").remove("verified").apply()
    }

    /** Estado y progreso (bytes, total) de una descarga. */
    private fun queryDownload(id: Long): Triple<Int, Long, Long>? = runCatching {
        downloadManager.query(android.app.DownloadManager.Query().setFilterById(id)).use { c ->
            if (!c.moveToFirst()) return@use null
            Triple(
                c.getInt(c.getColumnIndexOrThrow(android.app.DownloadManager.COLUMN_STATUS)),
                c.getLong(c.getColumnIndexOrThrow(android.app.DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)),
                c.getLong(c.getColumnIndexOrThrow(android.app.DownloadManager.COLUMN_TOTAL_SIZE_BYTES)),
            )
        }
    }.getOrNull()

    /** Para la pantalla de Ajustes: actualiza la barra de progreso de la descarga. */
    fun pollProgress() {
        val id = prefs.getLong("downloadId", -1)
        val info = if (id < 0 || prefs.getString("downloaded", null) != null) null else queryDownload(id)
        if (info == null) {
            if (_state.value.downloading) _state.update { it.copy(downloading = false, progress = null) }
            return
        }
        val (st, done, total) = info
        val running = st == android.app.DownloadManager.STATUS_RUNNING || st == android.app.DownloadManager.STATUS_PENDING
        val active = running || st == android.app.DownloadManager.STATUS_PAUSED
        _state.update {
            it.copy(progress = if (running && total > 0) done.toFloat() / total else null, downloading = active)
        }
        if (st == android.app.DownloadManager.STATUS_PAUSED) {
            status("Descarga en pausa: esperando " + if (_state.value.wifiOnly) "Wi-Fi…" else "conexión…")
        }
    }

    /**
     * Cancela la descarga en curso y borra lo descargado. La actualización automática no
     * vuelve a bajar esa versión: solo si se toca "Buscar ahora" (o sale una más nueva).
     */
    fun cancelDownload() {
        val id = prefs.getLong("downloadId", -1)
        val version = prefs.getString("downloadVersion", null)
        prefs.edit().remove("downloadId").remove("downloadVersion").remove("downloaded").remove("verified")
            .putString("cancelledVersion", version).apply()
        if (id >= 0) runCatching { downloadManager.remove(id) }
        runCatching { downloads.listFiles()?.forEach { it.delete() } }
        _state.update { it.copy(downloading = false, progress = null, ready = null) }
        status("Descarga cancelada." + (version?.let { " La versión $it se baja solo si tocás \"Buscar ahora\"." } ?: ""))
    }

    /** Android terminó una descarga: si es la nuestra, se verifica e instala. */
    fun onDownloadComplete(id: Long) {
        if (id != prefs.getLong("downloadId", -1)) return
        val version = prefs.getString("downloadVersion", null) ?: return
        val (st, _, _) = queryDownload(id) ?: return
        _state.update { it.copy(progress = null) }
        if (st == android.app.DownloadManager.STATUS_SUCCESSFUL) {
            prefs.edit().putString("downloaded", version).apply()
            status("Versión $version descargada: verificando…")
            checkNow() // Verificar e instalar (espera si hay una búsqueda en curso).
        } else {
            prefs.edit().remove("downloadId").apply()
            status("La descarga de la versión $version falló; se reintenta en la próxima revisión.")
        }
    }

    /** Misma app, versión más nueva y firmada con la misma clave; si no, se descarta. */
    private fun verify(version: String, apk: File) {
        val pm = context.packageManager
        val archive = pm.getPackageArchiveInfo(apk.path, PackageManager.GET_SIGNING_CERTIFICATES)
            ?: throw IOException("la APK descargada está dañada").also { apk.delete() }
        val installed = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        if (archive.packageName != context.packageName) throw IOException("la APK no es de esta app")
        if (archive.longVersionCode <= installed.longVersionCode) {
            throw IOException("la versión $version no es más nueva que la instalada")
        }
        val theirs = archive.signingInfo?.apkContentsSigners?.map { it.toCharsString() }?.toSet().orEmpty()
        val ours = installed.signingInfo?.apkContentsSigners?.map { it.toCharsString() }?.toSet().orEmpty()
        if (theirs.isEmpty() || theirs != ours) {
            apk.delete()
            throw IOException(
                "la versión $version tiene otra firma; instalala a mano una vez (desinstalando esta) " +
                    "y desde ahí se actualiza sola",
            )
        }
    }

    private fun installIntent(apk: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", apk)
        return Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /**
     * Abre el instalador de Android. Si la app no está a la vista, Android no deja abrirlo
     * desde segundo plano: queda la notificación (y el botón de Ajustes) para tocar.
     */
    private fun install(version: String, apk: File) {
        val intent = installIntent(apk)
        status("Versión $version lista: tocá \"Instalar\" y confirmá en la pantalla de Android.")
        notify(
            RESULT_ID,
            builder("Versión $version lista", "Tocá para instalar la actualización.")
                .setContentIntent(
                    PendingIntent.getActivity(
                        context, 5, intent,
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    ),
                )
                .setAutoCancel(true),
        )
        runCatching { context.startActivity(intent) }
    }

    /** Botón "Instalar" de Ajustes: abre el instalador con la versión ya descargada. */
    fun installReady(): Boolean {
        val version = prefs.getString("verified", null) ?: return false
        val apk = runCatching { apkFor(version) }.getOrNull()
        if (apk == null || !apk.exists()) {
            prefs.edit().remove("verified").remove("downloaded").apply()
            _state.update { it.copy(ready = null) }
            status("La descarga de la versión $version ya no está: tocá \"Buscar ahora\".")
            return false
        }
        if (!canInstall()) {
            status("Falta permitir que la app instale actualizaciones (botón \"Permitir\").")
            return false
        }
        cancelNotification(RESULT_ID)
        return runCatching { context.startActivity(installIntent(apk)) }.onFailure {
            status("No se pudo abrir el instalador: ${it.message ?: it.javaClass.simpleName}")
        }.isSuccess
    }

    private fun isMetered(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return true
        return !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    /** Hay una búsqueda en curso (instalar ahora cerraría la app). */
    @Suppress("DEPRECATION")
    private fun isScanning(): Boolean {
        val flag = context.getSharedPreferences("guard", Context.MODE_PRIVATE).getBoolean("scanning", false)
        if (!flag) return false
        val am = context.getSystemService(ActivityManager::class.java)
        return am.getRunningServices(50).any { it.service.className == ScanService::class.java.name }
    }

    // ---------- Notificaciones ----------

    private fun channel() {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Actualizaciones", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Descarga e instalación de versiones nuevas"
            },
        )
    }

    private fun notifyProgress(version: String, pct: Int) = notify(
        PROGRESS_ID,
        builder("Descargando la versión $version", "$pct %").setProgress(100, pct, false).setOngoing(true),
    )

    private fun notifyPermission(version: String) {
        val intent = Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
            .setData(android.net.Uri.parse("package:${context.packageName}"))
        notify(
            RESULT_ID,
            builder(
                "Versión $version lista para instalar",
                "Tocá para permitir que Anime Organizer instale sus actualizaciones.",
            ).setContentIntent(
                PendingIntent.getActivity(context, 3, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
            ).setAutoCancel(true),
        )
    }

    fun builder(title: String, text: String): NotificationCompat.Builder {
        channel()
        return NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(
                PendingIntent.getActivity(
                    context, 4, Intent(context, MainActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
    }

    fun notify(id: Int, builder: NotificationCompat.Builder) {
        runCatching { NotificationManagerCompat.from(context).notify(id, builder.build()) }
    }

    private fun cancelNotification(id: Int) = NotificationManagerCompat.from(context).cancel(id)

    /** Después de actualizarse: limpiar la descarga y avisar. */
    fun onUpdated() {
        runCatching { downloads.listFiles()?.forEach { it.delete() } }
        prefs.edit().remove("downloadId").remove("downloadVersion").remove("downloaded").remove("verified").apply()
        _state.update { it.copy(ready = null) }
        status("Actualizada a la versión $currentVersion.")
        notify(RESULT_ID, builder("Anime Organizer actualizada", "Ya tenés la versión $currentVersion.").setAutoCancel(true))
    }

    fun onInstallResult(text: String) = status(text)

    companion object {
        private const val API_LATEST = "https://api.github.com/repos/marcoscd2203/Anime-Organizer-/releases/latest"
        private const val PERIODIC = "update-check"
        /** Cada cuánto busca versión nueva (WorkManager admite desde 15 minutos). */
        private const val CHECK_MINUTES = 15L
        private const val SIGNAL = "update-check-signal"
        private const val ONCE = "update-check-now"
        private const val CHANNEL = "updates"
        const val PROGRESS_ID = 20
        const val RESULT_ID = 21

        /** "1.10" > "1.9": compara número por número. */
        fun compareVersions(a: String, b: String): Int {
            val x = a.split('.').map { it.toIntOrNull() ?: 0 }
            val y = b.split('.').map { it.toIntOrNull() ?: 0 }
            for (i in 0 until maxOf(x.size, y.size)) {
                val c = (x.getOrElse(i) { 0 }).compareTo(y.getOrElse(i) { 0 })
                if (c != 0) return c
            }
            return 0
        }
    }
}

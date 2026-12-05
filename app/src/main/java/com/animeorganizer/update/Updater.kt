package com.animeorganizer.update

import android.app.ActivityManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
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
)

/**
 * Actualizaciones automáticas desde GitHub Releases:
 *  - Consulta la última versión principal (las que publica GitHub con la firma fija).
 *  - Descarga la APK (por defecto solo con Wi-Fi) y comprueba que esté firmada con la
 *    misma clave que la app instalada; si no, no la instala.
 *  - La instala con el instalador de Android. Desde Android 12, si la app ya se
 *    actualizó a sí misma antes, lo hace sin preguntar; si no, pide confirmación.
 *  - Nunca instala en medio de una búsqueda: espera a que termine.
 */
class Updater(private val context: Context) {
    private val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(
        UpdateState(
            auto = prefs.getBoolean("auto", true),
            wifiOnly = prefs.getBoolean("wifiOnly", true),
            status = prefs.getString("status", null) ?: "",
            lastCheck = prefs.getLong("lastCheck", 0),
        ),
    )
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private val apk get() = File(context.filesDir, "updates/AnimeOrganizer.apk")

    val currentVersion: String =
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?"

    /** Programa la revisión periódica (o la cancela si se desactivó). */
    fun schedule() {
        val wm = WorkManager.getInstance(context)
        if (!_state.value.auto) {
            wm.cancelUniqueWork(PERIODIC)
            return
        }
        val request = PeriodicWorkRequestBuilder<UpdateWorker>(12, TimeUnit.HOURS)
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

    private fun constraints() = Constraints.Builder()
        .setRequiredNetworkType(if (_state.value.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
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
                return@withContext false
            }
            download(release)
            verify(release.version)
            if (isScanning()) {
                status("Versión ${release.version} lista: se instala cuando termine la búsqueda.")
                return@withContext false // WorkManager reintenta más tarde.
            }
            if (!canInstall()) {
                status("Versión ${release.version} lista: falta permitir que la app instale actualizaciones.")
                notifyPermission(release.version)
                return@withContext true
            }
            status("Instalando la versión ${release.version}…")
            install(release.version)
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

    private fun download(release: Release) {
        val done = File(apk.parentFile, "${release.version}.ok")
        if (apk.exists() && done.exists() && (release.size <= 0 || apk.length() == release.size)) return
        apk.parentFile?.mkdirs()
        apk.parentFile?.listFiles()?.forEach { it.delete() }
        status("Descargando la versión ${release.version}…")
        val tmp = File(apk.parentFile, "download.tmp")
        val conn = (URL(release.url).openConnection() as HttpURLConnection).apply {
            setRequestProperty("User-Agent", "AnimeOrganizer-Updater")
            instanceFollowRedirects = true
            connectTimeout = 20_000
            readTimeout = 60_000
        }
        try {
            if (conn.responseCode != 200) throw IOException("La descarga respondió ${conn.responseCode}")
            val total = if (release.size > 0) release.size else conn.contentLengthLong
            var read = 0L
            var lastShown = -1
            conn.inputStream.use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(1 shl 16)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        read += n
                        if (total > 0) {
                            val pct = (read * 100 / total).toInt()
                            if (pct != lastShown) {
                                lastShown = pct
                                _state.update { it.copy(progress = pct / 100f) }
                                notifyProgress(release.version, pct)
                            }
                        }
                    }
                }
            }
            if (total > 0 && read != total) throw IOException("descarga incompleta")
            tmp.renameTo(apk)
            done.createNewFile()
        } finally {
            conn.disconnect()
            tmp.delete()
            cancelNotification(PROGRESS_ID)
        }
    }

    /** Misma app, versión más nueva y firmada con la misma clave; si no, se descarta. */
    private fun verify(version: String) {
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

    private fun install(version: String) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apk.length())
            if (Build.VERSION.SDK_INT >= 31) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            apk.inputStream().use { input ->
                session.openWrite("AnimeOrganizer.apk", 0, apk.length()).use { out ->
                    input.copyTo(out, 1 shl 16)
                    session.fsync(out)
                }
            }
            val intent = Intent(context, InstallReceiver::class.java).putExtra(InstallReceiver.VERSION, version)
            val pending = PendingIntent.getBroadcast(
                context, id, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )
            session.commit(pending.intentSender)
        }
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
        apk.parentFile?.listFiles()?.forEach { it.delete() }
        status("Actualizada a la versión $currentVersion.")
        notify(RESULT_ID, builder("Anime Organizer actualizada", "Ya tenés la versión $currentVersion.").setAutoCancel(true))
    }

    fun onInstallResult(text: String) = status(text)

    companion object {
        private const val API_LATEST = "https://api.github.com/repos/marcoscd2203/Anime-Organizer-/releases/latest"
        private const val PERIODIC = "update-check"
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

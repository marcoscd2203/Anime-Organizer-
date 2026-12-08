package com.animeorganizer

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch

/**
 * Servicio en primer plano que mantiene la búsqueda funcionando con el teléfono
 * bloqueado o la app cerrada:
 *  - La notificación permanente evita que Android cierre o frene el proceso.
 *  - Un "wake lock" parcial mantiene el procesador a toda velocidad aunque la
 *    pantalla esté apagada.
 * El trabajo en sí lo hace [Organizer]; este servicio solo lo acompaña.
 */
class ScanService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeLock: PowerManager.WakeLock? = null
    private var watching = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val organizer = (application as AnimeOrganizerApp).organizer
        if (intent?.action == ACTION_CANCEL) {
            organizer.cancelScan()
            return START_NOT_STICKY
        }
        createChannels(this)
        val started = runCatching {
            ServiceCompat.startForeground(
                this, PROGRESS_ID, progressNotification(organizer.state.value),
                if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0,
            )
        }.isSuccess
        if (!started) {
            // Android no deja volver a primer plano desde segundo plano en este caso:
            // la búsqueda sigue igual, y se reintenta al abrir la app.
            stopSelf()
            return START_NOT_STICKY
        }
        if (!watching) {
            watching = true
            keepCpuAwake()
            scope.launch {
                var lastUpdate = 0L
                var scanned = false
                // Si la app se cerró y Android reinició el servicio, espera a que se retome sola.
                organizer.state.takeWhile { it.scanning || it.resuming || it.indexing }.collect { s ->
                    if (s.scanning || s.resuming) scanned = true
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastUpdate >= UPDATE_MS) {
                        lastUpdate = now
                        keepCpuAwake() // Renueva el wake lock mientras haya progreso.
                        notify(PROGRESS_ID, progressNotification(s))
                    }
                }
                finish(organizer.state.value, scanned)
            }
        }
        // Si Android cierra el proceso a mitad de búsqueda, lo vuelve a iniciar y se retoma.
        return START_STICKY
    }

    private fun finish(state: UiState, scanned: Boolean) {
        releaseWakeLock()
        watching = false
        val summary = state.summary
        if (summary != null && scanned) {
            val text = if (summary.cancelled) {
                "Búsqueda cancelada · ${state.candidates.size} encontradas"
            } else {
                "${state.candidates.size} imágenes encontradas en ${summary.scanned} revisadas"
            }
            notify(
                DONE_ID,
                NotificationCompat.Builder(this, CHANNEL_DONE)
                    .setSmallIcon(R.drawable.ic_launcher_monochrome)
                    .setContentTitle(if (summary.cancelled) "Búsqueda cancelada" else "Búsqueda terminada")
                    .setContentText(text)
                    .setContentIntent(openAppIntent())
                    .setAutoCancel(true)
                    .build(),
            )
        }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun progressNotification(state: UiState) =
        if (state.indexing && !state.scanning) indexNotification(state) else scanNotification(state)

    /** Análisis de la galería para el buscador. */
    private fun indexNotification(state: UiState): android.app.Notification {
        val p = state.indexProgress
        return NotificationCompat.Builder(this, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle("Analizando imágenes para el buscador…")
            .setContentText(
                if (p != null && p.total > 0) {
                    "${p.done} de ${p.total} imágenes" + (p.etaSeconds?.let { " · faltan ~${formatEta(it)}" } ?: "")
                } else {
                    p?.phase ?: "Preparando…"
                },
            )
            .setProgress(p?.total ?: 0, p?.done ?: 0, (p?.total ?: 0) == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openAppIntent())
            .addAction(0, "Cancelar", cancelIntent())
            .build()
    }

    private fun scanNotification(state: UiState) =
        NotificationCompat.Builder(this, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(if (state.resuming) "Retomando la búsqueda…" else "Buscando a Miku y Teto…")
            .setContentText(
                state.progress?.let { p ->
                    if (p.total > 0) {
                        "${p.done} de ${p.total} · ${state.candidates.size} encontradas" +
                            (p.etaSeconds?.let { " · faltan ~${formatEta(it)}" } ?: "")
                    } else {
                        p.phase
                    }
                } ?: "Preparando…",
            )
            .setProgress(state.progress?.total ?: 0, state.progress?.done ?: 0, (state.progress?.total ?: 0) == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openAppIntent())
            .addAction(0, "Cancelar", cancelIntent())
            .build()

    private fun formatEta(seconds: Long) = when {
        seconds < 60 -> "$seconds s"
        seconds < 3600 -> "${seconds / 60} min"
        else -> "${seconds / 3600} h ${(seconds % 3600) / 60} min"
    }

    private fun notify(id: Int, notification: android.app.Notification) {
        // Sin permiso de notificaciones el servicio sigue funcionando; solo no se ve el aviso.
        runCatching { NotificationManagerCompat.from(this).notify(id, notification) }
    }

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        this, 0,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun cancelIntent(): PendingIntent = PendingIntent.getService(
        this, 1,
        Intent(this, ScanService::class.java).setAction(ACTION_CANCEL),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun keepCpuAwake() {
        val lock = wakeLock ?: (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AnimeOrganizer:scan")
            .also {
                it.setReferenceCounted(false)
                wakeLock = it
            }
        // Con vencimiento por seguridad: se renueva con cada actualización de progreso.
        lock.acquire(WAKE_LOCK_MS)
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    override fun onDestroy() {
        releaseWakeLock()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_PROGRESS = "scan_progress"
        private const val CHANNEL_DONE = "scan_done"
        private const val PROGRESS_ID = 1
        private const val DONE_ID = 2
        private const val ACTION_CANCEL = "com.animeorganizer.CANCEL_SCAN"
        private const val UPDATE_MS = 1_000L
        private const val WAKE_LOCK_MS = 10 * 60 * 1000L

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, ScanService::class.java))
        }

        private fun createChannels(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_PROGRESS, "Búsqueda en curso", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Progreso de la búsqueda mientras el teléfono está bloqueado"
                    setShowBadge(false)
                },
            )
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_DONE, "Búsqueda terminada", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Aviso cuando termina la búsqueda"
                },
            )
        }
    }
}

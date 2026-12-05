package com.animeorganizer.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import com.animeorganizer.AnimeOrganizerApp

/** Recibe el resultado de la instalación de una actualización. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val updater = (context.applicationContext as AnimeOrganizerApp).updater
        val version = intent.getStringExtra(VERSION) ?: ""
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                // Android pide confirmación: se abre si la app está a la vista, y queda una notificación.
                val confirm = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_INTENT)
                } ?: return
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(confirm) }
                updater.onInstallResult("Versión $version lista: confirmá la instalación.")
                updater.notify(
                    Updater.RESULT_ID,
                    updater.builder("Versión $version lista", "Tocá para instalar la actualización.")
                        .setContentIntent(
                            PendingIntent.getActivity(
                                context, 5, confirm,
                                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                            ),
                        )
                        .setAutoCancel(true),
                )
            }
            PackageInstaller.STATUS_SUCCESS -> updater.onInstallResult("Versión $version instalada.")
            else -> {
                val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "error desconocido"
                updater.onInstallResult("No se pudo instalar la versión $version: $message")
            }
        }
    }

    companion object {
        const val VERSION = "version"
    }
}

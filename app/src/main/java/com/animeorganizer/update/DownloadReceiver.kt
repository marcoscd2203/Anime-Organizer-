package com.animeorganizer.update

import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.animeorganizer.AnimeOrganizerApp

/** Android avisa que terminó una descarga: si es la actualización, se verifica e instala. */
class DownloadReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != DownloadManager.ACTION_DOWNLOAD_COMPLETE) return
        val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1)
        if (id < 0) return
        (context.applicationContext as AnimeOrganizerApp).updater.onDownloadComplete(id)
    }
}

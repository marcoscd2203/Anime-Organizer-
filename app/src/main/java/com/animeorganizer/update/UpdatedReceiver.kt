package com.animeorganizer.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.animeorganizer.AnimeOrganizerApp

/** Android avisa que la app se acaba de actualizar. */
class UpdatedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val updater = (context.applicationContext as AnimeOrganizerApp).updater
        updater.onUpdated()
        updater.schedule()
    }
}

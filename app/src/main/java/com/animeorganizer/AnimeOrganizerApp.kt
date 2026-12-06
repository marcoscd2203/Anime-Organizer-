package com.animeorganizer

import android.app.Application
import com.animeorganizer.data.CrashGuard

class AnimeOrganizerApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashGuard.installCrashLogger(this)
        updater.schedule()
    }

    /** Actualizaciones automáticas desde GitHub. */
    val updater: com.animeorganizer.update.Updater by lazy { com.animeorganizer.update.Updater(this) }

    /** Única instancia para toda la app: la usan las pantallas y el servicio de escaneo. */
    val organizer: Organizer by lazy { Organizer(this) }

    /** Buscador de cualquier personaje o descripción. */
    val search: com.animeorganizer.search.SearchController by lazy {
        com.animeorganizer.search.SearchController(this, organizer)
    }

    /** Imágenes de Anime Studio (u otra app o carpeta elegida). */
    val studio: Studio by lazy { Studio(this) }
}

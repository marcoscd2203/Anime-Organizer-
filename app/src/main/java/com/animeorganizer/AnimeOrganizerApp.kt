package com.animeorganizer

import android.app.Application

class AnimeOrganizerApp : Application() {
    /** Única instancia para toda la app: la usan las pantallas y el servicio de escaneo. */
    val organizer: Organizer by lazy { Organizer(this) }

    /** Imágenes de Anime Studio (u otra app o carpeta elegida). */
    val studio: Studio by lazy { Studio(this) }
}

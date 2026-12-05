package com.animeorganizer

import android.app.Application

class AnimeOrganizerApp : Application() {
    /** Única instancia para toda la app: la usan las pantallas y el servicio de escaneo. */
    val organizer: Organizer by lazy { Organizer(this) }
}

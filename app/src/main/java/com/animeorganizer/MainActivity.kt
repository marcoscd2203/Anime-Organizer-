package com.animeorganizer

import android.content.Intent
import android.os.Bundle
import androidx.compose.runtime.mutableIntStateOf
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.animeorganizer.ui.AppRoot
import com.animeorganizer.ui.theme.AnimeOrganizerTheme

class MainActivity : ComponentActivity() {
    /** Veces que se pidió abrir la papelera desde el acceso directo del ícono. */
    private val trashRequests = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null && intent?.action == ACTION_OPEN_TRASH) trashRequests.intValue++
        // El encabezado siempre es oscuro (degradado): íconos de estado claros.
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        setContent {
            AnimeOrganizerTheme {
                AppRoot(trashRequests = trashRequests.intValue)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == ACTION_OPEN_TRASH) trashRequests.intValue++
    }

    companion object {
        /** Acción del acceso directo "Papelera" (res/xml/shortcuts.xml). */
        const val ACTION_OPEN_TRASH = "com.animeorganizer.OPEN_TRASH"
    }
}

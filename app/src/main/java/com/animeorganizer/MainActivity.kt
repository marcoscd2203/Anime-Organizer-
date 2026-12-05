package com.animeorganizer

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.animeorganizer.ui.AppRoot
import com.animeorganizer.ui.theme.AnimeOrganizerTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // El encabezado siempre es oscuro (degradado): íconos de estado claros.
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        setContent {
            AnimeOrganizerTheme {
                AppRoot()
            }
        }
    }
}

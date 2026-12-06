package com.animeorganizer.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.animeorganizer.data.MediaRepository

/** Si Android tiene activada "Gestión de contenido multimedia" para la app (se revisa al volver). */
@Composable
fun rememberCanManageMedia(): Boolean {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(MediaRepository.canManageMedia(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { granted = MediaRepository.canManageMedia(context) }
    return granted
}

/**
 * Ofrece activar "Gestión de contenido multimedia" (Android 12+): con ese acceso, mover y mandar
 * a la papelera no piden confirmar cada bloque. En Android 11 no existe y no se muestra nada.
 */
@Composable
fun MediaAccessBanner(granted: Boolean) {
    if (granted || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    val context = LocalContext.current
    Banner(
        Icons.Outlined.DoneAll,
        "Para mover todas de una vez sin tocar \"Permitir\" en cada aviso, activá " +
            "\"Gestión de contenido multimedia\" para Anime Organizer.",
    ) {
        Button(onClick = {
            val intent = Intent(Settings.ACTION_REQUEST_MANAGE_MEDIA, Uri.parse("package:${context.packageName}"))
            runCatching { context.startActivity(intent) }
                .onFailure { runCatching { context.startActivity(Intent(Settings.ACTION_REQUEST_MANAGE_MEDIA)) } }
        }) { Text("Activar") }
    }
}

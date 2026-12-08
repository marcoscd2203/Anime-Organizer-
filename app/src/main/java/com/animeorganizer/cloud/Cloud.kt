package com.animeorganizer.cloud

import android.app.Activity
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task

/** Nubes a las que se sube directo, sin pasar por el menú "Compartir". */
enum class CloudDest(val label: String) {
    DRIVE("Google Drive"),
    PHOTOS("Google Fotos"),
    ONEDRIVE("OneDrive"),
}

/**
 * Permiso de Google (Drive o Fotos) con la cuenta del teléfono. Android muestra su propia
 * pantalla la primera vez; después el permiso queda y no se vuelve a preguntar.
 *
 * Funciona cuando la app está registrada en un proyecto de Google Cloud (cliente OAuth de tipo
 * Android con el paquete y el SHA-1 de la firma): no hace falta ningún dato en el código.
 * Los permisos son los más chicos posibles: Drive solo ve lo que sube la app y Fotos solo puede
 * agregar.
 */
object GoogleAuth {
    private const val DRIVE_FILE = "https://www.googleapis.com/auth/drive.file"
    private const val PHOTOS_APPEND = "https://www.googleapis.com/auth/photoslibrary.appendonly"

    fun request(activity: Activity, dest: CloudDest): Task<AuthorizationResult> {
        val scope = if (dest == CloudDest.PHOTOS) PHOTOS_APPEND else DRIVE_FILE
        return Identity.getAuthorizationClient(activity)
            .authorize(AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(scope))).build())
    }

    fun fromIntent(activity: Activity, data: android.content.Intent?): AuthorizationResult =
        Identity.getAuthorizationClient(activity).getAuthorizationResultFromIntent(data)
}

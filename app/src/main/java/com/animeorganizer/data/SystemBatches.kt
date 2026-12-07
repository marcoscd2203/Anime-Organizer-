package com.animeorganizer.data

import android.net.Uri

/**
 * Pide los permisos de Android (mover, papelera) en bloques encadenados.
 *
 * La solicitud viaja al sistema en una sola transacción de Binder (~1 MB): con miles de imágenes
 * no entra y la app fallaba o había que marcar menos. Se piden de a [SIZE]; el usuario confirma
 * cada bloque y el siguiente se abre solo. Si cancela a mitad de camino, se aplica lo ya aceptado.
 */
class SystemBatches<T>(items: List<T>, private val uriOf: (T) -> Uri) {
    private val chunks = items.chunked(SIZE)
    private var next = 0

    /** Elementos de los bloques que el usuario ya aceptó. */
    val granted = ArrayList<T>()

    val total: Int get() = chunks.size

    /** URIs del bloque que hay que pedir ahora, o null si no queda ninguno. */
    fun current(): List<Uri>? = chunks.getOrNull(next)?.map(uriOf)

    /** Registra la respuesta del sistema. Devuelve true si queda otro bloque por pedir. */
    fun onResult(ok: Boolean): Boolean {
        if (next >= chunks.size) return false
        if (!ok) {
            next = chunks.size
            return false
        }
        granted += chunks[next++]
        return next < chunks.size
    }

    /** Sin pedir nada al sistema (Android 11 con acceso a todos los archivos): todo queda aceptado. */
    fun grantAll() {
        while (next < chunks.size) granted += chunks[next++]
    }

    companion object {
        const val SIZE = 400
    }
}

package com.animeorganizer.data

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore

object MediaRepository {
    /**
     * Carpeta principal elegida en Configurar (por defecto `Pictures/`). Adentro quedan
     * "Miku y Teto", "Anime Studio" y las carpetas del buscador.
     */
    @Volatile
    var base: String = AppSettings.DEFAULT_BASE

    /** Carpeta donde se reúnen las imágenes de Miku y Teto. */
    val TARGET_RELATIVE_PATH: String get() = base + "Miku y Teto/"
    val TARGET_DISPLAY: String get() = TARGET_RELATIVE_PATH.trimEnd('/')
    val BASE_DISPLAY: String get() = base.trimEnd('/')

    /** Android solo deja guardar imágenes dentro de Pictures o DCIM. */
    private val IMAGE_ROOTS = listOf("Pictures", "DCIM")

    /** Normaliza una carpeta elegida; null si Android no permite guardar imágenes ahí. */
    fun validBase(path: String): String? {
        val parts = path.replace("\\", "/").split('/').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null
        val root = IMAGE_ROOTS.firstOrNull { it.equals(parts[0], ignoreCase = true) } ?: return null
        return (listOf(root) + parts.drop(1)).joinToString("/") + "/"
    }

    /**
     * Convierte la carpeta elegida con el selector de Android (`content://…/tree/primary%3APictures%2FAnime`)
     * en una ruta de MediaStore. Solo la memoria interna: las tarjetas SD no admiten mover así.
     */
    fun baseFromTree(treeUri: Uri): String? {
        val id = runCatching { android.provider.DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return null
        val volume = id.substringBefore(':')
        if (!volume.equals("primary", ignoreCase = true)) return null
        return validBase(id.substringAfter(':', ""))
    }

    private val SUPPORTED = setOf("image/jpeg", "image/png", "image/webp", "image/gif")

    fun isInTarget(image: MediaImage): Boolean =
        normalize(image.relativePath).equals(TARGET_RELATIVE_PATH, ignoreCase = true)

    fun normalize(path: String) = path.trimEnd('/') + "/"

    /** Carpetas con imágenes, de la que tiene más a la que tiene menos (sin la de destino). */
    fun folders(images: List<MediaImage>): List<FolderInfo> =
        images.filterNot(::isInTarget)
            .groupingBy { normalize(it.relativePath) }
            .eachCount()
            .map { (path, count) -> FolderInfo(path, count) }
            .sortedByDescending { it.count }

    fun isExcluded(image: MediaImage, excluded: Set<String>): Boolean =
        excluded.isNotEmpty() && normalize(image.relativePath) in excluded

    /** Todas las imágenes JPG, PNG, WebP y GIF que MediaStore permite leer. */
    fun queryImages(context: Context): List<MediaImage> {
        val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.RELATIVE_PATH,
            MediaStore.Images.Media.VOLUME_NAME,
            MediaStore.Images.Media.MIME_TYPE,
            MediaStore.Images.Media.SIZE,
            MediaStore.Images.Media.DATE_MODIFIED,
            MediaStore.MediaColumns.OWNER_PACKAGE_NAME,
        )
        val result = ArrayList<MediaImage>()
        context.contentResolver.query(
            collection, projection, null, null,
            "${MediaStore.Images.Media.DATE_ADDED} DESC",
        )?.use { c ->
            val iId = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val iName = c.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
            val iPath = c.getColumnIndexOrThrow(MediaStore.Images.Media.RELATIVE_PATH)
            val iVolume = c.getColumnIndexOrThrow(MediaStore.Images.Media.VOLUME_NAME)
            val iMime = c.getColumnIndexOrThrow(MediaStore.Images.Media.MIME_TYPE)
            val iSize = c.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)
            val iDate = c.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_MODIFIED)
            val iOwner = c.getColumnIndex(MediaStore.MediaColumns.OWNER_PACKAGE_NAME)
            while (c.moveToNext()) {
                val mime = c.getString(iMime)?.lowercase() ?: continue
                if (mime !in SUPPORTED) continue
                val volume = c.getString(iVolume) ?: MediaStore.VOLUME_EXTERNAL_PRIMARY
                val uri = ContentUris.withAppendedId(
                    MediaStore.Images.Media.getContentUri(volume), c.getLong(iId),
                )
                result += MediaImage(
                    uri = uri,
                    name = c.getString(iName) ?: "imagen",
                    relativePath = c.getString(iPath) ?: "",
                    mimeType = mime,
                    sizeBytes = c.getLong(iSize),
                    dateModified = c.getLong(iDate),
                    ownerPackage = if (iOwner >= 0) c.getString(iOwner) else null,
                )
            }
        }
        return result
    }

    /**
     * Imágenes en la papelera de Android (las que la app puede ver), de la más reciente a la más
     * vieja. Android las borra solas al vencer el plazo ([TrashedImage.expiresAt], unos 30 días).
     */
    fun queryTrashed(context: Context): List<TrashedImage> {
        val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.VOLUME_NAME,
            MediaStore.Images.Media.SIZE,
            MediaStore.MediaColumns.DATE_EXPIRES,
        )
        val args = Bundle().apply {
            putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_ONLY)
            putStringArray(ContentResolver.QUERY_ARG_SORT_COLUMNS, arrayOf(MediaStore.MediaColumns.DATE_EXPIRES))
            putInt(ContentResolver.QUERY_ARG_SORT_DIRECTION, ContentResolver.QUERY_SORT_DIRECTION_DESCENDING)
        }
        val result = ArrayList<TrashedImage>()
        context.contentResolver.query(collection, projection, args, null)?.use { c ->
            val iId = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val iName = c.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
            val iVolume = c.getColumnIndexOrThrow(MediaStore.Images.Media.VOLUME_NAME)
            val iSize = c.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)
            val iExpires = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_EXPIRES)
            while (c.moveToNext()) {
                val volume = c.getString(iVolume) ?: MediaStore.VOLUME_EXTERNAL_PRIMARY
                result += TrashedImage(
                    uri = ContentUris.withAppendedId(MediaStore.Images.Media.getContentUri(volume), c.getLong(iId)),
                    name = c.getString(iName) ?: "imagen",
                    sizeBytes = c.getLong(iSize),
                    expiresAt = c.getLong(iExpires),
                )
            }
        }
        return result
    }

    /** Pide sacar de la papelera ([restore]) o borrar para siempre. */
    fun trashActionRequest(context: Context, uris: List<Uri>, restore: Boolean) =
        if (restore) MediaStore.createTrashRequest(context.contentResolver, uris, false)
        else MediaStore.createDeleteRequest(context.contentResolver, uris)

    /** Hay permiso para leer las imágenes (necesario para retomar la búsqueda sola). */
    fun canRead(context: Context): Boolean {
        val permission = if (android.os.Build.VERSION.SDK_INT >= 33) android.Manifest.permission.READ_MEDIA_IMAGES
        else android.Manifest.permission.READ_EXTERNAL_STORAGE
        return androidx.core.content.ContextCompat.checkSelfPermission(context, permission) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    /**
     * Android 12+: con "Gestión de contenido multimedia" activada, los pedidos de mover y de
     * papelera se aprueban solos, sin mostrar el aviso de confirmación.
     */
    fun canManageMedia(context: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && MediaStore.canManageMedia(context)

    /**
     * Android 11: con "Acceso a todos los archivos" activado se puede mover cualquier imagen
     * directamente, sin pedir permiso a Android por cada bloque.
     */
    fun canWriteAll(context: Context): Boolean =
        Build.VERSION.SDK_INT == Build.VERSION_CODES.R && android.os.Environment.isExternalStorageManager()

    /** Mover no va a pedir confirmación (Android 12+ con MANAGE_MEDIA, o Android 11 con acceso total). */
    fun movesWithoutAsking(context: Context): Boolean = canManageMedia(context) || canWriteAll(context)

    /** Envía a la papelera del sistema (recuperable unos 30 días). */
    fun trashRequest(context: Context, uris: List<Uri>) =
        MediaStore.createTrashRequest(context.contentResolver, uris, true)

    /**
     * Mueve el archivo original a la carpeta de destino cambiando su ruta en
     * MediaStore: no se recomprime ni se copia. Requiere que el usuario haya
     * aceptado antes la solicitud de `MediaStore.createWriteRequest` (o [canWriteAll]).
     */
    fun moveToTarget(context: Context, image: MediaImage): Boolean =
        moveTo(context, image.uri, TARGET_RELATIVE_PATH, image.name)

    /** Mueve un archivo a [relativePath]. Si el nombre está ocupado, agrega un sufijo. */
    fun moveTo(context: Context, uri: Uri, relativePath: String, name: String): Boolean {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
        }
        if (tryUpdate(resolver, uri, values)) return true

        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        for (i in 1..5) {
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, "$base ($i)$ext")
            if (tryUpdate(resolver, uri, values)) return true
        }
        return false
    }

    private fun tryUpdate(resolver: ContentResolver, uri: Uri, values: ContentValues): Boolean =
        try {
            resolver.update(uri, values, null, null) > 0
        } catch (e: Exception) {
            false
        }
}

/** Imagen en la papelera de Android. [expiresAt] en segundos (época Unix). */
data class TrashedImage(val uri: Uri, val name: String, val sizeBytes: Long, val expiresAt: Long)

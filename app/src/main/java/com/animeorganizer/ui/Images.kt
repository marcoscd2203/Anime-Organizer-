package com.animeorganizer.ui

import android.net.Uri
import android.util.LruCache
import android.util.Size
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import com.animeorganizer.scan.ImageTools
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Miniaturas en memoria (máx. ~48 MB): se cargan a pedido y se reutilizan. */
private object ThumbnailCache : LruCache<Uri, ImageBitmap>(48 * 1024 * 1024) {
    override fun sizeOf(key: Uri, value: ImageBitmap) = value.width * value.height * 4
}

/** Carga la miniatura que Android ya tiene generada para la imagen. */
@Composable
fun rememberThumbnail(uri: Uri): ImageBitmap? {
    val context = LocalContext.current
    val bitmap by produceState<ImageBitmap?>(ThumbnailCache.get(uri), uri) {
        if (value == null) {
            value = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.loadThumbnail(uri, Size(320, 320), null).asImageBitmap()
                }.getOrNull()
            }?.also { ThumbnailCache.put(uri, it) }
        }
    }
    return bitmap
}

/** Carga la imagen en tamaño grande para el visor. */
@Composable
fun rememberFullImage(uri: Uri): ImageBitmap? {
    val context = LocalContext.current
    val bitmap by produceState<ImageBitmap?>(null, uri) {
        value = withContext(Dispatchers.IO) {
            runCatching { ImageTools.decodeStill(context.contentResolver, uri, 2048).asImageBitmap() }.getOrNull()
        }
    }
    return bitmap
}

@Composable
fun Thumbnail(
    uri: Uri,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    alpha: Float = 1f,
) {
    val bitmap = rememberThumbnail(uri)
    AnimatedContent(
        targetState = bitmap,
        transitionSpec = { fadeIn() togetherWith fadeOut() },
        label = "thumbnail",
        modifier = modifier,
    ) { b ->
        if (b != null) {
            Image(b, contentDescription, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alpha = alpha)
        } else {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant))
        }
    }
}

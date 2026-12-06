package com.animeorganizer.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.animeorganizer.data.AnimeCharacter
import com.animeorganizer.data.Candidate
import com.animeorganizer.data.DuplicateKind

/** Visor a pantalla completa: deslizá para pasar de imagen y marcá o desmarcá. */
@Composable
fun ImageViewer(
    items: List<Candidate>,
    startIndex: Int,
    selected: Set<Uri>,
    threshold: Float,
    onToggle: (Uri) -> Unit,
    onDismiss: () -> Unit,
) {
    if (items.isEmpty()) return
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val pager = rememberPagerState(initialPage = startIndex) { items.size }
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            HorizontalPager(
                state = pager,
                key = { items[it].uri.toString() },
                modifier = Modifier.fillMaxSize(),
            ) { page ->
                val image = rememberFullImage(items[page].uri)
                Box(Modifier.fillMaxSize().padding(bottom = 200.dp), contentAlignment = Alignment.Center) {
                    if (image != null) {
                        ZoomableImage(image, items[page].image.name)
                    } else {
                        CircularProgressIndicator(color = Color.White)
                    }
                }
            }

            // Barra superior
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "Cerrar", tint = Color.White)
                }
                Spacer(Modifier.weight(1f))
                Text(
                    "${pager.currentPage + 1} / ${items.size}",
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(end = 12.dp),
                )
            }

            // Panel inferior con detalles
            val c = items[pager.currentPage.coerceIn(0, items.size - 1)]
            val isSelected = c.uri in selected
            Surface(
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
            ) {
                Column(
                    Modifier.navigationBarsPadding().padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        c.image.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Hint(
                        c.image.relativePath.trimEnd('/') + " · " + c.confidence.title.dropLast(1).lowercase() +
                            " · doble toque para ampliar",
                    )
                    AnimeCharacter.entries.forEach { ch -> ScoreBar(ch, c.evidence(ch), threshold) }
                    val byTraits = AnimeCharacter.entries.filter { c.evidence(it).viaTraits && c.score(it) >= threshold }
                    if (byTraits.isNotEmpty()) {
                        Hint("≈ Reconocida por rasgos: " + byTraits.joinToString(" / ") { it.traits.description } + ".")
                    }
                    val variants = variantNames(c)
                    if (variants.isNotEmpty()) {
                        Hint("Versión: " + variants.joinToString(" / ") + ".")
                    }
                    if (c.duplicate != DuplicateKind.NONE && c.duplicateOf != null) {
                        Hint(
                            (if (c.duplicate == DuplicateKind.EXACT) "Copia exacta de " else "Casi igual a ") + c.duplicateOf,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    if (isSelected) {
                        OutlinedButton(onClick = { onToggle(c.uri) }, modifier = Modifier.fillMaxWidth()) {
                            Text("Quitar de la selección")
                        }
                    } else {
                        Button(onClick = { onToggle(c.uri) }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Filled.Check, contentDescription = null)
                            Text("  Incluir")
                        }
                    }
                }
            }
        }
    }
}

/** Imagen con zoom: doble toque amplía en el punto tocado y vuelve al tamaño normal. */
@Composable
fun ZoomableImage(image: androidx.compose.ui.graphics.ImageBitmap, description: String?) {
    var zoomed by remember { mutableStateOf(false) }
    var origin by remember { mutableStateOf(TransformOrigin.Center) }
    val scale by animateFloatAsState(if (zoomed) 2.5f else 1f, label = "zoom")
    Image(
        image, description,
        Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = { o ->
                    origin = TransformOrigin(o.x / size.width, o.y / size.height)
                    zoomed = !zoomed
                })
            }
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                transformOrigin = origin
            },
        contentScale = ContentScale.Fit,
    )
}

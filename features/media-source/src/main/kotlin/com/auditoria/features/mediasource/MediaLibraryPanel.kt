package com.auditoria.features.mediasource

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.auditoria.core.asset.AssetId
import com.auditoria.core.asset.AssetKind
import com.auditoria.core.asset.AssetRef
import com.auditoria.core.asset.AssetStatus

object MediaLibraryTestTags {
    const val Panel = "media-library"
    const val ImportButton = "media-import"
    fun item(id: AssetId) = "media-item-${id.value}"
}

/** Lanzador del selector del sistema (SAF). Devuelve una función que lo abre. */
@Composable
fun rememberMediaPicker(mimeTypes: Array<String>, onPicked: (List<Uri>) -> Unit): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) onPicked(uris)
    }
    return { launcher.launch(mimeTypes) }
}

@Composable
fun rememberSingleMediaPicker(mimeTypes: Array<String>, onPicked: (Uri) -> Unit): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onPicked(uri)
    }
    return { launcher.launch(mimeTypes) }
}

/**
 * Panel de biblioteca de media compartido por Video, Audio e Imagen.
 * Muestra el estado real de cada asset y ofrece importar, seleccionar, reconectar y quitar.
 */
@Composable
fun MediaLibraryPanel(
    assets: List<AssetRef>,
    library: ProjectMediaLibrary,
    selectedId: AssetId?,
    onSelect: (AssetId) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by library.state.collectAsState()
    val openPicker = rememberMediaPicker(library.pickerMimeTypes, library::import)
    var relinkTarget by rememberSaveable { mutableStateOf<String?>(null) }
    val openRelinkPicker = rememberSingleMediaPicker(library.pickerMimeTypes) { uri ->
        relinkTarget?.let { library.relink(AssetId(it), uri) }
        relinkTarget = null
    }
    var pendingRemoval by remember { mutableStateOf<AssetRef?>(null) }

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 1.dp,
        modifier = modifier.testTag(MediaLibraryTestTags.Panel),
    ) {
        Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${assets.size} ARCHIVO${if (assets.size == 1) "" else "S"}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.tertiary,
                        fontWeight = FontWeight.Bold,
                    )
                    Text("Media", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                }
                FilledTonalButton(
                    onClick = openPicker,
                    enabled = !state.busy,
                    modifier = Modifier.testTag(MediaLibraryTestTags.ImportButton),
                ) { Text("Importar") }
            }
            if (state.busy) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
            state.message?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp).clickable { library.consumeMessage() },
                )
            }
            if (assets.isEmpty()) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                    Text(
                        text = "Importa archivos desde tu dispositivo. Audi-toria solo guarda una referencia: " +
                            "los originales nunca se modifican.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxSize().padding(top = 12.dp),
                ) {
                    items(assets, key = { it.id.value }) { asset ->
                        AssetRow(
                            asset = asset,
                            status = state.statuses[asset.id],
                            selected = asset.id == selectedId,
                            library = library,
                            onClick = { onSelect(asset.id) },
                            onRelink = {
                                relinkTarget = asset.id.value
                                openRelinkPicker()
                            },
                            onRemove = { pendingRemoval = asset },
                        )
                    }
                }
            }
        }
    }

    pendingRemoval?.let { asset ->
        AlertDialog(
            onDismissRequest = { pendingRemoval = null },
            title = { Text("Quitar del proyecto") },
            text = { Text("\"${asset.displayName}\" dejará de estar en este proyecto. El archivo original no se borra.") },
            confirmButton = {
                TextButton(onClick = {
                    library.remove(asset.id)
                    pendingRemoval = null
                }) { Text("Quitar") }
            },
            dismissButton = { TextButton(onClick = { pendingRemoval = null }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun AssetRow(
    asset: AssetRef,
    status: AssetStatus?,
    selected: Boolean,
    library: ProjectMediaLibrary,
    onClick: () -> Unit,
    onRelink: () -> Unit,
    onRemove: () -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(MediaLibraryTestTags.item(asset.id))
            .clickable(onClick = onClick),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(8.dp)) {
            AssetThumbnail(asset = asset, library = library, modifier = Modifier.size(56.dp))
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(asset.displayName, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    text = describeAsset(asset),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (status != null && status != AssetStatus.AVAILABLE) {
                    Text(
                        text = status.label(),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            if (status != null && status != AssetStatus.AVAILABLE) {
                TextButton(onClick = onRelink) { Text("Reconectar") }
            }
            TextButton(onClick = onRemove) { Text("Quitar") }
        }
    }
}

/** Miniatura real del asset (cache en disco desechable). */
@Composable
fun AssetThumbnail(
    asset: AssetRef,
    library: ProjectMediaLibrary,
    modifier: Modifier = Modifier,
    maxPx: Int = 192,
    contentScale: ContentScale = ContentScale.Crop,
) {
    val bitmap by produceState<ImageBitmap?>(initialValue = null, asset.id, asset.fingerprint, maxPx) {
        value = library.thumbnail(asset, maxPx)?.asImageBitmap()
    }
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        modifier = modifier,
    ) {
        val current = bitmap
        if (current != null) {
            Image(bitmap = current, contentDescription = asset.displayName, contentScale = contentScale, modifier = Modifier.fillMaxSize())
        } else {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                Text(
                    text = when (asset.kind) {
                        AssetKind.VIDEO -> "VID"
                        AssetKind.AUDIO -> "AUD"
                        AssetKind.IMAGE -> "IMG"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Refresca los estados al mostrar el panel por primera vez para un proyecto. */
@Composable
fun RefreshAssetStatuses(library: ProjectMediaLibrary) {
    LaunchedEffect(library) { library.refreshStatuses() }
}

fun AssetStatus.label(): String = when (this) {
    AssetStatus.AVAILABLE -> "Disponible"
    AssetStatus.MISSING -> "No encontrado"
    AssetStatus.PERMISSION_LOST -> "Sin permiso de acceso"
    AssetStatus.CORRUPTED -> "Archivo dañado"
    AssetStatus.REPLACED -> "El archivo cambió"
}

fun describeAsset(asset: AssetRef): String {
    val m = asset.metadata
    return buildList {
        m.displaySize?.let { (w, h) -> add("${w}×$h") }
        m.durationUs?.let { add(formatDuration(it)) }
        m.frameRateMilli?.let { add("${"%.2f".format(it / 1000.0).trimEnd('0').trimEnd('.')} fps") }
        m.sampleRateHz?.let { add("${it / 1000.0} kHz".replace(".0 kHz", " kHz")) }
        m.channelCount?.let { add(if (it == 1) "mono" else if (it == 2) "estéreo" else "$it canales") }
        add(formatBytes(asset.fingerprint.sizeBytes))
    }.joinToString(" · ")
}

fun formatDuration(durationUs: Long): String {
    val totalSeconds = durationUs / 1_000_000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds) else "%d:%02d".format(minutes, seconds)
}

fun formatBytes(bytes: Long): String = when {
    bytes >= 1L shl 30 -> "%.1f GB".format(bytes / (1L shl 30).toDouble())
    bytes >= 1L shl 20 -> "%.1f MB".format(bytes / (1L shl 20).toDouble())
    bytes >= 1L shl 10 -> "%.0f KB".format(bytes / (1L shl 10).toDouble())
    else -> "$bytes B"
}

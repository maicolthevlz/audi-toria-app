package com.auditoria.features.mediasource

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.auditoria.core.asset.AssetId
import com.auditoria.core.asset.AssetRef
import com.auditoria.core.project.ProjectDocument

/** Panel base de los workspaces (identidad visual compartida por los tres modos). */
@Composable
fun WorkspacePanel(
    title: String,
    status: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 1.dp,
        modifier = modifier,
    ) {
        Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
            Text(
                text = status,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.tertiary,
                fontWeight = FontWeight.Bold,
            )
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Box(modifier = Modifier.fillMaxSize().padding(top = 12.dp)) { content() }
        }
    }
}

/** Mensaje honesto para un área cuyo motor aún no existe. Sin controles simulados. */
@Composable
fun PendingEngineNotice(text: String, modifier: Modifier = Modifier) {
    Box(contentAlignment = Alignment.Center, modifier = modifier.fillMaxSize()) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/** Vista previa estática real del asset seleccionado (fotograma, imagen o carátula). */
@Composable
fun AssetPreview(
    asset: AssetRef?,
    library: ProjectMediaLibrary,
    emptyText: String,
    modifier: Modifier = Modifier,
) {
    if (asset == null) {
        PendingEngineNotice(emptyText, modifier)
        return
    }
    Column(modifier = modifier.fillMaxSize()) {
        AssetThumbnail(
            asset = asset,
            library = library,
            maxPx = PREVIEW_PX,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxWidth().weight(1f),
        )
        Text(
            text = asset.displayName,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.padding(top = 8.dp),
        )
        Text(
            text = describeAsset(asset),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Selección de asset que sobrevive a rotación; se limpia si el asset deja de existir. */
@Composable
fun rememberAssetSelection(document: ProjectDocument): Pair<AssetRef?, (AssetId) -> Unit> {
    val saved = rememberSaveable(document.id.value) { androidx.compose.runtime.mutableStateOf<String?>(null) }
    val selected = saved.value?.let { document.assets[AssetId(it)] } ?: document.assets.assets.firstOrNull()
    return selected to { id: AssetId -> saved.value = id.value }
}

/** Distribución responsiva común: dos columnas en tablet, apilado en teléfono. */
@Composable
fun WorkspaceLayout(
    modifier: Modifier = Modifier,
    tabletBreakpoint: Dp = 840.dp,
    primary: @Composable (Modifier) -> Unit,
    secondary: @Composable (Modifier) -> Unit,
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize().padding(16.dp)) {
        if (maxWidth >= tabletBreakpoint) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.fillMaxSize()) {
                primary(Modifier.weight(1.5f).fillMaxSize())
                secondary(Modifier.weight(1f).fillMaxSize())
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxSize()) {
                primary(Modifier.weight(1f).fillMaxWidth())
                secondary(Modifier.weight(1f).fillMaxWidth())
            }
        }
    }
}

private const val PREVIEW_PX = 1280

package com.auditoria.modes.video

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.auditoria.core.project.ProjectDocument
import com.auditoria.core.project.VideoContent
import com.auditoria.features.mediasource.AssetPreview
import com.auditoria.features.mediasource.MediaLibraryPanel
import com.auditoria.features.mediasource.PendingEngineNotice
import com.auditoria.features.mediasource.ProjectMediaLibrary
import com.auditoria.features.mediasource.RefreshAssetStatuses
import com.auditoria.features.mediasource.WorkspaceLayout
import com.auditoria.features.mediasource.WorkspacePanel
import com.auditoria.features.mediasource.rememberAssetSelection

@Composable
fun VideoWorkspace(
    document: ProjectDocument,
    library: ProjectMediaLibrary,
    modifier: Modifier = Modifier,
) {
    val content = document.content as? VideoContent ?: return
    val (selected, select) = rememberAssetSelection(document)
    RefreshAssetStatuses(library)

    WorkspaceLayout(
        modifier = modifier.testTag("workspace-video"),
        primary = { panelModifier ->
            Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = panelModifier) {
                WorkspacePanel(
                    title = "Preview",
                    status = "${content.canvas.width}×${content.canvas.height} · ${content.frameRate.toRational().toDouble().fps()} FPS",
                    modifier = Modifier.weight(1f),
                ) {
                    AssetPreview(
                        asset = selected,
                        library = library,
                        emptyText = "Importa video, audio o imágenes para empezar el montaje.",
                    )
                }
                WorkspacePanel(
                    title = "Timeline",
                    status = "PRÓXIMO BLOQUE",
                    modifier = Modifier.fillMaxWidth().height(120.dp),
                ) {
                    PendingEngineNotice("La edición en timeline llega con el Timeline Engine (FASE 8).")
                }
            }
        },
        secondary = { panelModifier ->
            MediaLibraryPanel(
                assets = document.assets.assets,
                library = library,
                selectedId = selected?.id,
                onSelect = select,
                modifier = panelModifier,
            )
        },
    )
}

private fun Double.fps(): String = "%.2f".format(this).trimEnd('0').trimEnd('.')

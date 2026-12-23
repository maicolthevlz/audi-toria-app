package com.auditoria.modes.image

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.auditoria.core.project.ImageContent
import com.auditoria.core.project.ProjectDocument
import com.auditoria.features.mediasource.AssetPreview
import com.auditoria.features.mediasource.MediaLibraryPanel
import com.auditoria.features.mediasource.PendingEngineNotice
import com.auditoria.features.mediasource.ProjectMediaLibrary
import com.auditoria.features.mediasource.RefreshAssetStatuses
import com.auditoria.features.mediasource.WorkspaceLayout
import com.auditoria.features.mediasource.WorkspacePanel
import com.auditoria.features.mediasource.rememberAssetSelection

@Composable
fun ImageWorkspace(
    document: ProjectDocument,
    library: ProjectMediaLibrary,
    modifier: Modifier = Modifier,
) {
    val content = document.content as? ImageContent ?: return
    val (selected, select) = rememberAssetSelection(document)
    RefreshAssetStatuses(library)

    WorkspaceLayout(
        modifier = modifier.testTag("workspace-image"),
        primary = { panelModifier ->
            Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = panelModifier) {
                WorkspacePanel(
                    title = "Vista previa",
                    status = "LIENZO ${content.canvas.width}×${content.canvas.height}",
                    modifier = Modifier.weight(1f),
                ) {
                    AssetPreview(
                        asset = selected,
                        library = library,
                        emptyText = "Importa imágenes para empezar la composición.",
                    )
                }
                WorkspacePanel(
                    title = "Capas",
                    status = "PRÓXIMO BLOQUE",
                    modifier = Modifier.fillMaxWidth().height(120.dp),
                ) {
                    PendingEngineNotice("Las capas y la composición en lienzo llegan con el Visual Engine (FASE 6).")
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

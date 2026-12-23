package com.auditoria.modes.audio

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.auditoria.core.project.AudioContent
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
fun AudioWorkspace(
    document: ProjectDocument,
    library: ProjectMediaLibrary,
    modifier: Modifier = Modifier,
) {
    val content = document.content as? AudioContent ?: return
    val (selected, select) = rememberAssetSelection(document)
    RefreshAssetStatuses(library)

    WorkspaceLayout(
        modifier = modifier.testTag("workspace-audio"),
        primary = { panelModifier ->
            Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = panelModifier) {
                WorkspacePanel(
                    title = "Fuente",
                    status = "${content.sampleRateHz / 1000.0} KHZ · ${if (content.channelCount == 2) "ESTÉREO" else "${content.channelCount} CANALES"}"
                        .replace(".0 KHZ", " KHZ"),
                    modifier = Modifier.weight(1f),
                ) {
                    AssetPreview(
                        asset = selected,
                        library = library,
                        emptyText = "Importa grabaciones o pistas de audio para empezar.",
                    )
                }
                WorkspacePanel(
                    title = "Waveform · Mixer",
                    status = "PRÓXIMO BLOQUE",
                    modifier = Modifier.fillMaxWidth().height(120.dp),
                ) {
                    PendingEngineNotice("La forma de onda, la mezcla y la reproducción llegan con el Audio Engine (FASE 10).")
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

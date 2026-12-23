package com.auditoria.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.auditoria.core.project.ProjectType
import com.auditoria.modes.audio.AudioWorkspace
import com.auditoria.modes.image.ImageWorkspace
import com.auditoria.modes.studio.StudioApp
import com.auditoria.modes.studio.StudioViewModel
import com.auditoria.modes.video.VideoWorkspace

/** Composition root de UI: conecta el shell con los tres modos sin alojar lógica de edición. */
@Composable
internal fun AuditoriaApp(viewModel: StudioViewModel, modifier: Modifier = Modifier) {
    StudioApp(viewModel = viewModel, modifier = modifier) { project, workspaceModifier ->
        val document by project.session.document.collectAsState()
        when (document.type) {
            ProjectType.VIDEO -> VideoWorkspace(document, project.library, workspaceModifier)
            ProjectType.AUDIO -> AudioWorkspace(document, project.library, workspaceModifier)
            ProjectType.IMAGE -> ImageWorkspace(document, project.library, workspaceModifier)
        }
    }
}

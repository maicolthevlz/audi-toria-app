package com.auditoria.modes.studio

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.auditoria.core.project.ProjectId
import com.auditoria.core.project.ProjectSummary
import com.auditoria.core.project.ProjectValidator
import java.text.DateFormat
import java.util.Date

/** Pantalla de un modo sin proyecto abierto: crear o abrir proyectos de ese tipo. */
@Composable
internal fun ModeLobby(
    destination: StudioDestination,
    state: StudioUiState,
    viewModel: StudioViewModel,
    modifier: Modifier = Modifier,
) {
    val type = destination.projectType ?: return
    val projects = state.projects.filter { it.type == type }
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(20.dp)
            .testTag(StudioTestTags.lobby(destination)),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StudioMark(destination = destination, prominent = true)
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(destination.label, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(
                    text = "${projects.size} proyecto${if (projects.size == 1) "" else "s"}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Button(
                onClick = { viewModel.createProject(type) },
                modifier = Modifier.testTag(StudioTestTags.createProject(destination)),
            ) { Text("Nuevo proyecto") }
        }
        state.notice?.let {
            NoticeBanner(notice = it, onDismiss = viewModel::dismissNotice, modifier = Modifier.padding(top = 16.dp))
        }
        Spacer(modifier = Modifier.padding(top = 16.dp))
        ProjectList(
            projects = projects,
            loading = state.loading,
            openProjectId = null,
            viewModel = viewModel,
            emptyText = "No hay proyectos de ${destination.label.lowercase()} todavía.",
        )
    }
}

@Composable
internal fun ProjectList(
    projects: List<ProjectSummary>,
    loading: Boolean,
    openProjectId: ProjectId?,
    viewModel: StudioViewModel,
    emptyText: String,
) {
    if (projects.isEmpty()) {
        Text(
            text = if (loading) "Cargando proyectos…" else emptyText,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.testTag(StudioTestTags.ProjectList),
    ) {
        projects.forEach { project ->
            ProjectRow(project = project, isOpen = project.id == openProjectId, viewModel = viewModel)
        }
    }
}

private enum class PendingAction { RENAME, DELETE }

@Composable
private fun ProjectRow(
    project: ProjectSummary,
    isOpen: Boolean,
    viewModel: StudioViewModel,
) {
    var menuOpen by remember { mutableStateOf(false) }
    var pending by rememberSaveable { mutableStateOf<PendingAction?>(null) }
    val destination = StudioDestination.of(project.type)

    Surface(
        shape = MaterialTheme.shapes.large,
        color = if (isOpen) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(StudioTestTags.projectRow(project.id.value))
            .clickable { viewModel.openProject(project.id) },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 14.dp, top = 10.dp, bottom = 10.dp)) {
            StudioMark(destination = destination)
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(project.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    text = buildString {
                        append(destination.label)
                        append(" · ")
                        append(project.assetCount)
                        append(if (project.assetCount == 1) " archivo" else " archivos")
                        append(" · ")
                        append(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(project.modifiedAtEpochMs)))
                        if (isOpen) append(" · abierto")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box {
                TextButton(onClick = { menuOpen = true }) { Text("Opciones") }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(text = { Text("Renombrar") }, onClick = {
                        menuOpen = false
                        pending = PendingAction.RENAME
                    })
                    DropdownMenuItem(text = { Text("Duplicar") }, onClick = {
                        menuOpen = false
                        viewModel.duplicateProject(project.id)
                    })
                    DropdownMenuItem(text = { Text("Eliminar") }, onClick = {
                        menuOpen = false
                        pending = PendingAction.DELETE
                    })
                }
            }
        }
    }

    when (pending) {
        PendingAction.RENAME -> RenameDialog(
            initial = project.name,
            onConfirm = { name ->
                viewModel.renameProject(project.id, name)
                pending = null
            },
            onDismiss = { pending = null },
        )
        PendingAction.DELETE -> AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("Eliminar proyecto") },
            text = {
                Text("Se eliminará \"${project.name}\" y su historial de guardado. Tus archivos de media originales no se tocan.")
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteProject(project.id)
                    pending = null
                }) { Text("Eliminar") }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("Cancelar") } },
        )
        null -> Unit
    }
}

@Composable
private fun RenameDialog(initial: String, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(initial) }
    val error = ProjectValidator.nameError(name.trim())
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Renombrar proyecto") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                isError = error != null,
                supportingText = { if (error != null) Text("Escribe un nombre (máx. ${ProjectValidator.MAX_NAME_LENGTH} caracteres)") },
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = { TextButton(enabled = error == null, onClick = { onConfirm(name) }) { Text("Guardar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

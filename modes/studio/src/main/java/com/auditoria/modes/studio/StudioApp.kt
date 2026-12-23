package com.auditoria.modes.studio

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.auditoria.core.project.SaveState

private val NavigationDestinations = StudioDestination.entries

/**
 * Studio Shell: navegación entre modos, catálogo de proyectos y estado de guardado.
 * El contenido de edición de cada modo lo aporta la composición raíz vía [workspaceContent].
 */
@Composable
fun StudioApp(
    viewModel: StudioViewModel,
    modifier: Modifier = Modifier,
    workspaceContent: @Composable (OpenProject, Modifier) -> Unit,
) {
    val navigator = rememberStudioNavigator()
    val current = navigator.currentDestination
    val state by viewModel.state.collectAsState()
    val openProject by viewModel.openProject.collectAsState()

    BackHandler(enabled = current != StudioDestination.Home) {
        navigator.navigateBack()
    }

    // Al abrir/crear un proyecto se navega a su modo (una sola vez por proyecto; sobrevive a rotaciones).
    val openId = openProject?.session?.id?.value
    var navigatedFor by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(openId) {
        val project = openProject ?: return@LaunchedEffect
        if (navigatedFor == openId) return@LaunchedEffect
        navigatedFor = openId
        navigator.navigateTo(StudioDestination.of(project.session.document.value.type))
    }
    // Al volver a primer plano: los archivos pudieron moverse o perder permisos.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        openProject?.library?.refreshStatuses()
    }

    val shell = StudioShellState(current, state, openProject)
    val actions = StudioShellActions(
        select = navigator::navigateTo,
        viewModel = viewModel,
    )

    Surface(modifier = modifier.fillMaxSize()) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            if (maxWidth >= 720.dp) {
                Row(modifier = Modifier.fillMaxSize()) {
                    StudioRail(current = current, onSelect = navigator::navigateTo)
                    VerticalDivider()
                    StudioScaffold(shell, actions, showBottomNavigation = false, workspaceContent, Modifier.weight(1f))
                }
            } else {
                StudioScaffold(shell, actions, showBottomNavigation = true, workspaceContent)
            }
        }
    }
}

internal data class StudioShellState(
    val current: StudioDestination,
    val ui: StudioUiState,
    val openProject: OpenProject?,
) {
    /** El proyecto abierto pertenece al modo visible. */
    val workspaceProject: OpenProject?
        get() = openProject?.takeIf { current.projectType == it.session.document.value.type }
}

internal class StudioShellActions(
    val select: (StudioDestination) -> Unit,
    val viewModel: StudioViewModel,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StudioScaffold(
    shell: StudioShellState,
    actions: StudioShellActions,
    showBottomNavigation: Boolean,
    workspaceContent: @Composable (OpenProject, Modifier) -> Unit,
    modifier: Modifier = Modifier,
) {
    val current = shell.current
    val project = shell.workspaceProject
    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        val title = when {
                            current == StudioDestination.Home -> "Audi-toria"
                            project != null -> project.session.document.collectAsState().value.header.name
                            else -> current.label
                        }
                        Text(text = title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            text = when {
                                current == StudioDestination.Home -> "Video. Audio. Imagen. Un solo estudio."
                                project != null -> "Proyecto de ${current.label.lowercase()}"
                                else -> "Elige o crea un proyecto"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                navigationIcon = {
                    if (current != StudioDestination.Home) {
                        TextButton(
                            onClick = { actions.select(StudioDestination.Home) },
                            modifier = Modifier.testTag(StudioTestTags.BackToHome),
                        ) { Text("Inicio") }
                    }
                },
                actions = {
                    if (project != null) {
                        SaveStatusChip(project)
                        TextButton(onClick = { actions.viewModel.closeProject() }) { Text("Cerrar") }
                    } else {
                        StatusChip(
                            text = when (current) {
                                StudioDestination.Home -> "${shell.ui.projects.size} proyectos"
                                else -> "Sin proyecto"
                            },
                        )
                    }
                },
            )
        },
        bottomBar = {
            if (showBottomNavigation) StudioBottomBar(current = current, onSelect = actions.select)
        },
    ) { contentPadding ->
        StudioContent(shell, actions, contentPadding, workspaceContent)
    }
}

@Composable
private fun SaveStatusChip(project: OpenProject) {
    val saveState by project.session.saveState.collectAsState()
    val (text, isError) = when (val s = saveState) {
        is SaveState.Saved -> "Guardado" to false
        SaveState.Pending -> "Cambios sin guardar" to false
        SaveState.Saving -> "Guardando…" to false
        is SaveState.Failed -> "Error al guardar" to true
    }
    StatusChip(text = text, isError = isError, modifier = Modifier.testTag(StudioTestTags.SaveStatus))
}

@Composable
private fun StatusChip(text: String, modifier: Modifier = Modifier, isError: Boolean = false) {
    Surface(
        color = if (isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
        contentColor = if (isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface,
        shape = MaterialTheme.shapes.small,
        modifier = modifier.padding(end = 8.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun StudioContent(
    shell: StudioShellState,
    actions: StudioShellActions,
    contentPadding: PaddingValues,
    workspaceContent: @Composable (OpenProject, Modifier) -> Unit,
) {
    val contentModifier = Modifier
        .fillMaxSize()
        .padding(contentPadding)

    val project = shell.workspaceProject
    when {
        shell.current == StudioDestination.Home -> StudioHome(
            state = shell.ui,
            openProject = shell.openProject,
            onOpenMode = actions.select,
            viewModel = actions.viewModel,
            modifier = contentModifier,
        )
        project != null -> workspaceContent(project, contentModifier)
        else -> ModeLobby(
            destination = shell.current,
            state = shell.ui,
            viewModel = actions.viewModel,
            modifier = contentModifier,
        )
    }
}

@Composable
private fun StudioBottomBar(
    current: StudioDestination,
    onSelect: (StudioDestination) -> Unit,
) {
    NavigationBar {
        NavigationDestinations.forEach { destination ->
            NavigationBarItem(
                selected = current == destination,
                onClick = { onSelect(destination) },
                icon = { StudioMark(destination = destination) },
                label = { Text(destination.label) },
                modifier = Modifier.testTag(StudioTestTags.navigation(destination)),
            )
        }
    }
}

@Composable
private fun StudioRail(
    current: StudioDestination,
    onSelect: (StudioDestination) -> Unit,
) {
    NavigationRail(
        header = {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(top = 12.dp),
            ) {
                StudioMark(destination = StudioDestination.Home, prominent = true)
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "AUDI-TORIA",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                )
            }
        },
    ) {
        Spacer(modifier = Modifier.weight(1f))
        NavigationDestinations.forEach { destination ->
            NavigationRailItem(
                selected = current == destination,
                onClick = { onSelect(destination) },
                icon = { StudioMark(destination = destination) },
                label = { Text(destination.label) },
                modifier = Modifier.testTag(StudioTestTags.navigation(destination)),
            )
        }
        Spacer(modifier = Modifier.weight(1f))
    }
}

@Composable
internal fun StudioMark(
    destination: StudioDestination,
    prominent: Boolean = false,
) {
    val size = if (prominent) 44.dp else 32.dp
    Surface(
        modifier = Modifier.size(size),
        shape = CircleShape,
        color = destinationAccent(destination),
        contentColor = MaterialTheme.colorScheme.onPrimary,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = destination.mark,
                style = if (prominent) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun destinationAccent(destination: StudioDestination): Color = when (destination) {
    StudioDestination.Home -> MaterialTheme.colorScheme.primary
    StudioDestination.Video -> MaterialTheme.colorScheme.tertiary
    StudioDestination.Audio -> MaterialTheme.colorScheme.secondary
    StudioDestination.Image -> MaterialTheme.colorScheme.primaryContainer
}

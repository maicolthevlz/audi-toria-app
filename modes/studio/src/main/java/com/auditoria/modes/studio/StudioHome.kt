package com.auditoria.modes.studio

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private data class ModeCardModel(
    val destination: StudioDestination,
    val eyebrow: String,
    val description: String,
)

private val ModeCards = listOf(
    ModeCardModel(
        destination = StudioDestination.Video,
        eyebrow = "MONTAJE VISUAL",
        description = "Proyectos que combinan video, audio e imágenes.",
    ),
    ModeCardModel(
        destination = StudioDestination.Audio,
        eyebrow = "ESTUDIO SONORO",
        description = "Proyectos centrados en grabaciones y pistas de audio.",
    ),
    ModeCardModel(
        destination = StudioDestination.Image,
        eyebrow = "COMPOSICIÓN",
        description = "Proyectos de imagen sobre un lienzo.",
    ),
)

@Composable
internal fun StudioHome(
    state: StudioUiState,
    openProject: OpenProject?,
    onOpenMode: (StudioDestination) -> Unit,
    viewModel: StudioViewModel,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .testTag(StudioTestTags.HomeScreen),
    ) {
        val tabletLayout = maxWidth >= 720.dp

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = if (tabletLayout) 32.dp else 20.dp, vertical = 24.dp),
        ) {
            Text(
                text = "Tu estudio creativo",
                style = if (tabletLayout) MaterialTheme.typography.displaySmall else MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "Crea un proyecto en cualquier modo. Todo se guarda solo, en tu dispositivo y sin conexión.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )

            state.notice?.let { notice ->
                NoticeBanner(notice = notice, onDismiss = viewModel::dismissNotice, modifier = Modifier.padding(top = 20.dp))
            }

            Spacer(modifier = Modifier.height(24.dp))

            if (tabletLayout) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.fillMaxWidth()) {
                    ModeCards.forEach { card ->
                        ModeCard(
                            model = card,
                            projectCount = state.projects.count { it.type == card.destination.projectType },
                            onClick = { onOpenMode(card.destination) },
                            modifier = Modifier.weight(1f),
                            minimumHeight = 200.dp,
                        )
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    ModeCards.forEach { card ->
                        ModeCard(
                            model = card,
                            projectCount = state.projects.count { it.type == card.destination.projectType },
                            onClick = { onOpenMode(card.destination) },
                            modifier = Modifier.fillMaxWidth(),
                            minimumHeight = 132.dp,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(28.dp))
            Text(
                text = "PROYECTOS RECIENTES",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold,
            )
            Spacer(modifier = Modifier.height(10.dp))
            ProjectList(
                projects = state.projects,
                loading = state.loading,
                openProjectId = openProject?.session?.id,
                viewModel = viewModel,
                emptyText = "Aún no hay proyectos. Elige un modo para crear el primero.",
            )
        }
    }
}

@Composable
internal fun NoticeBanner(notice: String, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        shape = MaterialTheme.shapes.large,
        modifier = modifier
            .fillMaxWidth()
            .testTag(StudioTestTags.Notice),
    ) {
        Row(modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp)) {
            Text(
                text = notice,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier
                    .weight(1f)
                    .padding(top = 10.dp),
            )
            TextButton(onClick = onDismiss) { Text("Entendido") }
        }
    }
}

@Composable
private fun ModeCard(
    model: ModeCardModel,
    projectCount: Int,
    onClick: () -> Unit,
    minimumHeight: Dp,
    modifier: Modifier = Modifier,
) {
    ElevatedCard(
        onClick = onClick,
        colors = CardDefaults.elevatedCardColors(containerColor = cardColor(model.destination)),
        modifier = modifier
            .heightIn(min = minimumHeight)
            .testTag(StudioTestTags.homeCard(model.destination)),
    ) {
        Column(
            verticalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = minimumHeight)
                .padding(20.dp),
        ) {
            Column {
                Text(
                    text = model.eyebrow,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = model.destination.label,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 6.dp),
                )
                Text(
                    text = model.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            Text(
                text = when (projectCount) {
                    0 -> "Crear proyecto"
                    1 -> "1 proyecto · Abrir"
                    else -> "$projectCount proyectos · Abrir"
                },
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 16.dp),
            )
        }
    }
}

@Composable
private fun cardColor(destination: StudioDestination): Color = when (destination) {
    StudioDestination.Video -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.45f)
    StudioDestination.Audio -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
    StudioDestination.Image -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
    StudioDestination.Home -> MaterialTheme.colorScheme.surfaceContainer
}

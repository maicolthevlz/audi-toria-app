package com.auditoria.modes.studio

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.auditoria.core.project.ProjectType

enum class StudioDestination(
    val label: String,
    val mark: String,
    val projectType: ProjectType?,
) {
    Home(label = "Inicio", mark = "A", projectType = null),
    Video(label = "Video", mark = "V", projectType = ProjectType.VIDEO),
    Audio(label = "Audio", mark = "A", projectType = ProjectType.AUDIO),
    Image(label = "Imagen", mark = "I", projectType = ProjectType.IMAGE),
    ;

    companion object {
        fun of(type: ProjectType): StudioDestination = entries.first { it.projectType == type }
    }
}

@Stable
class StudioNavigator(
    initialDestination: StudioDestination = StudioDestination.Home,
) {
    var currentDestination by mutableStateOf(initialDestination)
        private set

    fun navigateTo(destination: StudioDestination) {
        currentDestination = destination
    }

    fun navigateBack(): Boolean {
        if (currentDestination == StudioDestination.Home) return false
        currentDestination = StudioDestination.Home
        return true
    }

    companion object {
        val Saver = Saver<StudioNavigator, String>(
            save = { it.currentDestination.name },
            restore = { saved ->
                StudioDestination.entries
                    .firstOrNull { it.name == saved }
                    ?.let(::StudioNavigator)
            },
        )
    }
}

@Composable
internal fun rememberStudioNavigator(): StudioNavigator =
    rememberSaveable(saver = StudioNavigator.Saver) { StudioNavigator() }

object StudioTestTags {
    const val HomeScreen = "studio-home"
    const val HomeNavigation = "nav-home"
    const val BackToHome = "back-to-home"
    const val SaveStatus = "save-status"
    const val Notice = "studio-notice"
    const val ProjectList = "project-list"

    fun homeCard(destination: StudioDestination): String =
        "home-mode-${destination.name.lowercase()}"

    fun navigation(destination: StudioDestination): String =
        "nav-${destination.name.lowercase()}"

    fun lobby(destination: StudioDestination): String =
        "lobby-${destination.name.lowercase()}"

    fun createProject(destination: StudioDestination): String =
        "create-${destination.name.lowercase()}"

    fun projectRow(id: String): String = "project-$id"
}

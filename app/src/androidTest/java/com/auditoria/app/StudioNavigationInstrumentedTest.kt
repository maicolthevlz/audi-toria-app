package com.auditoria.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.auditoria.modes.studio.StudioDestination
import com.auditoria.modes.studio.StudioTestTags
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Flujo real de extremo a extremo: crear un proyecto en cada modo, abrir su workspace,
 * comprobar que se persistió en disco y que aparece en el catálogo de Inicio.
 */
@RunWith(AndroidJUnit4::class)
class StudioNavigationInstrumentedTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private val projectsDir: File
        get() = File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "projects")

    @Test
    fun createsProjectInEveryModeAndPersistsIt() {
        val before = projectsDir.listFiles()?.size ?: 0

        createProject(StudioDestination.Video, "workspace-video")
        createProject(StudioDestination.Audio, "workspace-audio")
        createProject(StudioDestination.Image, "workspace-image")

        // Persistencia real: cada proyecto tiene su documento principal en filesDir.
        val after = projectsDir.listFiles().orEmpty()
        assert(after.size == before + 3) { "expected ${before + 3} project dirs, got ${after.size}" }
        assert(after.all { File(it, "project.auditoria").exists() })

        composeRule.onNodeWithTag(StudioTestTags.ProjectList).performScrollTo().assertIsDisplayed()
    }

    private fun createProject(destination: StudioDestination, workspaceTag: String) {
        composeRule.onNodeWithTag(StudioTestTags.homeCard(destination)).performScrollTo().performClick()
        composeRule.onNodeWithTag(StudioTestTags.lobby(destination)).assertIsDisplayed()
        composeRule.onNodeWithTag(StudioTestTags.createProject(destination)).performClick()

        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodes(hasTestTag(workspaceTag)).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(workspaceTag).assertIsDisplayed()
        composeRule.onNodeWithTag(StudioTestTags.SaveStatus).assertIsDisplayed()
        composeRule.onNodeWithText("Importar").assertIsDisplayed()

        composeRule.onNodeWithTag(StudioTestTags.BackToHome).performClick()
        composeRule.onNodeWithTag(StudioTestTags.HomeScreen).assertIsDisplayed()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(hasText("abierto", substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
    }
}

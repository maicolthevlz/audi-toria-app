package com.auditoria.modes.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StudioNavigatorTest {

    @Test
    fun startsAtHome() {
        assertEquals(StudioDestination.Home, StudioNavigator().currentDestination)
    }

    @Test
    fun opensEveryMode() {
        val navigator = StudioNavigator()

        listOf(
            StudioDestination.Video,
            StudioDestination.Audio,
            StudioDestination.Image,
        ).forEach { destination ->
            navigator.navigateTo(destination)
            assertEquals(destination, navigator.currentDestination)
        }
    }

    @Test
    fun everyProjectTypeHasItsDestination() {
        com.auditoria.core.project.ProjectType.entries.forEach { type ->
            assertEquals(type, StudioDestination.of(type).projectType)
        }
        assertEquals(null, StudioDestination.Home.projectType)
    }

    @Test
    fun backFromWorkspaceReturnsHome() {
        val navigator = StudioNavigator(StudioDestination.Audio)

        assertTrue(navigator.navigateBack())
        assertEquals(StudioDestination.Home, navigator.currentDestination)
        assertFalse(navigator.navigateBack())
    }
}

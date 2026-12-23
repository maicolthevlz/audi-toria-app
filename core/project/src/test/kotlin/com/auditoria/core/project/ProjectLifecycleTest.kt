package com.auditoria.core.project

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectLifecycleTest {

    private var now = 100L
    private val lifecycle = ProjectLifecycle(appVersion = "1.0", clock = { now })

    @Test
    fun createsValidDocumentForEveryType() {
        ProjectType.entries.forEach { type ->
            val doc = lifecycle.create(type, "  Nombre  ")
            assertEquals("Nombre", doc.header.name)
            assertEquals(type, doc.content.projectType)
            assertEquals(0L, doc.header.revision)
            assertEquals(1, doc.schemaVersion)
            assertTrue(ProjectValidator.validate(doc).isEmpty())
        }
    }

    @Test
    fun renameBumpsRevisionAndIgnoresNoop() {
        val doc = lifecycle.create(ProjectType.VIDEO, "A")
        now = 200
        val renamed = lifecycle.rename(doc, "B")
        assertEquals(1L, renamed.header.revision)
        assertEquals(200L, renamed.header.modifiedAtEpochMs)
        assertSame(renamed, lifecycle.rename(renamed, "B"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsBlankName() {
        lifecycle.create(ProjectType.IMAGE, "   ")
    }

    @Test
    fun duplicateHasNewIdentityAndSameContent() {
        val doc = lifecycle.touch(lifecycle.create(ProjectType.AUDIO, "Original"))
        val copy = lifecycle.duplicate(doc, "Copia")
        assertNotEquals(doc.id, copy.id)
        assertEquals(0L, copy.header.revision)
        assertEquals(doc.content, copy.content)
        assertEquals(doc.assets, copy.assets)
    }

    @Test
    fun defaultNameSkipsExisting() {
        assertEquals("Video 3", lifecycle.defaultName(ProjectType.VIDEO, listOf("Video 1", "Video 2")))
        assertEquals("Imagen 1", lifecycle.defaultName(ProjectType.IMAGE, emptyList()))
    }

    @Test
    fun projectTypeAcceptance() {
        assertTrue(ProjectType.VIDEO.acceptedAssetKinds.size == 3)
        assertEquals(setOf(com.auditoria.core.asset.AssetKind.AUDIO), ProjectType.AUDIO.acceptedAssetKinds)
        assertEquals(setOf(com.auditoria.core.asset.AssetKind.IMAGE), ProjectType.IMAGE.acceptedAssetKinds)
    }
}

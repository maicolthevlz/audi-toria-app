package com.auditoria.features.mediasource

import com.auditoria.core.asset.AssetId
import com.auditoria.core.asset.AssetLibrary
import com.auditoria.core.asset.Fingerprint
import com.auditoria.core.asset.MediaLocation
import com.auditoria.core.asset.StorageProvider
import com.auditoria.core.project.ProjectType
import org.junit.Assert.assertEquals
import org.junit.Test

class ImportPlannerTest {

    private var counter = 0
    private val planner = ImportPlanner(clock = { 42L }, newId = { AssetId("id-${counter++}") })

    private fun candidate(name: String, mime: String?, hash: String = name, failure: String? = null) = ImportCandidate(
        location = MediaLocation(StorageProvider.SAF, "content://docs/$name"),
        displayName = name,
        mimeType = mime,
        fingerprint = Fingerprint(sizeBytes = 10, headSha256 = hash),
        metadata = null,
        failure = failure,
    )

    @Test
    fun importsAcceptedKindsAndRejectsOthers() {
        val report = planner.plan(
            ProjectType.AUDIO,
            AssetLibrary.EMPTY,
            listOf(candidate("a.mp3", "audio/mpeg"), candidate("v.mp4", "video/mp4"), candidate("d.pdf", "application/pdf")),
        )
        assertEquals(listOf("a.mp3"), report.imported.map { it.displayName })
        assertEquals(listOf("v.mp4", "d.pdf"), report.rejected.map { it.first })
    }

    @Test
    fun deduplicatesAgainstProjectAndWithinBatch() {
        val first = planner.plan(ProjectType.VIDEO, AssetLibrary.EMPTY, listOf(candidate("a.mp4", "video/mp4")))
        val library = AssetLibrary(first.imported)

        val report = planner.plan(
            ProjectType.VIDEO,
            library,
            listOf(
                candidate("a.mp4", "video/mp4"),
                candidate("b.png", "image/png"),
                candidate("b-copy.png", "image/png", hash = "b.png"),
            ),
        )
        assertEquals(listOf("b.png"), report.imported.map { it.displayName })
        assertEquals(listOf("a.mp4", "b-copy.png"), report.duplicates)
    }

    @Test
    fun failuresAreReportedNotImported() {
        val report = planner.plan(ProjectType.IMAGE, AssetLibrary.EMPTY, listOf(candidate("x.jpg", "image/jpeg", failure = "sin permiso")))
        assertEquals(listOf("x.jpg" to "sin permiso"), report.rejected)
        assertEquals("x.jpg: sin permiso", report.summary())
    }

    @Test
    fun pickerMimeTypesFollowProjectType() {
        assertEquals(listOf("audio/*", "image/*", "video/*"), ProjectType.VIDEO.pickerMimeTypes().toList())
        assertEquals(listOf("audio/*"), ProjectType.AUDIO.pickerMimeTypes().toList())
        assertEquals(listOf("image/*"), ProjectType.IMAGE.pickerMimeTypes().toList())
    }
}

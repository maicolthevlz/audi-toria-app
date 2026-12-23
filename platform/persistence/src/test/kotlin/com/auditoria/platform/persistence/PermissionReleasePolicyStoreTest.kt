package com.auditoria.platform.persistence

import com.auditoria.core.asset.AssetId
import com.auditoria.core.asset.AssetKind
import com.auditoria.core.asset.AssetRef
import com.auditoria.core.asset.Fingerprint
import com.auditoria.core.asset.MediaLocation
import com.auditoria.core.asset.StorageProvider
import com.auditoria.core.project.LoadResult
import com.auditoria.core.project.PermissionReleasePolicy
import com.auditoria.core.project.ProjectDocument
import com.auditoria.core.project.ProjectLifecycle
import com.auditoria.core.project.ProjectType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** La política contra el almacén real: proyectos en disco, incluido uno dañado. */
class PermissionReleasePolicyStoreTest {

    @get:Rule
    val temp = TemporaryFolder()

    private var now = 1_000L
    private val lifecycle = ProjectLifecycle(appVersion = "test", clock = { now })

    private fun store() = FileProjectStore(temp.root, clock = { now++ })

    private fun saf(n: Int) = MediaLocation(StorageProvider.SAF, "content://media/$n")

    private fun ProjectDocument.withAsset(n: Int): ProjectDocument = lifecycle.touch(
        copy(
            assets = assets.add(
                AssetRef(
                    id = AssetId("asset-$n"),
                    kind = AssetKind.VIDEO,
                    displayName = "clip$n.mp4",
                    mimeType = "video/mp4",
                    location = saf(n),
                    fingerprint = Fingerprint(sizeBytes = 100L + n, headSha256 = "h$n"),
                    importedAtEpochMs = now,
                ),
            ),
        ),
    )

    @Test
    fun keepsUrisOfSavedProjectsAndReleasesTheRest() {
        val store = store()
        store.save(lifecycle.create(ProjectType.VIDEO, "Otro").withAsset(1))
        val open = lifecycle.create(ProjectType.VIDEO, "Abierto").withAsset(2)
        store.save(open)

        val releasable = PermissionReleasePolicy(store).releasable(listOf(saf(1), saf(2), saf(3)), open)

        assertEquals(setOf(saf(3)), releasable)
    }

    @Test
    fun damagedProjectOnDiskReleasesNothing() {
        val store = store()
        val broken = lifecycle.create(ProjectType.VIDEO, "Roto").withAsset(1)
        store.save(broken)
        // Sin snapshots válidos: el proyecto queda ilegible y no se puede saber qué URIs usa.
        File(temp.root, "projects/${broken.id.value}/${FileProjectStore.MAIN_FILE}").writeText("basura")
        val open = lifecycle.create(ProjectType.VIDEO, "Abierto")

        assertTrue(PermissionReleasePolicy(store).releasable(listOf(saf(3)), open).isEmpty())
    }

    @Test
    fun deletingAProjectFreesOnlyTheUrisNoOtherProjectUses() {
        val store = store()
        val deleted = lifecycle.create(ProjectType.VIDEO, "Borrado").withAsset(1).withAsset(2)
        store.save(deleted)
        store.save(lifecycle.create(ProjectType.VIDEO, "Otro").withAsset(2))
        val open = lifecycle.create(ProjectType.VIDEO, "Abierto").withAsset(1) // solo en memoria
        val candidates = PermissionReleasePolicy.safLocationsOf((store.load(deleted.id) as LoadResult.Loaded).document)

        store.delete(deleted.id)
        val policy = PermissionReleasePolicy(store)

        // saf(2) la usa otro proyecto en disco; saf(1), el documento abierto aún sin guardar.
        assertTrue(policy.releasable(candidates, open).isEmpty())
        assertEquals(setOf(saf(1)), policy.releasable(candidates, null))
    }
}

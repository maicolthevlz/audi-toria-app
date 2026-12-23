package com.auditoria.core.project

import com.auditoria.core.asset.AssetId
import com.auditoria.core.asset.AssetKind
import com.auditoria.core.asset.AssetRef
import com.auditoria.core.asset.Fingerprint
import com.auditoria.core.asset.MediaLocation
import com.auditoria.core.asset.StorageProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionReleasePolicyTest {

    /** Almacén en memoria; [results] permite forzar cargas que no devuelven Loaded. */
    private class FakeStore : ProjectStore {
        val documents = linkedMapOf<ProjectId, ProjectDocument>()
        val results = mutableMapOf<ProjectId, LoadResult>()
        val unreadable = mutableListOf<UnreadableProject>()
        var failList = false

        override fun list(): ProjectListing {
            if (failList) throw ProjectStoreException("almacén no disponible")
            val ids = documents.keys + results.keys
            return ProjectListing(
                projects = ids.map { id ->
                    documents[id]?.let { ProjectSummary.of(it) }
                        ?: ProjectSummary(id, ProjectType.VIDEO, "?", 0, 0, 0)
                },
                recovered = emptyList(),
                unreadable = unreadable.toList(),
            )
        }

        override fun load(id: ProjectId): LoadResult =
            results[id] ?: documents[id]?.let { LoadResult.Loaded(it, LoadSource.PRIMARY) } ?: LoadResult.NotFound

        override fun save(document: ProjectDocument) {
            documents[document.id] = document
        }

        override fun delete(id: ProjectId) {
            documents.remove(id)
        }

        override fun exists(id: ProjectId) = id in documents
        override fun lastOpenedProject(): ProjectId? = null
        override fun setLastOpenedProject(id: ProjectId?) = Unit
    }

    private val lifecycle = ProjectLifecycle(appVersion = "t", clock = { 0L })
    private val store = FakeStore()
    private val policy = PermissionReleasePolicy(store)

    private fun saf(n: Int) = MediaLocation(StorageProvider.SAF, "content://media/$n")

    private fun ProjectDocument.withAsset(location: MediaLocation, n: Int = location.hashCode()): ProjectDocument =
        copy(
            assets = assets.add(
                AssetRef(
                    id = AssetId("asset-$n"),
                    kind = AssetKind.VIDEO,
                    displayName = "clip$n.mp4",
                    mimeType = "video/mp4",
                    location = location,
                    fingerprint = Fingerprint(sizeBytes = 100, headSha256 = "h$n"),
                    importedAtEpochMs = 0,
                ),
            ),
        )

    private fun project(name: String) = lifecycle.create(ProjectType.VIDEO, name)

    @Test
    fun uriUsedByAnotherProjectIsKept() {
        store.save(project("Otro").withAsset(saf(1)))
        val open = project("Abierto")

        assertTrue(policy.releasable(listOf(saf(1)), open).isEmpty())
    }

    @Test
    fun uriUsedByUnsavedOpenDocumentIsKept() {
        val open = project("Abierto")
        store.save(open)
        val edited = open.withAsset(saf(1)) // solo en memoria: el autosave aún no corrió

        assertTrue(policy.releasable(listOf(saf(1)), edited).isEmpty())
    }

    @Test
    fun uriStillOnDiskForOpenProjectIsKept() {
        // Quitado en memoria pero no guardado: si la app muere, el disco aún lo referencia.
        val open = project("Abierto").withAsset(saf(1))
        store.save(open)
        val edited = open.copy(assets = open.assets.remove(open.assets.assets.single().id))

        assertTrue(policy.releasable(listOf(saf(1)), edited).isEmpty())
    }

    @Test
    fun unusedUriIsReleased() {
        store.save(project("Otro").withAsset(saf(1)))
        val open = project("Abierto").withAsset(saf(2))
        store.save(open)

        assertEquals(setOf(saf(3)), policy.releasable(listOf(saf(1), saf(2), saf(3)), open))
    }

    @Test
    fun unusedUriIsReleasedWithoutOpenDocument() {
        assertEquals(setOf(saf(3)), policy.releasable(listOf(saf(3)), null))
    }

    @Test
    fun nonSafLocationsAreNeverReleased() {
        val appPrivate = MediaLocation(StorageProvider.APP_PRIVATE, "work/clip.mp4")

        assertTrue(policy.releasable(listOf(appPrivate), project("Abierto")).isEmpty())
    }

    @Test
    fun unreadableProjectInListingReleasesNothing() {
        store.unreadable += UnreadableProject(ProjectId("roto"), "dañado")

        assertTrue(policy.releasable(listOf(saf(3)), project("Abierto")).isEmpty())
    }

    @Test
    fun loadOtherThanLoadedReleasesNothing() {
        for (result in listOf(
            LoadResult.NotFound,
            LoadResult.FutureVersion(99),
            LoadResult.Unrecoverable("no se pudo leer"),
        )) {
            store.results.clear()
            store.results[ProjectId("raro")] = result

            assertTrue("$result", policy.releasable(listOf(saf(3)), project("Abierto")).isEmpty())
        }
    }

    @Test
    fun storeFailureReleasesNothing() {
        store.failList = true

        assertTrue(policy.releasable(listOf(saf(3)), project("Abierto")).isEmpty())
    }

    @Test
    fun duplicateByLocationCandidateIsKept() {
        // El usuario volvió a elegir un archivo que el proyecto ya tiene: el planner lo marca como
        // duplicado y no lo importa, pero el asset existente sigue necesitando el permiso.
        val open = project("Abierto").withAsset(saf(1))

        assertEquals(setOf(saf(2)), policy.releasable(listOf(saf(1), saf(2)), open))
    }

    @Test
    fun safLocationsOfCollectsOnlySafLocationsOfAllDocuments() {
        val appPrivate = MediaLocation(StorageProvider.APP_PRIVATE, "work/clip.mp4")
        val onDisk = project("Borrado").withAsset(saf(1), 1).withAsset(appPrivate, 2)
        // La versión en memoria del mismo proyecto puede tener assets que el disco aún no tiene.
        val inMemory = onDisk.withAsset(saf(3), 3)

        assertEquals(
            setOf(saf(1), saf(3)),
            PermissionReleasePolicy.safLocationsOf(onDisk, null, inMemory),
        )
        assertTrue(PermissionReleasePolicy.safLocationsOf(null).isEmpty())
    }

    @Test
    fun deletedProjectUrisBecomeReleasableUnlessAnotherProjectUsesThem() {
        val deleted = project("Borrado").withAsset(saf(1), 1).withAsset(saf(2), 2)
        store.save(deleted)
        store.save(project("Otro").withAsset(saf(2), 2))
        val candidates = PermissionReleasePolicy.safLocationsOf(deleted)

        // Mientras exista, sus propias URIs lo mantienen todo.
        assertTrue(policy.releasable(candidates, null).isEmpty())

        store.delete(deleted.id)
        assertEquals(setOf(saf(1)), policy.releasable(candidates, null))
    }
}

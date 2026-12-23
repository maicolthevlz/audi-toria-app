package com.auditoria.platform.persistence

import com.auditoria.core.asset.AssetId
import com.auditoria.core.asset.AssetKind
import com.auditoria.core.asset.AssetRef
import com.auditoria.core.asset.Fingerprint
import com.auditoria.core.asset.MediaLocation
import com.auditoria.core.asset.StorageProvider
import com.auditoria.core.project.LoadResult
import com.auditoria.core.project.LoadSource
import com.auditoria.core.project.ProjectCodec
import com.auditoria.core.project.ProjectDocument
import com.auditoria.core.project.ProjectId
import com.auditoria.core.project.ProjectLifecycle
import com.auditoria.core.project.ProjectStoreException
import com.auditoria.core.project.ProjectType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FileProjectStoreTest {

    @get:Rule
    val temp = TemporaryFolder()

    private var now = 1_000L
    private val lifecycle = ProjectLifecycle(appVersion = "test", clock = { now })

    private fun store(root: File = temp.root) = FileProjectStore(root, clock = { now++ })

    private fun projectDir(id: ProjectId) = File(temp.root, "projects/${id.value}")
    private fun mainFile(id: ProjectId) = File(projectDir(id), FileProjectStore.MAIN_FILE)

    private fun withAsset(doc: ProjectDocument, n: Int): ProjectDocument = lifecycle.touch(
        doc.copy(
            assets = doc.assets.add(
                AssetRef(
                    id = AssetId("asset-$n"),
                    kind = AssetKind.VIDEO,
                    displayName = "clip$n.mp4",
                    mimeType = "video/mp4",
                    location = MediaLocation(StorageProvider.SAF, "content://media/$n"),
                    fingerprint = Fingerprint(sizeBytes = 100L + n, headSha256 = "h$n"),
                    importedAtEpochMs = now,
                ),
            ),
        ),
    )

    @Test
    fun saveAndLoadRoundTrip() {
        val store = store()
        val doc = withAsset(lifecycle.create(ProjectType.VIDEO, "Mi video"), 1)
        store.save(doc)

        val loaded = store.load(doc.id) as LoadResult.Loaded
        assertEquals(doc, loaded.document)
        assertEquals(LoadSource.PRIMARY, loaded.source)
    }

    @Test
    fun listReturnsAllProjectsNewestFirst() {
        val store = store()
        val a = lifecycle.create(ProjectType.VIDEO, "A")
        now += 10
        val b = lifecycle.create(ProjectType.AUDIO, "B")
        store.save(a)
        store.save(b)

        val listing = store.list()
        assertEquals(listOf("B", "A"), listing.projects.map { it.name })
        assertTrue(listing.recovered.isEmpty())
        assertTrue(listing.unreadable.isEmpty())
    }

    @Test
    fun keepsBoundedPreviousKnownGoodSnapshots() {
        val store = store()
        var doc = lifecycle.create(ProjectType.VIDEO, "Snapshots")
        store.save(doc)
        repeat(6) { i ->
            doc = withAsset(doc, i)
            store.save(doc)
        }
        val snapshots = File(projectDir(doc.id), "snapshots").listFiles().orEmpty()
        assertEquals(3, snapshots.size)
        assertEquals(doc, (store.load(doc.id) as LoadResult.Loaded).document)
    }

    @Test
    fun corruptedPrimaryRecoversFromSnapshotAndQuarantinesDamagedFile() {
        val store = store()
        val v0 = lifecycle.create(ProjectType.IMAGE, "Recuperable")
        val v1 = lifecycle.touch(v0)
        store.save(v0)
        store.save(v1)

        mainFile(v1.id).writeText("{\"format\":\"auditoria-project\", truncated")

        val loaded = store.load(v1.id) as LoadResult.Loaded
        assertEquals(LoadSource.SNAPSHOT, loaded.source)
        assertEquals(v0, loaded.document)
        assertTrue(File(projectDir(v1.id), "quarantine").listFiles().orEmpty().isNotEmpty())

        // El principal se restauró: la siguiente apertura vuelve a ser PRIMARY.
        assertEquals(LoadSource.PRIMARY, (store.load(v1.id) as LoadResult.Loaded).source)
    }

    @Test
    fun tamperedChecksumIsDetected() {
        val store = store()
        val v0 = lifecycle.create(ProjectType.AUDIO, "Original")
        store.save(v0)
        store.save(lifecycle.rename(v0, "Segundo"))

        val main = mainFile(v0.id)
        main.writeText(main.readText().replace("Segundo", "Hackeado"))

        val loaded = store.load(v0.id) as LoadResult.Loaded
        assertEquals(LoadSource.SNAPSHOT, loaded.source)
        assertEquals("Original", loaded.document.header.name)
    }

    @Test
    fun interruptedWriteLeavesPreviousDocumentIntact() {
        val store = store()
        val doc = lifecycle.create(ProjectType.VIDEO, "Intacto")
        store.save(doc)
        // Simula un crash a mitad de escritura: queda un temporal parcial.
        File(projectDir(doc.id), ".tmp").apply { mkdirs() }
            .resolve("w-123.tmp").writeText("{\"format\":\"audi")

        val loaded = store.load(doc.id) as LoadResult.Loaded
        assertEquals(doc, loaded.document)
        assertEquals(LoadSource.PRIMARY, loaded.source)
        assertTrue(File(projectDir(doc.id), ".tmp").listFiles().orEmpty().isEmpty())
    }

    @Test
    fun primaryMissingFallsBackToSnapshot() {
        val store = store()
        val v0 = lifecycle.create(ProjectType.VIDEO, "Sin principal")
        store.save(v0)
        store.save(lifecycle.touch(v0))
        // Crash entre "principal → snapshot" y "temp → principal".
        mainFile(v0.id).delete()

        val loaded = store.load(v0.id) as LoadResult.Loaded
        assertEquals(LoadSource.SNAPSHOT, loaded.source)
        assertEquals(v0, loaded.document)
    }

    @Test
    fun unrecoverableProjectIsReportedButNeverDeleted() {
        val store = store()
        val doc = lifecycle.create(ProjectType.VIDEO, "Roto")
        store.save(doc)
        mainFile(doc.id).writeText("basura")

        val listing = store.list()
        assertTrue(listing.projects.isEmpty())
        assertEquals(listOf(doc.id), listing.unreadable.map { it.id })
        assertTrue(projectDir(doc.id).exists())
    }

    @Test
    fun futureSchemaIsRejectedWithoutFallback() {
        val store = store()
        val doc = lifecycle.create(ProjectType.VIDEO, "Futuro")
        store.save(doc)
        store.save(lifecycle.touch(doc))
        val codec = ProjectCodec()
        // Documento "del futuro" con checksum válido.
        val future = codec.encode(doc).replace("\"schemaVersion\":1,\"checksum\"", "\"schemaVersion\":99,\"checksum\"")
        mainFile(doc.id).writeText(future)

        assertEquals(LoadResult.FutureVersion(99), store.load(doc.id))
    }

    @Test
    fun deleteRemovesProjectAndClearsLastOpened() {
        val store = store()
        val doc = lifecycle.create(ProjectType.VIDEO, "Borrar")
        store.save(doc)
        store.setLastOpenedProject(doc.id)
        assertEquals(doc.id, store.lastOpenedProject())

        store.delete(doc.id)
        assertFalse(store.exists(doc.id))
        assertEquals(LoadResult.NotFound, store.load(doc.id))
        assertNull(store.lastOpenedProject())
    }

    @Test
    fun clearingCacheDoesNotAffectProjects() {
        val cache = temp.newFolder("cache")
        File(cache, "thumbnails").apply { mkdirs() }.resolve("x.jpg").writeBytes(ByteArray(10))
        val root = temp.newFolder("files")
        val store = store(root)
        val doc = lifecycle.create(ProjectType.IMAGE, "Cache")
        store.save(doc)

        cache.deleteRecursively()

        assertEquals(doc, (FileProjectStore(root).load(doc.id) as LoadResult.Loaded).document)
    }

    @Test
    fun failedWriteKeepsPreviousVersion() {
        val store = store()
        val doc = lifecycle.create(ProjectType.VIDEO, "Disco lleno")
        store.save(doc)
        // Un archivo donde debería estar el directorio temporal fuerza un fallo de escritura.
        val tmpDir = File(projectDir(doc.id), ".tmp")
        tmpDir.deleteRecursively()
        tmpDir.writeText("bloqueo")
        try {
            store.save(lifecycle.touch(doc))
            fail("expected ProjectStoreException")
        } catch (expected: ProjectStoreException) {
            // ok
        }
        tmpDir.delete()
        assertEquals(doc, (store.load(doc.id) as LoadResult.Loaded).document)
    }

    @Test
    fun primaryFromAnotherProjectFallsBackToSnapshotInsteadOfFailing() {
        val store = store()
        val mine0 = lifecycle.create(ProjectType.VIDEO, "Mío")
        val mine1 = lifecycle.rename(mine0, "Mío editado")
        val other = lifecycle.create(ProjectType.VIDEO, "Ajeno")
        store.save(mine0)
        store.save(mine1)
        store.save(other)

        // Por ejemplo, alguien copió a mano la carpeta de otro proyecto encima.
        mainFile(other.id).copyTo(mainFile(mine1.id), overwrite = true)

        val loaded = store.load(mine1.id) as LoadResult.Loaded
        assertEquals(LoadSource.SNAPSHOT, loaded.source)
        assertEquals(mine0, loaded.document)
        // El principal ajeno se conserva en cuarentena, no se borra.
        assertTrue(File(projectDir(mine1.id), "quarantine").listFiles().orEmpty().isNotEmpty())
    }

    @Test
    fun unreadablePrimaryIsReportedWithoutTouchingAnyFile() {
        val store = store()
        val v0 = lifecycle.create(ProjectType.AUDIO, "Intacto")
        store.save(v0)
        store.save(lifecycle.rename(v0, "Intacto 2"))

        // Simula un principal que existe pero no se puede leer (aquí, un directorio).
        val main = mainFile(v0.id)
        val good = main.readBytes()
        main.delete()
        main.mkdirs()
        val snapshotsBefore = File(projectDir(v0.id), "snapshots").list().orEmpty().toSet()

        val result = store.load(v0.id)

        assertTrue(result is LoadResult.Unrecoverable)
        assertTrue("el principal sigue donde estaba", main.exists())
        assertFalse(File(projectDir(v0.id), "quarantine").exists())
        assertEquals(snapshotsBefore, File(projectDir(v0.id), "snapshots").list().orEmpty().toSet())

        // Cuando la lectura vuelve a funcionar, el documento más reciente sigue ahí.
        main.delete()
        main.writeBytes(good)
        val loaded = store.load(v0.id) as LoadResult.Loaded
        assertEquals(LoadSource.PRIMARY, loaded.source)
        assertEquals("Intacto 2", loaded.document.header.name)
    }

    @Test
    fun quarantinesInTheSameMillisecondNeverOverwriteEachOther() {
        val store = FileProjectStore(temp.root, clock = { 5L }) // reloj parado: mismo nombre base
        val v0 = lifecycle.create(ProjectType.VIDEO, "Dañado dos veces")
        store.save(v0)

        mainFile(v0.id).writeText("basura 1")
        assertTrue(store.load(v0.id) is LoadResult.Unrecoverable)
        mainFile(v0.id).writeText("basura 2")
        assertTrue(store.load(v0.id) is LoadResult.Unrecoverable)

        val kept = File(projectDir(v0.id), "quarantine").listFiles().orEmpty().map { it.readText() }.toSet()
        assertEquals(setOf("basura 1", "basura 2"), kept)
    }

    @Test
    fun failedQuarantineNeitherThrowsNorOverwritesTheDamagedPrimary() {
        val store = store()
        val v0 = lifecycle.create(ProjectType.VIDEO, "Sin cuarentena")
        store.save(v0)
        store.save(lifecycle.touch(v0))
        mainFile(v0.id).writeText("basura")
        // La cuarentena no se puede crear (hay un archivo con ese nombre).
        File(projectDir(v0.id), "quarantine").writeText("")

        val loaded = store.load(v0.id) as LoadResult.Loaded
        assertEquals(LoadSource.SNAPSHOT, loaded.source)
        assertEquals(v0, loaded.document)
        assertEquals("el principal dañado no se pisa", "basura", mainFile(v0.id).readText())
        assertEquals(1, store.list().projects.size)

        // Guardar encima tampoco: fallo tipificado y el principal se conserva.
        try {
            store.save(lifecycle.touch(loaded.document))
            fail("se esperaba ProjectStoreException")
        } catch (e: ProjectStoreException) {
            assertEquals("basura", mainFile(v0.id).readText())
        }
    }
}

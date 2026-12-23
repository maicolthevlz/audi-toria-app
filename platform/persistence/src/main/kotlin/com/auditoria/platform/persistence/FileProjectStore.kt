package com.auditoria.platform.persistence

import com.auditoria.core.project.DecodeResult
import com.auditoria.core.project.LoadResult
import com.auditoria.core.project.LoadSource
import com.auditoria.core.project.ProjectCodec
import com.auditoria.core.project.ProjectDocument
import com.auditoria.core.project.ProjectId
import com.auditoria.core.project.ProjectListing
import com.auditoria.core.project.ProjectStore
import com.auditoria.core.project.ProjectStoreException
import com.auditoria.core.project.ProjectSummary
import com.auditoria.core.project.UnreadableProject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Almacén de proyectos en almacenamiento privado (PERSISTENCE-RECOVERY.md §2–§7).
 *
 * ```
 * root/
 *   projects/{id}/project.auditoria         documento principal
 *   projects/{id}/snapshots/r{rev}.auditoria previous-known-good (rotación, últimos [snapshotsToKeep])
 *   projects/{id}/.tmp/                      escrituras en curso (se ignoran y limpian)
 *   projects/{id}/quarantine/                documentos dañados conservados, nunca borrados
 *   trash/                                   borrados en curso (se completan al arrancar)
 *   state/last-opened                        sesión a restaurar
 * ```
 *
 * Escritura: temp → fsync → verificación de lectura → el principal anterior pasa a snapshot (rename)
 * → temp pasa a principal (rename atómico). En cualquier punto de fallo, `load` encuentra
 * un documento completo: el principal o el snapshot más reciente.
 */
class FileProjectStore(
    private val root: File,
    private val codec: ProjectCodec = ProjectCodec(),
    private val snapshotsToKeep: Int = 3,
    private val clock: () -> Long = System::currentTimeMillis,
) : ProjectStore {

    private val projectsDir = File(root, "projects")
    private val trashDir = File(root, "trash")
    private val stateDir = File(root, "state")
    private val lock = Any()

    init {
        require(snapshotsToKeep >= 1) { "snapshotsToKeep must be >= 1" }
        trashDir.listFiles()?.forEach { it.deleteRecursively() }
    }

    override fun list(): ProjectListing = synchronized(lock) {
        val dirs = projectsDir.listFiles { file -> file.isDirectory && !file.name.startsWith('.') }.orEmpty()
        val projects = mutableListOf<ProjectSummary>()
        val recovered = mutableListOf<ProjectSummary>()
        val unreadable = mutableListOf<UnreadableProject>()
        for (dir in dirs) {
            val id = runCatching { ProjectId(dir.name) }.getOrNull() ?: continue
            when (val result = loadLocked(id)) {
                is LoadResult.Loaded -> {
                    val summary = ProjectSummary.of(result.document)
                    projects += summary
                    if (result.source == LoadSource.SNAPSHOT) recovered += summary
                }
                is LoadResult.FutureVersion ->
                    unreadable += UnreadableProject(id, "Creado con una versión más nueva (formato ${result.schemaVersion})")
                is LoadResult.Unrecoverable -> unreadable += UnreadableProject(id, result.reason)
                LoadResult.NotFound -> Unit
            }
        }
        projects.sortByDescending { it.modifiedAtEpochMs }
        ProjectListing(projects, recovered, unreadable)
    }

    override fun load(id: ProjectId): LoadResult = synchronized(lock) { loadLocked(id) }

    override fun save(document: ProjectDocument) = synchronized(lock) { saveLocked(document) }

    override fun delete(id: ProjectId): Unit = synchronized(lock) {
        val dir = projectDir(id)
        if (!dir.exists()) return
        trashDir.mkdirs()
        val target = File(trashDir, "${id.value}-${clock()}")
        // El rename hace el borrado atómico desde el punto de vista del listado.
        if (!dir.renameTo(target)) throw ProjectStoreException("No se pudo borrar el proyecto ${id.value}")
        target.deleteRecursively()
        if (lastOpenedProject() == id) setLastOpenedProject(null)
    }

    override fun exists(id: ProjectId): Boolean = mainFile(id).exists() || snapshotFiles(id).isNotEmpty()

    override fun lastOpenedProject(): ProjectId? {
        val file = File(stateDir, LAST_OPENED)
        val text = runCatching { file.readText().trim() }.getOrNull() ?: return null
        return runCatching { ProjectId(text) }.getOrNull()
    }

    override fun setLastOpenedProject(id: ProjectId?) = synchronized(lock) {
        val file = File(stateDir, LAST_OPENED)
        if (id == null) {
            file.delete()
            return@synchronized
        }
        stateDir.mkdirs()
        val tmp = File(stateDir, "$LAST_OPENED.tmp")
        try {
            writeDurably(tmp, id.value.toByteArray(Charsets.UTF_8))
            atomicMove(tmp, file)
        } catch (e: IOException) {
            tmp.delete() // estado de sesión no crítico: no propaga
        }
    }

    // ---------------------------------------------------------------- internals

    private fun loadLocked(id: ProjectId): LoadResult {
        val dir = projectDir(id)
        if (!dir.exists()) return LoadResult.NotFound
        cleanTemp(id)

        val main = mainFile(id)
        val primaryFailure: String = if (main.exists()) {
            // No poder leer no es lo mismo que estar dañado. Un fallo de lectura (permisos,
            // almacenamiento ocupado) no autoriza a mandar a cuarentena un principal que puede estar
            // perfecto ni a sobrescribirlo con un snapshot más viejo: se informa y no se toca nada.
            val text = try {
                main.readText(Charsets.UTF_8)
            } catch (e: IOException) {
                return LoadResult.Unrecoverable(
                    "No se pudo leer el documento (${e.message}). Se conserva sin cambios; inténtalo de nuevo.",
                )
            }
            when (val result = codec.decode(text)) {
                is DecodeResult.Success ->
                    checkIdentity(id, result.document, LoadSource.PRIMARY, null)?.let { return it }
                        // Un principal de otro proyecto no sirve aquí, pero los snapshots sí pueden.
                        ?: "el documento pertenece a otro proyecto (${result.document.id.value})"
                is DecodeResult.FutureVersion -> return LoadResult.FutureVersion(result.schemaVersion)
                is DecodeResult.Corrupted -> result.reason
                is DecodeResult.Invalid -> result.errors.joinToString("; ")
            }
        } else {
            "documento principal ausente"
        }

        // Principal inutilizable: se conserva en cuarentena y se busca el previous-known-good.
        // Si no se pudo poner en cuarentena, el principal dañado se queda donde está y no se
        // restaura encima: sería borrar la única copia (se reintentará en la próxima carga).
        val quarantined = !main.exists() || quarantine(id, main)
        for (snapshot in snapshotFiles(id)) {
            val result = decodeFile(snapshot)
            if (result is DecodeResult.Success) {
                val loaded = checkIdentity(id, result.document, LoadSource.SNAPSHOT, primaryFailure) ?: continue
                // Restaurar el principal desde el snapshot (copia; el snapshot se conserva).
                if (quarantined) {
                    runCatching {
                        val tmp = newTempFile(id)
                        writeDurably(tmp, snapshot.readBytes())
                        atomicMove(tmp, main)
                    }
                }
                return loaded
            }
        }
        return if (main.exists() || File(dir, QUARANTINE).exists()) {
            LoadResult.Unrecoverable("Documento dañado y sin snapshots válidos ($primaryFailure)")
        } else {
            LoadResult.NotFound
        }
    }

    private fun checkIdentity(
        id: ProjectId,
        document: ProjectDocument,
        source: LoadSource,
        failure: String?,
    ): LoadResult.Loaded? = if (document.id == id) LoadResult.Loaded(document, source, failure) else null

    private fun saveLocked(document: ProjectDocument) {
        val id = document.id
        val dir = projectDir(id)
        val main = mainFile(id)
        val bytes = codec.encode(document).toByteArray(Charsets.UTF_8)
        val tmp = newTempFile(id)
        try {
            dir.mkdirs()
            writeDurably(tmp, bytes)
            // Verificación de lectura: el archivo escrito debe decodificar al mismo documento.
            val verify = decodeFile(tmp)
            if (verify !is DecodeResult.Success || verify.document != document) {
                throw ProjectStoreException("Verificación de escritura fallida para ${id.value}")
            }
            if (main.exists()) rotateIntoSnapshots(id, main)
            atomicMove(tmp, main)
            pruneSnapshots(id)
        } catch (e: IOException) {
            throw ProjectStoreException("No se pudo guardar el proyecto: ${e.message}", e)
        } finally {
            tmp.delete()
        }
    }

    private fun rotateIntoSnapshots(id: ProjectId, main: File) {
        val snapshotsDir = File(projectDir(id), SNAPSHOTS).apply { mkdirs() }
        val revision = (decodeFile(main) as? DecodeResult.Success)?.document?.header?.revision
        if (revision == null) {
            // El principal actual no es válido: no merece ser previous-known-good. Si no se puede
            // conservar en cuarentena, no se guarda encima (saveLocked lo convierte en ProjectStoreException).
            if (!quarantine(id, main)) throw IOException("No se pudo conservar el documento dañado")
            return
        }
        val target = File(snapshotsDir, "r%012d-%d$EXTENSION".format(revision, clock()))
        atomicMove(main, target)
    }

    private fun pruneSnapshots(id: ProjectId) {
        snapshotFiles(id).drop(snapshotsToKeep).forEach { it.delete() }
    }

    /** Snapshots válidos por nombre, más recientes primero. */
    private fun snapshotFiles(id: ProjectId): List<File> =
        File(projectDir(id), SNAPSHOTS)
            .listFiles { f -> f.isFile && f.name.endsWith(EXTENSION) }
            .orEmpty()
            .sortedByDescending { it.name }

    /**
     * Mueve [file] a la cuarentena del proyecto. Nunca sobrescribe otra copia ya conservada (dos
     * cuarentenas en el mismo milisegundo reciben nombres distintos) ni lanza: devuelve false si no
     * pudo, y entonces [file] sigue donde estaba.
     */
    private fun quarantine(id: ProjectId, file: File): Boolean {
        val dir = File(projectDir(id), QUARANTINE).apply { mkdirs() }
        val base = "${file.nameWithoutExtension}-${clock()}"
        var target = File(dir, "$base$EXTENSION")
        var suffix = 1
        while (target.exists()) target = File(dir, "$base-${suffix++}$EXTENSION")
        if (file.renameTo(target)) return true
        return try {
            file.copyTo(target)
            file.delete()
            true
        } catch (e: IOException) {
            target.delete() // copia parcial; el original sigue intacto
            false
        }
    }

    private fun cleanTemp(id: ProjectId) {
        File(projectDir(id), TEMP).listFiles()?.forEach { it.delete() }
    }

    private fun decodeFile(file: File): DecodeResult = try {
        codec.decode(file.readText(Charsets.UTF_8))
    } catch (e: IOException) {
        DecodeResult.Corrupted("lectura fallida: ${e.message}")
    }

    private fun newTempFile(id: ProjectId): File {
        val dir = File(projectDir(id), TEMP).apply { mkdirs() }
        return File(dir, "w-${System.nanoTime()}.tmp")
    }

    private fun writeDurably(file: File, bytes: ByteArray) {
        file.parentFile?.mkdirs()
        FileOutputStream(file).use { out ->
            out.write(bytes)
            out.flush()
            out.fd.sync()
        }
    }

    private fun atomicMove(source: File, target: File) {
        try {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (e: AtomicMoveNotSupportedException) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun projectDir(id: ProjectId) = File(projectsDir, id.value)
    private fun mainFile(id: ProjectId) = File(projectDir(id), MAIN_FILE)

    companion object {
        const val EXTENSION = ".auditoria"
        const val MAIN_FILE = "project$EXTENSION"
        private const val SNAPSHOTS = "snapshots"
        private const val QUARANTINE = "quarantine"
        private const val TEMP = ".tmp"
        private const val LAST_OPENED = "last-opened"
    }
}

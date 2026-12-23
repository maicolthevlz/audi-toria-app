package com.auditoria.modes.studio

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.auditoria.core.asset.MediaLocation
import com.auditoria.core.project.LoadResult
import com.auditoria.core.project.LoadSource
import com.auditoria.core.project.PermissionReleasePolicy
import com.auditoria.core.project.ProjectDocument
import com.auditoria.core.project.ProjectId
import com.auditoria.core.project.ProjectLifecycle
import com.auditoria.core.project.ProjectSession
import com.auditoria.core.project.ProjectStore
import com.auditoria.core.project.ProjectStoreException
import com.auditoria.core.project.ProjectSummary
import com.auditoria.core.project.ProjectType
import com.auditoria.core.project.ProjectValidator
import com.auditoria.core.project.UnreadableProject
import com.auditoria.features.mediasource.ProjectMediaLibrary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Dependencias que la composición raíz (app) inyecta en el Studio Shell. */
class StudioDependencies(
    val store: ProjectStore,
    val lifecycle: ProjectLifecycle,
    val ioDispatcher: CoroutineDispatcher,
    val libraryFactory: (ProjectSession, CoroutineScope) -> ProjectMediaLibrary,
    val autosaveDelayMs: Long = ProjectSession.DEFAULT_AUTOSAVE_DELAY_MS,
    /**
     * Libera los permisos SAF de las ubicaciones candidatas que ya no referencia ningún proyecto
     * (ver PermissionReleasePolicy), teniendo en cuenta el documento abierto en memoria, si lo hay.
     * Se usa al borrar un proyecto sin otro abierto; con uno abierto se delega en su biblioteca, que
     * serializa la liberación con sus importaciones. Por defecto no libera nada.
     */
    val releaseGrants: suspend (Collection<MediaLocation>, ProjectDocument?) -> Unit = { _, _ -> },
)

/** Proyecto abierto: sesión (documento + autosave) y su biblioteca de media. */
class OpenProject internal constructor(
    val session: ProjectSession,
    val library: ProjectMediaLibrary,
    internal val scope: CoroutineScope,
)

data class StudioUiState(
    val loading: Boolean = true,
    val projects: List<ProjectSummary> = emptyList(),
    val unreadable: List<UnreadableProject> = emptyList(),
    /** Aviso para el usuario (recuperación, errores). Se descarta explícitamente. */
    val notice: String? = null,
)

/**
 * Estado del Studio Shell: catálogo de proyectos, proyecto abierto y ciclo de vida
 * (crear, abrir, renombrar, duplicar, eliminar, cerrar). Restaura la última sesión al arrancar.
 */
class StudioViewModel(private val deps: StudioDependencies) : ViewModel() {

    private val _state = MutableStateFlow(StudioUiState())
    val state: StateFlow<StudioUiState> = _state.asStateFlow()

    private val _openProject = MutableStateFlow<OpenProject?>(null)
    val openProject: StateFlow<OpenProject?> = _openProject.asStateFlow()

    /** Serializa operaciones de catálogo para que abrir/cerrar/borrar nunca se crucen. */
    private val catalogLock = Mutex()

    init {
        viewModelScope.launch {
            catalogLock.withLock {
                val listing = io { deps.store.list() }
                val notices = buildList {
                    listing.recovered.forEach { add("\"${it.name}\" se recuperó desde su última copia válida.") }
                    if (listing.unreadable.isNotEmpty()) {
                        add("${listing.unreadable.size} proyecto(s) no se pudieron abrir; se conservan sin cambios.")
                    }
                }
                _state.update {
                    it.copy(
                        loading = false,
                        projects = listing.projects,
                        unreadable = listing.unreadable,
                        notice = notices.joinToString("\n").ifEmpty { null },
                    )
                }
                io { deps.store.lastOpenedProject() }?.let { openLocked(it) }
            }
        }
    }

    fun refresh(): Job = viewModelScope.launch {
        catalogLock.withLock { refreshLocked() }
    }

    fun createProject(type: ProjectType): Job = viewModelScope.launch {
        catalogLock.withLock {
            closeLocked()
            val name = deps.lifecycle.defaultName(type, _state.value.projects.map { it.name })
            val document = deps.lifecycle.create(type, name)
            if (!saveOrNotify(document)) return@withLock
            startSession(document)
            refreshLocked()
        }
    }

    fun openProject(id: ProjectId): Job = viewModelScope.launch {
        catalogLock.withLock { openLocked(id) }
    }

    fun closeProject(): Job = viewModelScope.launch {
        catalogLock.withLock {
            closeLocked()
            io { deps.store.setLastOpenedProject(null) }
            refreshLocked()
        }
    }

    fun renameProject(id: ProjectId, name: String): Job = viewModelScope.launch {
        catalogLock.withLock {
            val open = _openProject.value
            try {
                if (open != null && open.session.id == id) {
                    open.session.rename(name)
                    open.session.flush()
                } else {
                    val document = loadForEdit(id) ?: return@withLock
                    saveOrNotify(deps.lifecycle.rename(document, name))
                }
            } catch (e: IllegalArgumentException) {
                notify("Nombre no válido: ${e.message}")
            }
            refreshLocked()
        }
    }

    fun duplicateProject(id: ProjectId): Job = viewModelScope.launch {
        catalogLock.withLock {
            val open = _openProject.value
            val source = if (open != null && open.session.id == id) {
                open.session.flush()
                open.session.document.value
            } else {
                loadForEdit(id) ?: return@withLock
            }
            val name = "${source.header.name} (copia)".take(ProjectValidator.MAX_NAME_LENGTH)
            saveOrNotify(deps.lifecycle.duplicate(source, name))
            refreshLocked()
        }
    }

    fun deleteProject(id: ProjectId): Job = viewModelScope.launch {
        catalogLock.withLock {
            // Ubicaciones del proyecto antes de borrarlo: sus permisos SAF pueden liberarse después si
            // ningún otro proyecto las usa. Cuentan la versión en memoria (si está abierto) y la de disco.
            val open = _openProject.value?.takeIf { it.session.id == id }
            val inMemory = open?.session?.document?.value
            if (open != null) closeLocked()
            val onDisk = try {
                (io { deps.store.load(id) } as? LoadResult.Loaded)?.document
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null // sin la versión en disco se libera menos, nunca de más: la política decide
            }
            val candidates = PermissionReleasePolicy.safLocationsOf(onDisk, inMemory)
            val deleted = try {
                io { deps.store.delete(id) }
                true
            } catch (e: ProjectStoreException) {
                notify(e.message ?: "No se pudo eliminar el proyecto")
                false
            }
            if (deleted && candidates.isNotEmpty()) releaseGrantsLocked(candidates)
            refreshLocked()
        }
    }

    fun dismissNotice() = _state.update { it.copy(notice = null) }

    /** Guardado síncrono para onStop: lo editado queda en disco antes de que el proceso pueda morir. */
    fun flushBlocking() {
        val session = _openProject.value?.session ?: return
        if (session.hasUnsavedChanges) runBlocking { session.flush() }
    }

    override fun onCleared() {
        flushBlocking()
        _openProject.value?.scope?.cancel()
    }

    // ------------------------------------------------------------------ internals

    private suspend fun openLocked(id: ProjectId) {
        if (_openProject.value?.session?.id == id) return
        closeLocked()
        when (val result = io { deps.store.load(id) }) {
            is LoadResult.Loaded -> {
                if (result.source == LoadSource.SNAPSHOT) {
                    notify("\"${result.document.header.name}\" se recuperó desde su última copia válida.")
                }
                startSession(result.document)
            }
            is LoadResult.FutureVersion -> notify("Este proyecto se creó con una versión más nueva de Audi-toria.")
            is LoadResult.Unrecoverable -> notify("No se pudo abrir el proyecto: ${result.reason}")
            LoadResult.NotFound -> io { deps.store.setLastOpenedProject(null) }
        }
    }

    private suspend fun startSession(document: ProjectDocument) {
        val scope = CoroutineScope(viewModelScope.coroutineContext + SupervisorJob(viewModelScope.coroutineContext[Job]))
        val session = ProjectSession(
            initial = document,
            store = deps.store,
            lifecycle = deps.lifecycle,
            scope = scope,
            ioDispatcher = deps.ioDispatcher,
            autosaveDelayMs = deps.autosaveDelayMs,
        )
        _openProject.value = OpenProject(session, deps.libraryFactory(session, scope), scope)
        io { deps.store.setLastOpenedProject(document.id) }
    }

    private suspend fun closeLocked() {
        val open = _openProject.value ?: return
        open.session.flush()
        open.scope.cancel()
        _openProject.value = null
    }

    /**
     * Libera los permisos de [candidates] que ya no usa ningún proyecto. Nunca hace fallar la
     * operación que la pide: en el peor caso un permiso sobrante se queda sin liberar.
     */
    private suspend fun releaseGrantsLocked(candidates: Collection<MediaLocation>) {
        try {
            val open = _openProject.value
            if (open != null) {
                open.library.releaseIfUnused(candidates)
            } else {
                withContext(deps.ioDispatcher) { deps.releaseGrants(candidates, null) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Liberar es una optimización (límite de permisos de Android), no parte del borrado.
        }
    }

    private suspend fun refreshLocked() {
        val listing = io { deps.store.list() }
        _state.update { it.copy(loading = false, projects = listing.projects, unreadable = listing.unreadable) }
    }

    private suspend fun loadForEdit(id: ProjectId): ProjectDocument? =
        when (val result = io { deps.store.load(id) }) {
            is LoadResult.Loaded -> result.document
            else -> {
                notify("No se pudo abrir el proyecto.")
                null
            }
        }

    private suspend fun saveOrNotify(document: ProjectDocument): Boolean = try {
        io { deps.store.save(document) }
        true
    } catch (e: ProjectStoreException) {
        notify(e.message ?: "No se pudo guardar el proyecto")
        false
    }

    private fun notify(message: String) = _state.update {
        it.copy(notice = listOfNotNull(it.notice, message).joinToString("\n"))
    }

    private suspend fun <T> io(block: () -> T): T = withContext(deps.ioDispatcher) { block() }
}

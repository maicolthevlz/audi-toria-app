package com.auditoria.core.project

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

sealed interface SaveState {
    /** Todo lo editado está en disco. */
    data class Saved(val revision: Long) : SaveState

    /** Hay cambios pendientes; el autosave está programado. */
    data object Pending : SaveState

    data object Saving : SaveState

    /** La última escritura falló; el documento anterior en disco sigue íntegro. */
    data class Failed(val message: String) : SaveState
}

/**
 * Proyecto abierto. Única vía de modificación del documento: cada cambio valida, incrementa
 * la revisión y programa un autosave debounced (PERSISTENCE-RECOVERY.md §4).
 *
 * Las escrituras se serializan con un mutex y no se cancelan a mitad: una escritura iniciada
 * siempre termina (o falla de forma tipificada).
 *
 * Todo el tramo que retiene el mutex corre en [ioDispatcher], nunca en el hilo de quien llama.
 * Así `runBlocking { flush() }` desde el hilo principal (onStop) no puede bloquearse esperando a
 * un autosave que, para soltar el mutex, necesitaría volver a ese mismo hilo principal.
 */
class ProjectSession(
    initial: ProjectDocument,
    private val store: ProjectStore,
    private val lifecycle: ProjectLifecycle,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher,
    private val autosaveDelayMs: Long = DEFAULT_AUTOSAVE_DELAY_MS,
) {
    private val _document = MutableStateFlow(initial)
    val document: StateFlow<ProjectDocument> = _document.asStateFlow()

    private val _saveState = MutableStateFlow<SaveState>(SaveState.Saved(initial.header.revision))
    val saveState: StateFlow<SaveState> = _saveState.asStateFlow()

    private val writeLock = Mutex()
    private val editLock = Any()
    private var autosaveJob: Job? = null

    @Volatile
    private var persistedRevision: Long = initial.header.revision

    val id: ProjectId get() = _document.value.id

    /**
     * Aplica una transformación pura al documento. Devuelve false si no hubo cambios.
     * Lanza [IllegalArgumentException] si el resultado no es válido (el documento no cambia).
     */
    fun edit(transform: (ProjectDocument) -> ProjectDocument): Boolean {
        synchronized(editLock) {
            val current = _document.value
            val next = transform(current)
            if (next == current) return false
            val touched = if (next.header.revision > current.header.revision) next else lifecycle.touch(next)
            require(touched.id == current.id) { "project identity cannot change" }
            val errors = ProjectValidator.validate(touched)
            require(errors.isEmpty()) { errors.joinToString("; ") }
            _document.value = touched
            _saveState.value = SaveState.Pending
            scheduleAutosave()
            return true
        }
    }

    fun rename(name: String): Boolean = edit { lifecycle.rename(it, name) }

    /** Guarda inmediatamente si hay cambios pendientes (cierre, onStop, antes de operaciones críticas). */
    suspend fun flush() {
        synchronized(editLock) { autosaveJob?.cancel() }
        persist()
    }

    private fun scheduleAutosave() {
        autosaveJob?.cancel()
        autosaveJob = scope.launch {
            delay(autosaveDelayMs)
            persist()
        }
    }

    private suspend fun persist() = withContext(NonCancellable + ioDispatcher) {
        writeLock.withLock {
            val snapshot = _document.value
            if (snapshot.header.revision == persistedRevision) {
                if (_saveState.value !is SaveState.Pending) _saveState.value = SaveState.Saved(persistedRevision)
                return@withLock
            }
            _saveState.value = SaveState.Saving
            try {
                store.save(snapshot)
                persistedRevision = snapshot.header.revision
                _saveState.value = if (_document.value.header.revision == persistedRevision) {
                    SaveState.Saved(persistedRevision)
                } else {
                    SaveState.Pending
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ProjectStoreException) {
                _saveState.value = SaveState.Failed(e.message ?: "No se pudo guardar")
            } catch (e: Exception) {
                // Cualquier otro fallo del almacén (permisos, estado ilegal…) tampoco puede tumbar
                // la app desde un autosave ni dejar el estado atascado en «Guardando».
                _saveState.value = SaveState.Failed("No se pudo guardar: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    val hasUnsavedChanges: Boolean get() = _document.value.header.revision != persistedRevision

    companion object {
        const val DEFAULT_AUTOSAVE_DELAY_MS = 1_500L
    }
}

package com.auditoria.core.project

/** Cómo se obtuvo el documento al abrirlo. */
enum class LoadSource {
    /** Documento principal íntegro. */
    PRIMARY,

    /** El principal estaba dañado o ausente; se abrió el último snapshot válido (previous-known-good). */
    SNAPSHOT,
}

sealed interface LoadResult {
    data class Loaded(
        val document: ProjectDocument,
        val source: LoadSource,
        /** Motivo por el que el principal no se usó (null si source == PRIMARY). */
        val primaryFailure: String? = null,
    ) : LoadResult

    data object NotFound : LoadResult
    data class FutureVersion(val schemaVersion: Int) : LoadResult
    data class Unrecoverable(val reason: String) : LoadResult
}

data class UnreadableProject(val id: ProjectId, val reason: String)

/** Resultado de escanear el almacén (arranque / Home). */
data class ProjectListing(
    /** Proyectos abribles, más recientes primero. */
    val projects: List<ProjectSummary>,
    /** Subconjunto de [projects] que se recuperó desde un snapshot durante este escaneo. */
    val recovered: List<ProjectSummary>,
    /** Proyectos presentes en disco que no se pudieron abrir (se conservan, nunca se borran). */
    val unreadable: List<UnreadableProject>,
) {
    companion object {
        val EMPTY = ProjectListing(emptyList(), emptyList(), emptyList())
    }
}

class ProjectStoreException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Contrato de persistencia de proyectos (ADR-004). La implementación garantiza escrituras atómicas:
 * tras un fallo, en disco queda la versión anterior completa o la nueva completa, nunca una mezcla.
 */
interface ProjectStore {
    fun list(): ProjectListing

    fun load(id: ProjectId): LoadResult

    /** Persiste atómicamente. Lanza [ProjectStoreException] si no pudo garantizar la escritura. */
    fun save(document: ProjectDocument)

    /** Borra el proyecto. Los archivos de media del usuario nunca se tocan. */
    fun delete(id: ProjectId)

    fun exists(id: ProjectId): Boolean

    /** Proyecto que estaba abierto al cerrarse la app (para restaurar la sesión). */
    fun lastOpenedProject(): ProjectId?

    fun setLastOpenedProject(id: ProjectId?)
}

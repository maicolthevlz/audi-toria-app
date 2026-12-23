package com.auditoria.core.project

import com.auditoria.core.asset.MediaLocation
import com.auditoria.core.asset.StorageProvider

/**
 * Decide qué permisos SAF persistidos se pueden liberar sin dejar sin acceso a ningún proyecto.
 *
 * Android limita los permisos de URI persistidos por app (128, o 512 desde Android 11) y, al
 * superar el límite, descarta en silencio los más antiguos: acumular permisos de archivos que ningún
 * proyecto usa acaba dejando sin media a proyectos que sí los necesitan. Pero los permisos son de
 * toda la app, así que la misma URI puede estar referenciada por assets de OTROS proyectos.
 *
 * Reglas (conservadoras: ante la duda, no se libera nada):
 * - Solo se liberan ubicaciones [StorageProvider.SAF]; cualquier otro proveedor se descarta.
 * - Una URI se conserva si la referencia algún asset de cualquier proyecto del almacén (versión en
 *   disco) o del documento abierto (versión en memoria, que puede ser más nueva que la de disco).
 *   Para el proyecto abierto cuentan las dos versiones: si la app muere antes del autosave, la de
 *   disco es la que se abrirá después.
 * - Si algún proyecto del almacén no se puede leer ([ProjectListing.unreadable] no vacío, una carga
 *   que no devuelve [LoadResult.Loaded] o un error del almacén), no se libera nada: no se puede
 *   saber qué URIs usa.
 *
 * Hace E/S sobre el almacén: llamar fuera del hilo principal.
 */
class PermissionReleasePolicy(private val store: ProjectStore) {

    /**
     * Subconjunto de [candidates] cuyos permisos se pueden liberar.
     *
     * @param openDocument documento abierto en memoria, o null si no hay ninguno.
     */
    fun releasable(candidates: Collection<MediaLocation>, openDocument: ProjectDocument?): Set<MediaLocation> {
        val safCandidates = candidates.filterTo(LinkedHashSet()) { it.provider == StorageProvider.SAF }
        if (safCandidates.isEmpty()) return emptySet()
        val referenced = referencedUris(openDocument) ?: return emptySet()
        return safCandidates.filterTo(LinkedHashSet()) { it.uri !in referenced }
    }

    /** URIs referenciadas por cualquier asset de cualquier proyecto, o null si no se puede saber. */
    private fun referencedUris(openDocument: ProjectDocument?): Set<String>? {
        val uris = HashSet<String>()
        // Se compara solo la cadena de la URI, sin mirar el proveedor: más conservador.
        openDocument?.assets?.assets?.forEach { uris += it.location.uri }
        try {
            val listing = store.list()
            if (listing.unreadable.isNotEmpty()) return null
            for (summary in listing.projects) {
                val result = store.load(summary.id) as? LoadResult.Loaded ?: return null
                result.document.assets.assets.forEach { uris += it.location.uri }
            }
        } catch (e: Exception) {
            return null
        }
        return uris
    }

    companion object {
        /**
         * Ubicaciones SAF de todos los assets de [documents] (los null se ignoran), sin repetir.
         * Son las candidatas a liberar cuando esos documentos dejan de existir, p. ej. al borrar un
         * proyecto: pasar su versión en disco y, si estaba abierto, también la de memoria.
         */
        fun safLocationsOf(vararg documents: ProjectDocument?): Set<MediaLocation> =
            documents.asSequence()
                .filterNotNull()
                .flatMap { it.assets.assets.asSequence() }
                .map { it.location }
                .filterTo(LinkedHashSet()) { it.provider == StorageProvider.SAF }
    }
}

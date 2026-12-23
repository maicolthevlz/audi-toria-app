package com.auditoria.features.mediasource

import android.graphics.Bitmap
import android.net.Uri
import com.auditoria.core.asset.AssetId
import com.auditoria.core.asset.AssetRef
import com.auditoria.core.asset.AssetStatus
import com.auditoria.core.asset.AssetStatusResolver
import com.auditoria.core.asset.LocationProbe
import com.auditoria.core.asset.MediaLocation
import com.auditoria.core.asset.StorageProvider
import com.auditoria.core.project.PermissionReleasePolicy
import com.auditoria.core.project.ProjectSession
import com.auditoria.media.engine.MediaProber
import com.auditoria.media.engine.ThumbnailCache
import com.auditoria.media.storage.SafStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

data class MediaLibraryState(
    val statuses: Map<AssetId, AssetStatus> = emptyMap(),
    val busy: Boolean = false,
    /** Resultado de la última operación, para mostrar al usuario una vez. */
    val message: String? = null,
)

/**
 * Biblioteca de media de un proyecto abierto. Infraestructura compartida por los tres editores:
 * importa (SAF + permiso persistido + huella + probing), resuelve estados, reconecta y entrega
 * miniaturas. Toda modificación del documento pasa por [ProjectSession.edit] (→ autosave).
 * Nunca escribe ni borra archivos del usuario.
 *
 * Permisos SAF: elegir un archivo persiste su permiso de lectura antes de saber si se importará.
 * Los que al final ningún proyecto usa (rechazados, duplicados, assets quitados o reconectados) se
 * liberan según [releasePolicy], porque Android limita cuántos conserva la app y descarta en silencio
 * los más antiguos. Sin política no se libera nada.
 */
class ProjectMediaLibrary(
    private val session: ProjectSession,
    private val storage: SafStorage,
    private val prober: MediaProber,
    private val thumbnails: ThumbnailCache,
    private val scope: CoroutineScope,
    private val planner: ImportPlanner = ImportPlanner(),
    private val releasePolicy: PermissionReleasePolicy? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    /**
     * Serializa lo que toma y libera permisos (importar, reconectar, liberar). Sin él, liberar la URI
     * de un asset quitado podría coincidir con una importación en curso del mismo archivo, que ya
     * tomó el permiso pero aún no añadió el asset: el proyecto quedaría sin acceso.
     */
    private val permissionLock = Mutex()

    private val _state = MutableStateFlow(MediaLibraryState())
    val state: StateFlow<MediaLibraryState> = _state.asStateFlow()

    val pickerMimeTypes: Array<String> get() = session.document.value.type.pickerMimeTypes()

    fun import(uris: List<Uri>) {
        if (uris.isEmpty()) return
        scope.launch {
            permissionLock.withLock {
                _state.update { it.copy(busy = true, message = null) }
                val candidates = uris.distinct().map { describe(it) }
                var report: ImportReport? = null
                val failure = try {
                    session.edit { doc ->
                        val planned = planner.plan(doc.type, doc.assets, candidates)
                        report = planned
                        planned.imported.fold(doc) { acc, asset -> acc.copy(assets = acc.assets.add(asset)) }
                    }
                    null
                } catch (e: IllegalArgumentException) {
                    // El documento resultante no pasó la validación: no cambia nada, pero la biblioteca
                    // no puede quedarse «ocupada» para siempre ni tumbar el proyecto abierto.
                    "No se pudo importar: ${e.message}"
                }
                val result = report?.takeIf { failure == null } ?: ImportReport(emptyList(), emptyList(), emptyList())
                _state.update { state ->
                    state.copy(
                        busy = false,
                        message = failure ?: result.summary(),
                        statuses = state.statuses + result.imported.associate { it.id to AssetStatus.AVAILABLE },
                    )
                }
                // Rechazados y duplicados no se importaron, pero su permiso ya se tomó en describe().
                val imported = result.imported.mapTo(HashSet()) { it.location }
                releaseUnused(candidates.map { it.location }.filterNot { it in imported })
            }
        }
    }

    /** Reconecta un asset perdido. Solo acepta el mismo archivo (huella idéntica, ASSET-MODEL.md §6.3). */
    fun relink(assetId: AssetId, uri: Uri) {
        scope.launch {
            permissionLock.withLock {
                val asset = session.document.value.assets[assetId] ?: return@launch
                _state.update { it.copy(busy = true, message = null) }
                val candidate = describe(uri)
                val fingerprint = candidate.fingerprint
                val message = when {
                    candidate.failure != null -> "No se pudo reconectar: ${candidate.failure}"
                    fingerprint == null || !asset.fingerprint.matches(fingerprint) ->
                        "\"${candidate.displayName}\" no es el mismo archivo que \"${asset.displayName}\""
                    else -> try {
                        session.edit { doc ->
                            val current = doc.assets[assetId] ?: return@edit doc
                            doc.copy(assets = doc.assets.replace(current.copy(location = candidate.location, fingerprint = fingerprint)))
                        }
                        _state.update { it.copy(statuses = it.statuses + (assetId to AssetStatus.AVAILABLE)) }
                        "\"${asset.displayName}\" reconectado"
                    } catch (e: IllegalArgumentException) {
                        "No se pudo reconectar: ${e.message}"
                    }
                }
                _state.update { it.copy(busy = false, message = message) }
                // Si no se reconectó, el permiso recién tomado sobra; si sí, puede sobrar el de la ubicación
                // anterior. La política conserva la que siga referenciada.
                releaseUnused(listOf(candidate.location, asset.location))
            }
        }
    }

    /** Quita la referencia del proyecto. El archivo original no se toca. */
    fun remove(assetId: AssetId) {
        val asset = session.document.value.assets[assetId] ?: return
        val name = asset.displayName
        session.edit { doc -> doc.copy(assets = doc.assets.remove(assetId)) }
        _state.update { it.copy(statuses = it.statuses - assetId, message = "\"$name\" quitado del proyecto") }
        scope.launch { permissionLock.withLock { releaseUnused(listOf(asset.location)) } }
    }

    /** Re-evalúa todos los assets (al abrir y al volver a primer plano, ASSET-MODEL.md §6.1). */
    fun refreshStatuses() {
        scope.launch {
            val assets = session.document.value.assets.assets
            val statuses = assets.associate { asset -> asset.id to AssetStatusResolver.resolve(asset, storage) }
            _state.update { it.copy(statuses = statuses) }
        }
    }

    fun consumeMessage() = _state.update { it.copy(message = null) }

    /**
     * Libera los permisos de [locations] que ya no referencia ningún proyecto, p. ej. los de otro
     * proyecto recién borrado. Toma el mismo cerrojo que importar y reconectar, así que no puede
     * revocar un permiso que una importación en curso acaba de tomar.
     */
    suspend fun releaseIfUnused(locations: Collection<MediaLocation>) {
        permissionLock.withLock { releaseUnused(locations) }
    }

    suspend fun thumbnail(asset: AssetRef, maxPx: Int): Bitmap? = thumbnails.load(asset, maxPx)

    /**
     * Libera los permisos de [locations] que ningún proyecto referencia. Llamar con [permissionLock].
     * Primero guarda el documento abierto: mientras el disco conserve una referencia (autosave
     * pendiente o fallido) la política la respeta y no libera esa URI.
     */
    private suspend fun releaseUnused(locations: Collection<MediaLocation>) {
        val policy = releasePolicy ?: return
        if (locations.isEmpty()) return
        session.flush()
        withContext(ioDispatcher) {
            policy.releasable(locations, session.document.value)
                .forEach { storage.releaseReadPermission(storage.uriOf(it)) }
        }
    }

    private suspend fun describe(uri: Uri): ImportCandidate {
        val location = MediaLocation(StorageProvider.SAF, uri.toString())
        return try {
            storage.persistReadPermission(uri)
            val info = storage.describe(uri)
            val kind = com.auditoria.core.asset.AssetKind.fromMimeType(info.mimeType)
            val fingerprint = when (val probe = storage.probe(location)) {
                is LocationProbe.Accessible -> probe.fingerprint
                else -> return ImportCandidate(location, info.displayName, info.mimeType, null, null, failure = "no se pudo leer el archivo")
            }
            val metadata = kind?.let { prober.probe(uri, it) }
            ImportCandidate(location, info.displayName, info.mimeType, fingerprint, metadata)
        } catch (e: IOException) {
            ImportCandidate(location, uri.lastPathSegment ?: "media", null, null, null, failure = e.message ?: "error de lectura")
        } catch (e: SecurityException) {
            ImportCandidate(location, uri.lastPathSegment ?: "media", null, null, null, failure = "sin permiso de lectura")
        } catch (e: CancellationException) {
            throw e
        } catch (e: RuntimeException) {
            // Proveedores y APIs de media lanzan también IllegalArgumentException, IllegalStateException…
            // Escaparía de la corrutina: tumbaría la app y dejaría la biblioteca «ocupada».
            ImportCandidate(location, uri.lastPathSegment ?: "media", null, null, null, failure = "no se pudo leer el archivo")
        }
    }
}

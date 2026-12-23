package com.auditoria.features.mediasource

import com.auditoria.core.asset.AssetId
import com.auditoria.core.asset.AssetKind
import com.auditoria.core.asset.AssetLibrary
import com.auditoria.core.asset.AssetRef
import com.auditoria.core.asset.Fingerprint
import com.auditoria.core.asset.MediaLocation
import com.auditoria.core.asset.MediaMetadata
import com.auditoria.core.project.ProjectType

/** Lo observado de un archivo candidato a importar (producido por los adapters). */
data class ImportCandidate(
    val location: MediaLocation,
    val displayName: String,
    val mimeType: String?,
    val fingerprint: Fingerprint?,
    val metadata: MediaMetadata?,
    /** Error de acceso o probing; si no es null el candidato se rechaza con este motivo. */
    val failure: String? = null,
)

data class ImportReport(
    val imported: List<AssetRef>,
    val duplicates: List<String>,
    val rejected: List<Pair<String, String>>,
) {
    val isEmpty: Boolean get() = imported.isEmpty() && duplicates.isEmpty() && rejected.isEmpty()

    fun summary(): String = buildList {
        if (imported.isNotEmpty()) add("${imported.size} importado${if (imported.size == 1) "" else "s"}")
        if (duplicates.isNotEmpty()) add("${duplicates.size} ya estaba${if (duplicates.size == 1) "" else "n"} en el proyecto")
        rejected.firstOrNull()?.let { (name, reason) ->
            add(if (rejected.size == 1) "$name: $reason" else "${rejected.size} rechazados ($name: $reason)")
        }
    }.joinToString(" · ").ifEmpty { "Nada que importar" }
}

/**
 * Reglas puras de importación: tipo aceptado por el proyecto, deduplicación (contra el proyecto
 * y dentro del mismo lote) y construcción de [AssetRef]. Testeable sin Android.
 */
class ImportPlanner(
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> AssetId = AssetId::random,
) {
    fun plan(projectType: ProjectType, library: AssetLibrary, candidates: List<ImportCandidate>): ImportReport {
        val imported = mutableListOf<AssetRef>()
        val duplicates = mutableListOf<String>()
        val rejected = mutableListOf<Pair<String, String>>()
        var working = library

        for (candidate in candidates) {
            val name = candidate.displayName
            if (candidate.failure != null) {
                rejected += name to candidate.failure
                continue
            }
            val kind = AssetKind.fromMimeType(candidate.mimeType)
            if (kind == null) {
                rejected += name to "tipo de archivo no soportado"
                continue
            }
            if (!projectType.accepts(kind)) {
                rejected += name to "un proyecto de ${projectType.label()} no admite ${kind.label()}"
                continue
            }
            val fingerprint = candidate.fingerprint
            if (fingerprint == null) {
                rejected += name to "no se pudo leer el archivo"
                continue
            }
            if (working.findDuplicate(candidate.location, fingerprint) != null) {
                duplicates += name
                continue
            }
            val asset = AssetRef(
                id = newId(),
                kind = kind,
                displayName = name,
                mimeType = candidate.mimeType.orEmpty(),
                location = candidate.location,
                fingerprint = fingerprint,
                metadata = candidate.metadata ?: MediaMetadata.EMPTY,
                importedAtEpochMs = clock(),
            )
            working = working.add(asset)
            imported += asset
        }
        return ImportReport(imported, duplicates, rejected)
    }
}

fun ProjectType.label(): String = when (this) {
    ProjectType.VIDEO -> "video"
    ProjectType.AUDIO -> "audio"
    ProjectType.IMAGE -> "imagen"
}

fun AssetKind.label(): String = when (this) {
    AssetKind.VIDEO -> "video"
    AssetKind.AUDIO -> "audio"
    AssetKind.IMAGE -> "imágenes"
}

/** MIME types que el selector del sistema ofrece para cada tipo de proyecto. */
fun ProjectType.pickerMimeTypes(): Array<String> = acceptedAssetKinds.map {
    when (it) {
        AssetKind.VIDEO -> "video/*"
        AssetKind.AUDIO -> "audio/*"
        AssetKind.IMAGE -> "image/*"
    }
}.sorted().toTypedArray()

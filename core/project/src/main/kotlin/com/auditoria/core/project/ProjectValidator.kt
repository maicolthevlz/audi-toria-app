package com.auditoria.core.project

/** Validación semántica de un documento (PROJECT-FORMAT.md §9). */
object ProjectValidator {

    const val MAX_NAME_LENGTH = 120

    fun validate(document: ProjectDocument): List<String> = buildList {
        val header = document.header
        if (document.schemaVersion != ProjectDocument.CURRENT_SCHEMA_VERSION) {
            add("schemaVersion ${document.schemaVersion} != ${ProjectDocument.CURRENT_SCHEMA_VERSION}")
        }
        nameError(header.name)?.let(::add)
        if (header.revision < 0) add("revision must be >= 0")
        if (header.modifiedAtEpochMs < header.createdAtEpochMs) add("modifiedAt is before createdAt")
        if (document.content.projectType != header.type) {
            add("content ${document.content.projectType} does not match project type ${header.type}")
        }
        val ids = HashSet<String>()
        document.assets.assets.forEach { asset ->
            if (!ids.add(asset.id.value)) add("duplicate asset id ${asset.id}")
            if (!header.type.accepts(asset.kind)) add("asset ${asset.id} (${asset.kind}) not accepted by ${header.type}")
        }
    }

    /** Null si el nombre es válido; mensaje de error en otro caso. */
    fun nameError(name: String): String? = when {
        name.isBlank() -> "name must not be blank"
        name.length > MAX_NAME_LENGTH -> "name longer than $MAX_NAME_LENGTH characters"
        name.any { it.isISOControl() } -> "name contains control characters"
        else -> null
    }
}

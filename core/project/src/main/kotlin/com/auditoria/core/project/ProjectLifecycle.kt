package com.auditoria.core.project

/**
 * Operaciones puras del ciclo de vida (TECHNICAL-ROADMAP FASE 2): create, rename, duplicate, touch.
 * La persistencia es responsabilidad de [ProjectStore]; aquí solo se construyen documentos válidos.
 */
class ProjectLifecycle(
    private val appVersion: String,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> ProjectId = ProjectId::random,
) {

    fun create(type: ProjectType, name: String): ProjectDocument {
        val cleanName = requireValidName(name)
        val now = clock()
        val content: ProjectContent = when (type) {
            ProjectType.VIDEO -> VideoContent()
            ProjectType.AUDIO -> AudioContent()
            ProjectType.IMAGE -> ImageContent()
        }
        return ProjectDocument(
            header = ProjectHeader(
                id = newId(),
                type = type,
                name = cleanName,
                createdAtEpochMs = now,
                modifiedAtEpochMs = now,
                revision = 0,
                appVersion = appVersion,
            ),
            content = content,
        )
    }

    fun rename(document: ProjectDocument, name: String): ProjectDocument {
        val cleanName = requireValidName(name)
        if (cleanName == document.header.name) return document
        return touch(document.copy(header = document.header.copy(name = cleanName)))
    }

    /** Copia independiente con nueva identidad. Los assets siguen apuntando a los mismos originales. */
    fun duplicate(document: ProjectDocument, name: String): ProjectDocument {
        val cleanName = requireValidName(name)
        val now = clock()
        return document.copy(
            header = document.header.copy(
                id = newId(),
                name = cleanName,
                createdAtEpochMs = now,
                modifiedAtEpochMs = now,
                revision = 0,
                appVersion = appVersion,
            ),
        )
    }

    /** Marca una modificación: incrementa la revisión y actualiza modifiedAt. */
    fun touch(document: ProjectDocument): ProjectDocument {
        val header = document.header
        return document.copy(
            header = header.copy(
                revision = header.revision + 1,
                modifiedAtEpochMs = maxOf(clock(), header.modifiedAtEpochMs),
                appVersion = appVersion,
            ),
        )
    }

    fun defaultName(type: ProjectType, existing: Collection<String>): String {
        val base = when (type) {
            ProjectType.VIDEO -> "Video"
            ProjectType.AUDIO -> "Audio"
            ProjectType.IMAGE -> "Imagen"
        }
        var index = 1
        while ("$base $index" in existing) index++
        return "$base $index"
    }

    private fun requireValidName(name: String): String {
        val clean = name.trim()
        ProjectValidator.nameError(clean)?.let { throw IllegalArgumentException(it) }
        return clean
    }
}

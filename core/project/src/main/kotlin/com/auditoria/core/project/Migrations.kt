package com.auditoria.core.project

import kotlinx.serialization.json.JsonObject

class MigrationException(message: String) : Exception(message)

/**
 * Migración pura de un paso `fromVersion → fromVersion + 1` sobre el JSON del documento
 * (PROJECT-FORMAT.md §8). Nunca debe perder datos: lo que no entiende lo conserva.
 */
interface ProjectMigration {
    val fromVersion: Int
    fun migrate(document: JsonObject): JsonObject
}

/** Cadena ordenada de migraciones. Valida que no haya huecos ni duplicados. */
class MigrationChain(migrations: List<ProjectMigration>) {

    private val byVersion: Map<Int, ProjectMigration> = migrations.associateBy { it.fromVersion }

    init {
        require(byVersion.size == migrations.size) { "duplicate migration fromVersion" }
    }

    fun migrate(document: JsonObject, from: Int, to: Int): JsonObject {
        require(from <= to) { "cannot migrate backwards ($from → $to)" }
        var current = document
        for (version in from until to) {
            val step = byVersion[version] ?: throw MigrationException("no migration from V$version")
            current = step.migrate(current)
        }
        return current
    }

    companion object {
        /** V1 es el primer formato: aún no hay migraciones registradas. */
        val CURRENT = MigrationChain(emptyList())
    }
}

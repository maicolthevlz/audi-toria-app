package com.auditoria.core.project

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.security.MessageDigest

/** Resultado tipificado de decodificar un documento (PERSISTENCE-RECOVERY.md §6). */
sealed interface DecodeResult {
    data class Success(val document: ProjectDocument, val migratedFrom: Int?) : DecodeResult

    /** Parseo o checksum fallan: el archivo no es confiable. */
    data class Corrupted(val reason: String) : DecodeResult

    /** Escrito por una versión más nueva de la app: se rechaza sin degradar. */
    data class FutureVersion(val schemaVersion: Int) : DecodeResult

    /** Estructura correcta pero semánticamente inválida. */
    data class Invalid(val errors: List<String>) : DecodeResult
}

/**
 * Formato físico V1 (PROJECT-FORMAT.md §7): JSON UTF-8 con sobre de integridad.
 *
 * ```json
 * {"format":"auditoria-project","schemaVersion":1,"checksum":"sha256:…","document":{…}}
 * ```
 *
 * El checksum es SHA-256 de la codificación compacta y determinista de `document`.
 * Las migraciones operan sobre JSON antes de decodificar a tipos (puras y testeables).
 */
class ProjectCodec(
    private val migrations: MigrationChain = MigrationChain.CURRENT,
) {
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = false
        classDiscriminator = "kind"
    }

    fun encode(document: ProjectDocument): String {
        val element = json.encodeToJsonElement(ProjectDocument.serializer(), document)
        val envelope = buildJsonObject {
            put(KEY_FORMAT, JsonPrimitive(FORMAT_ID))
            put(KEY_SCHEMA, JsonPrimitive(document.schemaVersion))
            put(KEY_CHECKSUM, JsonPrimitive(checksumOf(element)))
            put(KEY_DOCUMENT, element)
        }
        return json.encodeToString(JsonElement.serializer(), envelope)
    }

    fun decode(text: String): DecodeResult {
        val envelope = try {
            json.parseToJsonElement(text).jsonObject
        } catch (e: SerializationException) {
            return DecodeResult.Corrupted("invalid JSON: ${e.message}")
        } catch (e: IllegalArgumentException) {
            return DecodeResult.Corrupted("invalid envelope: ${e.message}")
        }

        if (envelope[KEY_FORMAT]?.jsonPrimitive?.contentOrNull != FORMAT_ID) {
            return DecodeResult.Corrupted("not an Audi-toria project")
        }
        val schemaVersion = envelope[KEY_SCHEMA]?.jsonPrimitive?.intOrNull
            ?: return DecodeResult.Corrupted("missing schemaVersion")
        val documentElement = envelope[KEY_DOCUMENT] as? JsonObject
            ?: return DecodeResult.Corrupted("missing document")
        val storedChecksum = envelope[KEY_CHECKSUM]?.jsonPrimitive?.contentOrNull
            ?: return DecodeResult.Corrupted("missing checksum")
        if (storedChecksum != checksumOf(documentElement)) {
            return DecodeResult.Corrupted("checksum mismatch")
        }

        if (schemaVersion > ProjectDocument.CURRENT_SCHEMA_VERSION) {
            return DecodeResult.FutureVersion(schemaVersion)
        }
        if (schemaVersion < 1) return DecodeResult.Corrupted("invalid schemaVersion $schemaVersion")

        val migrated = try {
            migrations.migrate(documentElement, from = schemaVersion, to = ProjectDocument.CURRENT_SCHEMA_VERSION)
        } catch (e: MigrationException) {
            return DecodeResult.Corrupted("migration failed: ${e.message}")
        }

        val document = try {
            json.decodeFromJsonElement(ProjectDocument.serializer(), migrated)
        } catch (e: SerializationException) {
            return DecodeResult.Corrupted("schema mismatch: ${e.message}")
        } catch (e: IllegalArgumentException) {
            return DecodeResult.Invalid(listOf(e.message ?: "invalid value"))
        }

        val errors = ProjectValidator.validate(document)
        if (errors.isNotEmpty()) return DecodeResult.Invalid(errors)
        return DecodeResult.Success(document, migratedFrom = schemaVersion.takeIf { it != document.schemaVersion })
    }

    private fun checksumOf(element: JsonElement): String {
        val bytes = json.encodeToString(JsonElement.serializer(), element).toByteArray(Charsets.UTF_8)
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return "sha256:" + digest.joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val FORMAT_ID = "auditoria-project"
        private const val KEY_FORMAT = "format"
        private const val KEY_SCHEMA = "schemaVersion"
        private const val KEY_CHECKSUM = "checksum"
        private const val KEY_DOCUMENT = "document"
    }
}

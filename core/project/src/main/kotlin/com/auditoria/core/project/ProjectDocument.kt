package com.auditoria.core.project

import com.auditoria.core.asset.AssetKind
import com.auditoria.core.asset.AssetLibrary
import com.auditoria.core.foundation.Rational
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.UUID

/** Identidad inmutable del proyecto (PROJECT-FORMAT.md §3). */
@Serializable
@JvmInline
value class ProjectId(val value: String) {
    init {
        require(value.isNotBlank()) { "ProjectId must not be blank" }
        // Se usa como nombre de directorio: solo caracteres seguros.
        require(value.all { it.isLetterOrDigit() || it == '-' }) { "ProjectId contains unsafe characters: $value" }
    }

    override fun toString(): String = value

    companion object {
        fun random(): ProjectId = ProjectId(UUID.randomUUID().toString())
    }
}

@Serializable
enum class ProjectType(val acceptedAssetKinds: Set<AssetKind>) {
    /** Video compone video, audio e imagen. */
    @SerialName("VIDEO") VIDEO(setOf(AssetKind.VIDEO, AssetKind.AUDIO, AssetKind.IMAGE)),

    /** Audio solo trabaja con fuentes de audio. */
    @SerialName("AUDIO") AUDIO(setOf(AssetKind.AUDIO)),

    /** Imagen compone imágenes. */
    @SerialName("IMAGE") IMAGE(setOf(AssetKind.IMAGE)),
    ;

    fun accepts(kind: AssetKind): Boolean = kind in acceptedAssetKinds
}

@Serializable
data class ProjectHeader(
    val id: ProjectId,
    val type: ProjectType,
    val name: String,
    val createdAtEpochMs: Long,
    val modifiedAtEpochMs: Long,
    /** Monótono: aumenta con cada modificación aplicada al documento. */
    val revision: Long,
    /** Versión de la app que escribió el documento por última vez. */
    val appVersion: String,
)

@Serializable
data class CanvasSize(val width: Int, val height: Int) {
    init {
        require(width in 1..MAX_DIMENSION && height in 1..MAX_DIMENSION) { "Invalid canvas size ${width}x$height" }
    }

    companion object {
        const val MAX_DIMENSION = 16_384
    }
}

@Serializable
data class FrameRate(val numerator: Long, val denominator: Long) {
    init {
        require(numerator > 0 && denominator > 0) { "Invalid frame rate $numerator/$denominator" }
    }

    fun toRational(): Rational = Rational.of(numerator, denominator)
}

/**
 * Contenido específico por tipo (PROJECT-FORMAT.md §4). En V1 solo contiene la configuración
 * de composición; timeline y scene se añadirán con sus motores (FASES 6 y 8) mediante migración.
 */
@Serializable
sealed interface ProjectContent {
    val projectType: ProjectType
}

@Serializable
@SerialName("video")
data class VideoContent(
    val canvas: CanvasSize = CanvasSize(1920, 1080),
    val frameRate: FrameRate = FrameRate(30, 1),
) : ProjectContent {
    override val projectType: ProjectType get() = ProjectType.VIDEO
}

@Serializable
@SerialName("audio")
data class AudioContent(
    val sampleRateHz: Int = 48_000,
    val channelCount: Int = 2,
) : ProjectContent {
    override val projectType: ProjectType get() = ProjectType.AUDIO
}

@Serializable
@SerialName("image")
data class ImageContent(
    val canvas: CanvasSize = CanvasSize(2048, 2048),
    val backgroundArgb: Long = 0xFFFFFFFF,
) : ProjectContent {
    override val projectType: ProjectType get() = ProjectType.IMAGE
}

/** Documento único, autocontenido y versionado. No contiene media: solo referencias (AssetRef). */
@Serializable
data class ProjectDocument(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val header: ProjectHeader,
    val content: ProjectContent,
    val assets: AssetLibrary = AssetLibrary.EMPTY,
    /** Etiquetas libres; mapa ordenado para serialización estable. */
    val tags: Map<String, String> = emptyMap(),
) {
    val id: ProjectId get() = header.id
    val type: ProjectType get() = header.type

    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
    }
}

/** Resumen ligero para listados (Home), sin exponer el documento completo a la UI. */
data class ProjectSummary(
    val id: ProjectId,
    val type: ProjectType,
    val name: String,
    val modifiedAtEpochMs: Long,
    val assetCount: Int,
    val revision: Long,
) {
    companion object {
        fun of(document: ProjectDocument) = ProjectSummary(
            id = document.id,
            type = document.type,
            name = document.header.name,
            modifiedAtEpochMs = document.header.modifiedAtEpochMs,
            assetCount = document.assets.size,
            revision = document.header.revision,
        )
    }
}

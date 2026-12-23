package com.auditoria.core.asset

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.UUID

/** Identidad estable de un asset dentro de un proyecto (ASSET-MODEL.md §3). */
@Serializable
@JvmInline
value class AssetId(val value: String) {
    init {
        require(value.isNotBlank()) { "AssetId must not be blank" }
    }

    override fun toString(): String = value

    companion object {
        fun random(): AssetId = AssetId(UUID.randomUUID().toString())
    }
}

@Serializable
enum class AssetKind {
    @SerialName("VIDEO") VIDEO,
    @SerialName("AUDIO") AUDIO,
    @SerialName("IMAGE") IMAGE,
    ;

    companion object {
        /** Clasifica un MIME type. Devuelve null para tipos que Audi-toria no importa. */
        fun fromMimeType(mimeType: String?): AssetKind? {
            val type = mimeType?.lowercase()?.substringBefore('/') ?: return null
            return when (type) {
                "video" -> VIDEO
                "audio" -> AUDIO
                "image" -> IMAGE
                else -> null
            }
        }
    }
}

/** Proveedor de almacenamiento de una ubicación. El dominio nunca interpreta la URI. */
@Serializable
enum class StorageProvider {
    /** URI `content://` obtenida con Storage Access Framework y permiso persistido. */
    @SerialName("SAF") SAF,

    /** Archivo dentro del almacenamiento privado de la app (copias de trabajo, generados). */
    @SerialName("APP_PRIVATE") APP_PRIVATE,
}

@Serializable
data class MediaLocation(
    val provider: StorageProvider,
    val uri: String,
) {
    init {
        require(uri.isNotBlank()) { "MediaLocation.uri must not be blank" }
    }
}

/**
 * Identidad débil pero estable del archivo (ASSET-MODEL.md §2, §6.3):
 * tamaño + fecha de modificación + hash de los primeros bytes.
 */
@Serializable
data class Fingerprint(
    val sizeBytes: Long,
    val lastModifiedEpochMs: Long? = null,
    val headSha256: String,
) {
    init {
        require(sizeBytes >= 0) { "sizeBytes must be >= 0" }
        require(headSha256.isNotBlank()) { "headSha256 must not be blank" }
    }

    /**
     * Mismo contenido. `lastModified` no se compara: muchos proveedores SAF lo reportan de forma
     * inconsistente (o no lo reportan). Tamaño + hash de cabecera es la señal de identidad.
     */
    fun matches(other: Fingerprint): Boolean =
        sizeBytes == other.sizeBytes && headSha256 == other.headSha256
}

/** Metadata congelada al importar (ASSET-MODEL.md §7). Campos nulos = no aplica o desconocido. */
@Serializable
data class MediaMetadata(
    val durationUs: Long? = null,
    val width: Int? = null,
    val height: Int? = null,
    val rotationDegrees: Int? = null,
    val frameRateMilli: Int? = null,
    val sampleRateHz: Int? = null,
    val channelCount: Int? = null,
    val bitrate: Int? = null,
) {
    /** Dimensiones tal como se muestran (aplicando rotación). */
    val displaySize: Pair<Int, Int>?
        get() {
            val w = width ?: return null
            val h = height ?: return null
            return if (rotationDegrees == 90 || rotationDegrees == 270) h to w else w to h
        }

    companion object {
        val EMPTY = MediaMetadata()
    }
}

/** Referencia estable a un archivo de media que el proyecto no controla. */
@Serializable
data class AssetRef(
    val id: AssetId,
    val kind: AssetKind,
    val displayName: String,
    val mimeType: String,
    val location: MediaLocation,
    val fingerprint: Fingerprint,
    val metadata: MediaMetadata = MediaMetadata.EMPTY,
    val importedAtEpochMs: Long,
)

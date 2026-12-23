package com.auditoria.media.engine

import android.content.Context
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.auditoria.core.asset.AssetKind
import com.auditoria.core.asset.MediaMetadata
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/** Error tipificado de probing: el archivo abre pero no se puede describir. */
class MediaProbeException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * Inspección de media (TECHNICAL-ROADMAP FASE 5): duración, dimensiones, rotación, fps, sample rate.
 * Usa APIs del framework (MediaExtractor/MediaMetadataRetriever/BitmapFactory); los tipos de plataforma
 * nunca salen de este módulo: el resultado es [MediaMetadata] del dominio.
 */
class MediaProber(
    private val context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {

    suspend fun probe(uri: Uri, kind: AssetKind): MediaMetadata = withContext(ioDispatcher) {
        when (kind) {
            AssetKind.IMAGE -> probeImage(uri)
            AssetKind.VIDEO, AssetKind.AUDIO -> probeTimed(uri, kind)
        }
    }

    private fun probeImage(uri: Uri): MediaMetadata {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        // Con inJustDecodeBounds, decodeStream siempre devuelve null: el resultado no indica si se
        // pudo abrir. Solo un stream null lo indica; las dimensiones se comprueban abajo.
        val stream = context.contentResolver.openInputStream(uri)
            ?: throw MediaProbeException("No se pudo abrir la imagen")
        stream.use { BitmapFactory.decodeStream(it, null, options) }
        if (options.outWidth <= 0 || options.outHeight <= 0) {
            throw MediaProbeException("Formato de imagen no soportado")
        }
        val rotation = runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                when (ExifInterface(stream).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90, ExifInterface.ORIENTATION_TRANSPOSE -> 90
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    ExifInterface.ORIENTATION_ROTATE_270, ExifInterface.ORIENTATION_TRANSVERSE -> 270
                    else -> 0
                }
            }
        }.getOrNull() ?: 0
        return MediaMetadata(width = options.outWidth, height = options.outHeight, rotationDegrees = rotation)
    }

    private fun probeTimed(uri: Uri, kind: AssetKind): MediaMetadata {
        var width: Int? = null
        var height: Int? = null
        var frameRateMilli: Int? = null
        var sampleRate: Int? = null
        var channels: Int? = null
        var durationUs: Long? = null
        var hasVideo = false
        var hasAudio = false

        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                if (format.containsKey(MediaFormat.KEY_DURATION)) {
                    durationUs = maxOf(durationUs ?: 0L, format.getLong(MediaFormat.KEY_DURATION))
                }
                when {
                    mime.startsWith("video/") && !hasVideo -> {
                        hasVideo = true
                        width = format.intOrNull(MediaFormat.KEY_WIDTH)
                        height = format.intOrNull(MediaFormat.KEY_HEIGHT)
                        frameRateMilli = format.frameRateMilli()
                    }
                    mime.startsWith("audio/") && !hasAudio -> {
                        hasAudio = true
                        sampleRate = format.intOrNull(MediaFormat.KEY_SAMPLE_RATE)
                        channels = format.intOrNull(MediaFormat.KEY_CHANNEL_COUNT)
                    }
                }
            }
        } catch (e: IOException) {
            throw MediaProbeException("Contenedor no soportado: ${e.message}", e)
        } catch (e: IllegalArgumentException) {
            throw MediaProbeException("Contenedor no soportado: ${e.message}", e)
        } finally {
            extractor.release()
        }

        if (kind == AssetKind.VIDEO && !hasVideo) throw MediaProbeException("El archivo no contiene pista de video")
        if (kind == AssetKind.AUDIO && !hasAudio) throw MediaProbeException("El archivo no contiene pista de audio")

        var rotation: Int? = null
        var bitrate: Int? = null
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.let {
                if (durationUs == null || durationUs == 0L) durationUs = it * 1_000
            }
            if (hasVideo) {
                rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull()
            }
            bitrate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull()
        } catch (e: RuntimeException) {
            // Metadata opcional: el extractor ya validó el contenedor.
        } finally {
            runCatching { retriever.release() }
        }

        return MediaMetadata(
            durationUs = durationUs,
            width = width,
            height = height,
            rotationDegrees = rotation,
            frameRateMilli = frameRateMilli,
            sampleRateHz = sampleRate,
            channelCount = channels,
            bitrate = bitrate,
        )
    }

    private fun MediaFormat.intOrNull(key: String): Int? =
        if (containsKey(key)) runCatching { getInteger(key) }.getOrNull() else null

    private fun MediaFormat.frameRateMilli(): Int? {
        if (!containsKey(MediaFormat.KEY_FRAME_RATE)) return null
        // Según el contenedor, KEY_FRAME_RATE puede ser Integer o Float.
        return runCatching { getInteger(MediaFormat.KEY_FRAME_RATE) * 1_000 }
            .recoverCatching { (getFloat(MediaFormat.KEY_FRAME_RATE) * 1_000).toInt() }
            .getOrNull()
    }
}

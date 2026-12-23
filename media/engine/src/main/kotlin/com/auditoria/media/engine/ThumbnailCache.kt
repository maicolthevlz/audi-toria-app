package com.auditoria.media.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.LruCache
import com.auditoria.core.asset.AssetKind
import com.auditoria.core.asset.AssetRef
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Miniaturas y previews reducidos (CACHE-PROXY.md): derivados desechables en `cacheDir`.
 * La clave incluye la huella del asset: si el original cambia, la miniatura se invalida sola.
 * Borrar este directorio nunca afecta a un proyecto.
 *
 * Presupuesto de memoria acotado (dispositivos modestos): LRU en RAM de [memoryBudgetBytes]
 * y decodificación siempre submuestreada (nunca se decodifica el original a tamaño completo).
 */
class ThumbnailCache(
    private val context: Context,
    private val uriResolver: (AssetRef) -> Uri,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    memoryBudgetBytes: Int = defaultMemoryBudget(),
) {
    private val dir = File(context.cacheDir, "thumbnails")
    private val generationLock = Mutex()

    private val memory = object : LruCache<String, Bitmap>(memoryBudgetBytes) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    /** Devuelve un bitmap cuyo lado mayor es ≤ [maxPx], o null si el asset no tiene representación visual. */
    suspend fun load(asset: AssetRef, maxPx: Int): Bitmap? {
        val key = keyOf(asset, maxPx)
        memory.get(key)?.let { return it }
        return withContext(ioDispatcher) {
            generationLock.withLock {
                memory.get(key)?.let { return@withLock it }
                val file = File(dir, "$key.jpg")
                val bitmap = (if (file.exists()) BitmapFactory.decodeFile(file.path) else null)
                    ?: generate(asset, maxPx)?.also { write(file, it) }
                bitmap?.also { memory.put(key, it) }
            }
        }
    }

    fun clear() {
        memory.evictAll()
        dir.deleteRecursively()
    }

    fun trimMemory() = memory.evictAll()

    private fun generate(asset: AssetRef, maxPx: Int): Bitmap? = runCatching {
        val uri = uriResolver(asset)
        when (asset.kind) {
            AssetKind.IMAGE -> decodeImage(uri, maxPx, asset.metadata.rotationDegrees ?: 0)
            AssetKind.VIDEO -> videoFrame(uri, maxPx, asset.metadata.durationUs)
            AssetKind.AUDIO -> embeddedPicture(uri, maxPx)
        }
    }.getOrNull()

    private fun decodeImage(uri: Uri, maxPx: Int, rotation: Int): Bitmap? {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0) return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, maxPx)
            inPreferredConfig = Bitmap.Config.RGB_565.takeIf { maxPx <= SMALL_THRESHOLD } ?: Bitmap.Config.ARGB_8888
        }
        val decoded = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) } ?: return null
        return scaleAndRotate(decoded, maxPx, rotation)
    }

    private fun videoFrame(uri: Uri, maxPx: Int, durationUs: Long?): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            // Un fotograma representativo: 10 % de la duración, como máximo a los 3 s.
            val timeUs = durationUs?.let { minOf(it / 10, 3_000_000L) } ?: 0L
            val frame = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, maxPx, maxPx)
            } else {
                retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            }
            frame?.let { scaleAndRotate(it, maxPx, 0) }
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun embeddedPicture(uri: Uri, maxPx: Int): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            val bytes = retriever.embeddedPicture ?: return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val options = BitmapFactory.Options().apply {
                inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, maxPx)
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.let { scaleAndRotate(it, maxPx, 0) }
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun scaleAndRotate(source: Bitmap, maxPx: Int, rotation: Int): Bitmap {
        val largest = maxOf(source.width, source.height)
        val scale = if (largest > maxPx) maxPx.toFloat() / largest else 1f
        if (scale == 1f && rotation == 0) return source
        val matrix = Matrix().apply {
            postScale(scale, scale)
            if (rotation != 0) postRotate(rotation.toFloat())
        }
        val result = Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
        if (result !== source) source.recycle()
        return result
    }

    private fun write(file: File, bitmap: Bitmap) {
        runCatching {
            dir.mkdirs()
            val tmp = File(dir, "${file.name}.tmp")
            FileOutputStream(tmp).use { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            tmp.renameTo(file)
        }
    }

    private fun keyOf(asset: AssetRef, maxPx: Int): String =
        "${asset.id.value}-${asset.fingerprint.headSha256.take(16)}-$maxPx"

    companion object {
        private const val SMALL_THRESHOLD = 256

        fun sampleSize(width: Int, height: Int, maxPx: Int): Int {
            var sample = 1
            while (maxOf(width, height) / (sample * 2) >= maxPx) sample *= 2
            return sample
        }

        private fun defaultMemoryBudget(): Int =
            (Runtime.getRuntime().maxMemory() / 16).coerceAtMost(32L * 1024 * 1024).toInt()
    }
}

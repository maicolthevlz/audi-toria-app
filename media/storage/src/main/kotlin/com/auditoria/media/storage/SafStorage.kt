package com.auditoria.media.storage

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.auditoria.core.asset.AssetLocator
import com.auditoria.core.asset.Fingerprint
import com.auditoria.core.asset.LocationProbe
import com.auditoria.core.asset.MediaLocation
import com.auditoria.core.asset.StorageProvider
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/** Lo que el proveedor SAF declara sobre un documento. */
data class DocumentInfo(
    val displayName: String,
    val mimeType: String?,
    val sizeBytes: Long?,
    val lastModifiedEpochMs: Long?,
)

/**
 * Adapter de Storage Access Framework (ASSET-MODEL.md §5.1, §8).
 * Solo lectura: Audi-toria nunca escribe sobre la media original del usuario.
 */
class SafStorage(
    private val resolver: ContentResolver,
    private val appPrivateRoot: File,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : AssetLocator {

    /** Conserva el acceso de lectura tras reinicios. Devuelve false si el proveedor no lo permite. */
    fun persistReadPermission(uri: Uri): Boolean = try {
        resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        true
    } catch (e: SecurityException) {
        false
    }

    /**
     * Libera un permiso de lectura persistido. Android limita cuántos conserva cada app y descarta
     * los más antiguos al superarlo: liberar los que ya no usa ningún proyecto protege a los demás.
     * Solo debe llamarse con URIs que ningún proyecto referencia (ver PermissionReleasePolicy).
     */
    fun releaseReadPermission(uri: Uri) {
        try {
            resolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: SecurityException) {
            // No había permiso persistido para esta URI (o el proveedor ya lo revocó): nada que liberar.
        }
    }

    fun hasPersistedReadPermission(uri: Uri): Boolean =
        resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }

    suspend fun describe(uri: Uri): DocumentInfo = withContext(ioDispatcher) {
        var name: String? = null
        var size: Long? = null
        var modified: Long? = null
        resolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let {
                    if (!cursor.isNull(it)) name = cursor.getString(it)
                }
                cursor.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 }?.let {
                    if (!cursor.isNull(it)) size = cursor.getLong(it)
                }
                cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED).takeIf { it >= 0 }?.let {
                    if (!cursor.isNull(it)) modified = cursor.getLong(it)
                }
            }
        }
        DocumentInfo(
            displayName = name ?: uri.lastPathSegment ?: "media",
            mimeType = resolver.getType(uri),
            sizeBytes = size,
            lastModifiedEpochMs = modified,
        )
    }

    /** Huella: tamaño + SHA-256 de los primeros [HEAD_BYTES] (ASSET-MODEL.md §6.3). */
    suspend fun fingerprint(uri: Uri, declared: DocumentInfo? = null): Fingerprint = withContext(ioDispatcher) {
        val stream = openStream(uri) ?: throw FileNotFoundException("No se pudo abrir $uri")
        stream.use { input ->
            val (head, readSize) = hashHead(input)
            val size = declared?.sizeBytes ?: (readSize + input.skipFully())
            Fingerprint(sizeBytes = size, lastModifiedEpochMs = declared?.lastModifiedEpochMs, headSha256 = head)
        }
    }

    override suspend fun probe(location: MediaLocation): LocationProbe = withContext(ioDispatcher) {
        val uri = uriOf(location)
        try {
            val info = if (location.provider == StorageProvider.SAF) describe(uri) else null
            LocationProbe.Accessible(fingerprint(uri, info))
        } catch (e: SecurityException) {
            LocationProbe.PermissionDenied
        } catch (e: FileNotFoundException) {
            LocationProbe.NotFound
        } catch (e: IllegalArgumentException) {
            // Algunos proveedores lanzan IAE para documentos que ya no existen.
            LocationProbe.NotFound
        } catch (e: IOException) {
            LocationProbe.Unreadable(e.message ?: "error de lectura")
        }
    }

    fun uriOf(location: MediaLocation): Uri = when (location.provider) {
        StorageProvider.SAF -> Uri.parse(location.uri)
        StorageProvider.APP_PRIVATE -> Uri.fromFile(File(appPrivateRoot, location.uri))
    }

    private fun openStream(uri: Uri): InputStream? = resolver.openInputStream(uri)

    private fun hashHead(input: InputStream): Pair<String, Long> {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(8 * 1024)
        var total = 0L
        while (total < HEAD_BYTES) {
            val wanted = minOf(buffer.size.toLong(), HEAD_BYTES - total).toInt()
            val read = input.read(buffer, 0, wanted)
            if (read < 0) break
            digest.update(buffer, 0, read)
            total += read
        }
        return digest.digest().joinToString("") { "%02x".format(it) } to total
    }

    private fun InputStream.skipFully(): Long {
        var skipped = 0L
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = read(buffer)
            if (read < 0) return skipped
            skipped += read
        }
    }

    companion object {
        const val HEAD_BYTES = 64L * 1024
    }
}

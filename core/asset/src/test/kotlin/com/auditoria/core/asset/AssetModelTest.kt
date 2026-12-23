package com.auditoria.core.asset

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AssetModelTest {

    private val fp = Fingerprint(sizeBytes = 1_000, lastModifiedEpochMs = 10, headSha256 = "abc")
    private val asset = AssetRef(
        id = AssetId("a1"),
        kind = AssetKind.VIDEO,
        displayName = "clip.mp4",
        mimeType = "video/mp4",
        location = MediaLocation(StorageProvider.SAF, "content://x/1"),
        fingerprint = fp,
        importedAtEpochMs = 0,
    )

    @Test
    fun kindFromMimeType() {
        assertEquals(AssetKind.VIDEO, AssetKind.fromMimeType("video/mp4"))
        assertEquals(AssetKind.AUDIO, AssetKind.fromMimeType("AUDIO/mpeg"))
        assertEquals(AssetKind.IMAGE, AssetKind.fromMimeType("image/png"))
        assertNull(AssetKind.fromMimeType("application/pdf"))
        assertNull(AssetKind.fromMimeType(null))
    }

    @Test
    fun fingerprintIgnoresLastModified() {
        assertTrue(fp.matches(fp.copy(lastModifiedEpochMs = 99)))
        assertFalse(fp.matches(fp.copy(sizeBytes = 1_001)))
        assertFalse(fp.matches(fp.copy(headSha256 = "zzz")))
    }

    @Test
    fun displaySizeAppliesRotation() {
        assertEquals(1080 to 1920, MediaMetadata(width = 1920, height = 1080, rotationDegrees = 90).displaySize)
        assertEquals(1920 to 1080, MediaMetadata(width = 1920, height = 1080).displaySize)
        assertNull(MediaMetadata.EMPTY.displaySize)
    }

    @Test
    fun resolverMapsProbesToStatus() {
        assertEquals(AssetStatus.AVAILABLE, AssetStatusResolver.resolve(asset, LocationProbe.Accessible(fp)))
        assertEquals(
            AssetStatus.REPLACED,
            AssetStatusResolver.resolve(asset, LocationProbe.Accessible(fp.copy(headSha256 = "other"))),
        )
        assertEquals(AssetStatus.MISSING, AssetStatusResolver.resolve(asset, LocationProbe.NotFound))
        assertEquals(AssetStatus.PERMISSION_LOST, AssetStatusResolver.resolve(asset, LocationProbe.PermissionDenied))
        assertEquals(AssetStatus.CORRUPTED, AssetStatusResolver.resolve(asset, LocationProbe.Unreadable("eof")))
    }

    @Test
    fun libraryIsImmutableAndDetectsDuplicates() {
        val empty = AssetLibrary.EMPTY
        val one = empty.add(asset)
        assertEquals(0, empty.size)
        assertEquals(1, one.size)
        assertSame(asset, one.findDuplicate(asset.location, fp.copy(headSha256 = "different")))
        assertSame(asset, one.findDuplicate(MediaLocation(StorageProvider.SAF, "content://y"), fp))
        assertNull(one.findDuplicate(MediaLocation(StorageProvider.SAF, "content://y"), fp.copy(sizeBytes = 2)))
        assertEquals(0, one.remove(asset.id).size)
    }

    @Test(expected = IllegalArgumentException::class)
    fun libraryRejectsDuplicateIds() {
        AssetLibrary.EMPTY.add(asset).add(asset)
    }
}

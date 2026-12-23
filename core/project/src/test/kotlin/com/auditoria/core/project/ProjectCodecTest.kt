package com.auditoria.core.project

import com.auditoria.core.asset.AssetId
import com.auditoria.core.asset.AssetKind
import com.auditoria.core.asset.AssetRef
import com.auditoria.core.asset.Fingerprint
import com.auditoria.core.asset.MediaLocation
import com.auditoria.core.asset.MediaMetadata
import com.auditoria.core.asset.StorageProvider
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectCodecTest {

    private val lifecycle = ProjectLifecycle(appVersion = "test", clock = { 1_000L })
    private val codec = ProjectCodec()

    private fun asset(kind: AssetKind, n: Int = 1) = AssetRef(
        id = AssetId("a$n"),
        kind = kind,
        displayName = "f$n",
        mimeType = "${kind.name.lowercase()}/x",
        location = MediaLocation(StorageProvider.SAF, "content://x/$n"),
        fingerprint = Fingerprint(sizeBytes = 10, lastModifiedEpochMs = null, headSha256 = "h$n"),
        metadata = MediaMetadata(durationUs = 5_000_000, width = 1920, height = 1080),
        importedAtEpochMs = 1,
    )

    @Test
    fun roundTripsAllProjectTypes() {
        ProjectType.entries.forEach { type ->
            val doc = lifecycle.create(type, "Proyecto ${type.name}")
            val decoded = codec.decode(codec.encode(doc))
            assertEquals(DecodeResult.Success(doc, migratedFrom = null), decoded)
        }
    }

    @Test
    fun roundTripsAssetsAndTags() {
        val doc = lifecycle.create(ProjectType.VIDEO, "Con assets").let {
            it.copy(assets = it.assets.add(asset(AssetKind.VIDEO)).add(asset(AssetKind.IMAGE, 2)), tags = mapOf("k" to "v"))
        }
        assertEquals(doc, (codec.decode(codec.encode(doc)) as DecodeResult.Success).document)
    }

    @Test
    fun encodingIsDeterministic() {
        val doc = lifecycle.create(ProjectType.IMAGE, "Determinista")
        assertEquals(codec.encode(doc), codec.encode(doc))
    }

    @Test
    fun detectsCorruption() {
        val doc = lifecycle.create(ProjectType.AUDIO, "Audio")
        val text = codec.encode(doc)
        assertTrue(codec.decode(text.dropLast(5)) is DecodeResult.Corrupted)
        assertTrue(codec.decode(text.replace("\"Audio\"", "\"Audio2\"")) is DecodeResult.Corrupted)
        assertTrue(codec.decode("{}") is DecodeResult.Corrupted)
        assertTrue(codec.decode("") is DecodeResult.Corrupted)
    }

    @Test
    fun rejectsInvalidSemantics() {
        val doc = lifecycle.create(ProjectType.AUDIO, "Audio")
        // Un proyecto de audio no acepta video: el validador lo rechaza aunque el checksum sea válido.
        val invalid = doc.copy(assets = doc.assets.add(asset(AssetKind.VIDEO)))
        val result = codec.decode(codec.encode(invalid))
        assertTrue(result is DecodeResult.Invalid)
    }

    @Test
    fun migrationChainAppliesStepsInOrder() {
        val chain = MigrationChain(
            listOf(
                object : ProjectMigration {
                    override val fromVersion = 1
                    override fun migrate(document: JsonObject) = JsonObject(document + ("v2" to JsonPrimitive(true)))
                },
                object : ProjectMigration {
                    override val fromVersion = 2
                    override fun migrate(document: JsonObject) = JsonObject(document + ("v3" to JsonPrimitive(true)))
                },
            ),
        )
        val out = chain.migrate(JsonObject(mapOf("keep" to JsonPrimitive(1))), from = 1, to = 3)
        assertEquals(setOf("keep", "v2", "v3"), out.keys)
    }

    @Test(expected = MigrationException::class)
    fun migrationChainFailsOnGap() {
        MigrationChain(emptyList()).migrate(JsonObject(emptyMap()), from = 1, to = 2)
    }
}

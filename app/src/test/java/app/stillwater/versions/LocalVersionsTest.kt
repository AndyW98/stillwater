package app.stillwater.versions

import app.stillwater.core.model.FileKind
import app.stillwater.core.model.IngestStatus
import app.stillwater.core.model.Origin
import app.stillwater.core.model.StorageMode
import app.stillwater.data.db.LocalFileEntity
import app.stillwater.testing.TestLibrary
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class LocalVersionsTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var lib: TestLibrary
    private var now = 1_000L
    private var hashCalls = 0

    /** Layers in memory by file; strings stand in for strokes (Ink's native code can't load on the JVM). */
    private class FakeInk : InkStore<String> {
        val layers = HashMap<File, InkLayer<String>>()
        override fun save(path: File, layer: InkLayer<String>) { path.writeText("ink $layer"); layers[path] = layer }
        override fun load(path: File) = layers[path] ?: InkLayer()
        override fun read(bytes: ByteArray) = InkLayer(mapOf(0 to listOf(bytes.decodeToString())))
    }
    private val ink = FakeInk()
    private lateinit var versions: LocalVersions<String>

    @Before fun setUp() = runBlocking {
        lib = TestLibrary(tmp.newFolder("root"))
        lib.db.localFiles().insert(
            LocalFileEntity(
                id = "score", title = "Score", titleIsExplicit = true, origin = Origin.LOCAL_FILE, storageMode = StorageMode.MANAGED,
                input = "", sourceUrl = null, location = "library/unsorted/score.pdf", folderId = null, sizeBytes = 10,
                mimeType = "application/pdf", thumbnailPath = null, addedAt = 0, status = IngestStatus.READY, progress = null,
                error = null, kind = FileKind.PDF,
            ),
        )
        versions = LocalVersions(
            lib.db.versions(), lib.storage, ink,
            hashes = { hashCalls++; "hash-of-$it" }, deviceName = { "Pixel Fold" }, clock = { now++ },
        )
    }

    @After fun tearDown() = lib.close()

    @Test fun `saving stores the ink layer and a row on top of the parent`() = runBlocking {
        val first = versions.save("score", null, InkLayer(mapOf(0 to listOf("a"))), "Rehearsal")
        val second = versions.save("score", VersionRef.Local(first), InkLayer(mapOf(1 to listOf("b"))), null)

        val rows = lib.db.versions().versionsOf("score")
        assertEquals(listOf(first, second), rows.map { it.id })
        assertEquals(listOf(null, first), rows.map { it.parentId })
        assertEquals(listOf("Rehearsal", null), rows.map { it.name })
        assertEquals("Pixel Fold", rows[0].deviceName)
        assertEquals("PDF_INK", rows[0].kind)
        assertEquals("versions/$second.ink", rows[1].payloadPath)
        assertEquals(InkLayer(mapOf(1 to listOf("b"))), ink.load(lib.storage.resolve(rows[1].payloadPath)))
    }

    @Test fun `every version gets its own random id`() = runBlocking {
        val a = versions.save("score", null, InkLayer(mapOf(0 to listOf("a"))), null)
        val b = versions.save("score", null, InkLayer(mapOf(0 to listOf("a"))), null)
        assertNotEquals(a, b)
        UUID.fromString(a); UUID.fromString(b) // both parse as UUIDs
        Unit
    }

    @Test fun `a version on top of another device's version records the remote parent only`() = runBlocking {
        val id = versions.save("score", VersionRef.Remote("peer-1", "v-remote"), InkLayer(mapOf(0 to listOf("a"))), null)
        val row = lib.db.versions().version(id)!!
        assertNull(row.parentId)
        assertEquals("peer-1", row.parentPeerId)
        assertEquals("v-remote", row.parentVersionId)
        val node = versions.observe("score").first().single()
        assertEquals(VersionRef.Remote("peer-1", "v-remote"), node.parent)
    }

    @Test fun `a version can't have both a local and a remote parent`() {
        val e = runCatching {
            FileVersionEntity("v", "score", "p", "peer", "pv", "PDF_INK", null, "d", 0, "versions/v.ink")
        }.exceptionOrNull()
        assertTrue(e is IllegalArgumentException)
        val half = runCatching {
            FileVersionEntity("v", "score", null, "peer", null, "PDF_INK", null, "d", 0, "versions/v.ink")
        }.exceptionOrNull()
        assertTrue(half is IllegalArgumentException)
    }

    @Test fun `observe lists this device's versions as available local nodes`() = runBlocking {
        val id = versions.save("score", null, InkLayer(mapOf(0 to listOf("a"))), "Gig")
        val node = versions.observe("score").first().single()
        assertEquals(VersionNode(id, null, "Gig", "Pixel Fold", node.createdAt, available = true, local = true), node)
        assertEquals(lib.storage.resolve("versions/$id.ink"), versions.layerFile(node))
    }

    @Test fun `the original's content hash is recorded once, on the first save`() = runBlocking {
        versions.save("score", null, InkLayer(mapOf(0 to listOf("a"))), null)
        versions.save("score", null, InkLayer(mapOf(0 to listOf("b"))), null)
        assertEquals("hash-of-score", lib.db.versions().hashOf("score"))
        assertEquals(1, hashCalls)
    }

    @Test fun `a failed hash doesn't stop the save`() = runBlocking {
        val failing = LocalVersions(
            lib.db.versions(), lib.storage, ink, hashes = { throw java.io.IOException("gone") }, deviceName = { "d" }, clock = { 5 },
        )
        failing.save("score", null, InkLayer(mapOf(0 to listOf("a"))), null)
        assertEquals(1, lib.db.versions().versionsOf("score").size)
        assertNull(lib.db.versions().hashOf("score"))
    }

    @Test fun `version counts per file`() = runBlocking {
        versions.save("score", null, InkLayer(mapOf(0 to listOf("a"))), null)
        versions.save("score", null, InkLayer(mapOf(0 to listOf("b"))), null)
        assertEquals(mapOf("score" to 2), versions.counts().first())
    }

    @Test fun `erasing a saved stroke writes only the new layer, the ancestor's file is untouched`() = runBlocking {
        val first = versions.save("score", null, InkLayer(mapOf(0 to listOf("a", "b"))), null)
        val firstFile = lib.storage.resolve("versions/$first.ink")
        val before = firstFile.readText()
        val stamp = firstFile.lastModified()
        val second = versions.save("score", VersionRef.Local(first), InkLayer(erased = mapOf(0 to listOf(StrokeRef(first, 1)))), null)
        assertEquals(before, firstFile.readText())
        assertEquals(stamp, firstFile.lastModified())
        assertEquals(mapOf(0 to listOf(StrokeRef(first, 1))), ink.load(lib.storage.resolve("versions/$second.ink")).erased)
    }

    @Test fun `a layer whose row can't be written is removed again`() = runBlocking {
        val e = runCatching { versions.save("no-such-file", null, InkLayer(mapOf(0 to listOf("a"))), null) }.exceptionOrNull()
        assertTrue(e != null)
        assertTrue(File(lib.storage.root, "versions").listFiles().orEmpty().isEmpty())
    }

    /** Another device's versions by content hash; ink "streams" from [payloads]. */
    private class FakePeers(val nodes: Map<String, List<VersionNode>>) : PeerVersions {
        val asked = mutableListOf<String>()
        val fetched = mutableListOf<String>()
        override fun observe(sha256: String) = kotlinx.coroutines.flow.flowOf(nodes[sha256].orEmpty().also { asked += sha256 })
        override fun ink(node: VersionNode): ByteArray { fetched += node.id; return "ink of ${node.id}".toByteArray() }
    }

    private fun remote(id: String, at: Long, parent: VersionRef? = null) = VersionNode(
        id, parent, null, "Tablet", at, available = true, local = false, peerId = "tab", remoteFileId = "p9",
    )

    private fun withPeers(peers: PeerVersions) = LocalVersions(
        lib.db.versions(), lib.storage, ink, hashes = { hashCalls++; "hash-of-$it" }, deviceName = { "Pixel Fold" }, clock = { now++ },
        peers = peers,
    )

    @Test fun `observe merges other devices' versions of the same content`() = runBlocking {
        val peers = FakePeers(mapOf("hash-of-score" to listOf(remote("t1", 5)), "elsewhere" to listOf(remote("zz", 1))))
        val v = withPeers(peers)
        val mine = v.save("score", null, InkLayer(mapOf(0 to listOf("a"))), null)
        val nodes = v.observe("score").first()
        assertEquals(listOf(mine, "t1"), nodes.map { it.id })
        assertEquals(listOf("hash-of-score"), peers.asked)
        // A local copy of the same version (restored from a backup) wins over the peer's.
        val dup = FakePeers(mapOf("hash-of-score" to listOf(remote(mine, 5))))
        assertEquals(listOf(true), withPeers(dup).observe("score").first().map { it.local })
    }

    @Test fun `a file with no versions yet gets its hash on first observe, so peers' versions show`() = runBlocking {
        val v = withPeers(FakePeers(mapOf("hash-of-score" to listOf(remote("t1", 5)))))
        assertEquals(listOf("t1"), v.observe("score").first().map { it.id })
        assertEquals("hash-of-score", lib.db.versions().hashOf("score"))
        v.observe("score").first()
        assertEquals(1, hashCalls) // stored, not computed again
    }

    @Test fun `a peer's version streams its ink into memory, never to a file`() = runBlocking {
        val peers = FakePeers(emptyMap())
        val v = withPeers(peers)
        val node = remote("t1", 5)
        assertNull(v.layerFile(node))
        val layer = v.layer(node) as LayerStream
        assertEquals("t1", layer.versionId)
        assertEquals("ink of t1", layer.read().decodeToString())
        assertEquals(listOf("t1"), peers.fetched)
        assertTrue(File(lib.storage.root, "versions").listFiles().orEmpty().isEmpty())
    }

    @Test fun `branching from another device's version records it as the remote parent`() = runBlocking {
        val v = withPeers(FakePeers(mapOf("hash-of-score" to listOf(remote("t1", 5)))))
        val parent = v.observe("score").first().single()
        val id = v.save("score", parent.ref, InkLayer(mapOf(0 to listOf("mine"))), null)
        val row = lib.db.versions().version(id)!!
        assertEquals(Triple(null, "tab", "t1"), Triple(row.parentId, row.parentPeerId, row.parentVersionId))
        val nodes = v.observe("score").first()
        val child = nodes.single { it.id == id }
        assertEquals(listOf("t1", id), VersionTree.chain(child, nodes)!!.map { it.id })
    }
}

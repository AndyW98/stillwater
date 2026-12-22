package app.stillwater.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupPlanningTest {
    @Test fun `backup summary counts kinds, then files copied`() {
        assertEquals("Backed up 3 videos", BackupWorker.exportSummary(videos = 3, otherFiles = 0, filesCopied = 0))
        assertEquals("Backed up 3 videos and 2 other files (4 copied)", BackupWorker.exportSummary(3, 2, 4))
    }

    @Test fun `names are sanitized and unique ignoring case`() {
        assertEquals("a_b_c", BackupNames.sanitize("a/b:c"))
        assertEquals("Untitled", BackupNames.sanitize("  ... "))
        val taken = mutableSetOf<String>()
        assertEquals("videos/Trips/Beach.mp4", BackupNames.videoPath("Trips", "Beach", "MP4", taken))
        assertEquals("videos/Trips/Beach (2).mp4", BackupNames.videoPath("trips", "beach", "mp4", taken).replace("trips", "Trips").replace("beach", "Beach"))
        assertEquals("videos/Unsorted/x.webm", BackupNames.videoPath(null, "x", "webm", taken))
    }

    private fun v(id: String, mode: String = "MANAGED", url: String? = null, file: String? = null, ref: String? = null) =
        BackupVideo(id, "T$id", null, "REMOTE_LINK", mode, url, ref, addedAt = 1, file = file)

    @Test fun `planner covers every case`() {
        val m = BackupManifest(
            exportedAt = 0, appVersion = "1", device = "d",
            videos = listOf(
                v("have", file = "videos/a.mp4"),
                v("file", file = "videos/f.mp4"),
                v("lostfile", url = "https://h/x", file = "videos/missing.mp4"),
                v("link", url = "https://h/y"),
                v("peer", url = "stillwater-peer://p/1"),
                v("nofile"),
                v("ref", mode = "REFERENCE", ref = "content://ok"),
                v("deadref", mode = "REFERENCE", ref = "content://gone"),
            ),
        )
        val plan = RestorePlanner.plan(
            m, existingIds = setOf("have"), fileExists = { it == "videos/f.mp4" || it == "videos/a.mp4" },
            canRead = { it == "content://ok" }, redownload = true,
        )
        val byId = plan.items.associate { it.video.id to it.action }
        assertTrue((byId["have"] as RestoreAction.Skip).reason.contains("Already"))
        assertEquals(RestoreAction.CopyFile("videos/f.mp4"), byId["file"])
        assertEquals(RestoreAction.Redownload("https://h/x"), byId["lostfile"])
        assertEquals(RestoreAction.Redownload("https://h/y"), byId["link"])
        assertTrue((byId["peer"] as RestoreAction.Skip).reason.contains("another device"))
        assertTrue(byId["nofile"] is RestoreAction.Skip)
        assertEquals(RestoreAction.Relink("content://ok"), byId["ref"])
        assertTrue(byId["deadref"] is RestoreAction.Skip)
        assertEquals(1, plan.copies); assertEquals(2, plan.redownloads); assertEquals(1, plan.relinks)

        val noRedownload = RestorePlanner.plan(m, emptySet(), { false }, { false }, redownload = false)
        assertEquals(0, noRedownload.redownloads)
    }

    @Test fun `manifest is forward compatible but rejects newer formats`() {
        val json = """{"format":1,"exportedAt":5,"appVersion":"1","device":"d","futureField":true,"videos":[{"id":"a","title":"A","origin":"LOCAL_FILE","storageMode":"MANAGED","addedAt":1,"newThing":3}]}"""
        val target = object : BackupTarget {
            var text = json
            override val displayName = "t"
            override fun exists(path: String) = true
            override fun openOutput(path: String, mimeType: String) = throw UnsupportedOperationException()
            override fun openInput(path: String) = text.byteInputStream()
            override fun uriFor(path: String) = path
        }
        assertEquals("A", BackupRestorer.readManifest(target).videos.single().title)
        target.text = json.replace("\"format\":1", "\"format\":99")
        assertTrue(runCatching { BackupRestorer.readManifest(target) }.isFailure)
    }

    @Test fun `manifest without a files key still loads and files plan like videos`() {
        val old = """{"format":1,"exportedAt":5,"appVersion":"1","device":"d","videos":[]}"""
        assertTrue(BackupManifest.json.decodeFromString(BackupManifest.serializer(), old).files.isEmpty())
        val f = BackupFile("p", "Doc", null, "REMOTE_LINK", "MANAGED", "https://h/d.pdf", addedAt = 1, kind = "PDF", lastPage = 3)
        val m = BackupManifest(exportedAt = 0, appVersion = "1", device = "d", files = listOf(f))
        val plan = RestorePlanner.plan(m, emptySet(), { false }, { false }, redownload = true)
        assertEquals(RestoreAction.Redownload("https://h/d.pdf"), plan.items.single().action)
        assertEquals("files/Unsorted/Doc.pdf", BackupNames.filePath(null, "Doc", "pdf", mutableSetOf()))
    }

    @Test fun `a backup with a legacy videos list still plans its videos`() {
        val old = """{"format":1,"exportedAt":5,"appVersion":"1","device":"d","videos":[{"id":"a","title":"A","origin":"REMOTE_LINK","storageMode":"MANAGED","sourceUrl":"https://h/a.mp4","addedAt":1}],"files":[{"id":"p","title":"P","origin":"LOCAL_FILE","storageMode":"MANAGED","addedAt":1,"kind":"PDF","file":"files/P.pdf"}]}"""
        val m = BackupManifest.json.decodeFromString(BackupManifest.serializer(), old)
        val plan = RestorePlanner.plan(m, emptySet(), { it == "files/P.pdf" }, { false }, redownload = true)
        assertEquals(listOf("a", "p"), plan.items.map { it.video.id })
        assertEquals(RestoreAction.Redownload("https://h/a.mp4"), plan.items[0].action)
        assertEquals(RestoreAction.CopyFile("files/P.pdf"), plan.items[1].action)
    }

    @Test fun `only content references are relinked, even when a file reference is readable`() {
        val refs = listOf(
            "file:///data/user/0/app.stillwater/databases/stillwater.db",
            "FILE:///sdcard/Movies/a.mp4",
            "/data/user/0/app.stillwater/files/x",
            "android.resource://app.stillwater/raw/x",
            "https://h/x.mp4",
            "content://ok",
            "CONTENT://ok",
        )
        val m = BackupManifest(
            exportedAt = 0, appVersion = "1", device = "d",
            videos = refs.mapIndexed { i, r -> v("r$i", mode = "REFERENCE", ref = r) },
        )
        val asked = mutableListOf<String>()
        val plan = RestorePlanner.plan(m, emptySet(), { false }, canRead = { asked += it; true }, redownload = true)
        val actions = plan.items.map { it.action }
        for (a in actions.take(5)) {
            assertEquals(RestoreAction.Skip("Linked file is no longer accessible. Add it again."), a)
        }
        assertEquals(RestoreAction.Relink("content://ok"), actions[5])
        assertEquals(RestoreAction.Relink("CONTENT://ok"), actions[6])
        assertEquals(listOf("content://ok", "CONTENT://ok"), asked) // other schemes are never opened
    }

    @Test fun `entries with unsafe ids are skipped, even when their file is in the backup`() {
        val bad = listOf("../x", "../../escaped", "a/b", "a\\b", "", "x.y", "a".repeat(129))
        val good = "3f2b8c1e-9d4a-4c55-8a37-0e6b7d1f2a90"
        val m = BackupManifest(
            exportedAt = 0, appVersion = "1", device = "d",
            videos = (bad + good).map { v(it, file = "videos/f.mp4") },
        )
        val plan = RestorePlanner.plan(m, existingIds = emptySet(), fileExists = { true }, canRead = { true }, redownload = true)
        for (item in plan.items) {
            if (item.video.id == good) assertEquals(RestoreAction.CopyFile("videos/f.mp4"), item.action)
            else assertEquals("Skipped: this backup entry has an invalid id", (item.action as RestoreAction.Skip).reason)
        }
    }
}

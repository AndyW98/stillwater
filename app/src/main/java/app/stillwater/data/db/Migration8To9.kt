package app.stillwater.data.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Schema 8 → 9: the library becomes a library of typed files. `local_videos` / `remote_videos`
 * become `local_files` / `remote_files` (common columns + `kind`), their video-only columns move to
 * `video_details` / `remote_video_details`, and `video_tags` becomes `file_tags`. Every existing row
 * is a video and gets a details row, so nothing (positions, tags, favourites) is lost.
 *
 * Hand-written because Room can't auto-migrate columns into another table. The DDL is copied
 * verbatim from `schemas/.../9.json`: Room validates the result against it.
 */
val MIGRATION_8_9 = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // ---- local library: files first, then the tables that reference them ----
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `local_files` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `titleIsExplicit` INTEGER NOT NULL, " +
                "`origin` TEXT NOT NULL, `storageMode` TEXT NOT NULL, `input` TEXT NOT NULL, `sourceUrl` TEXT, `location` TEXT, " +
                "`folderId` INTEGER, `sizeBytes` INTEGER, `mimeType` TEXT, `thumbnailPath` TEXT, `addedAt` INTEGER NOT NULL, " +
                "`status` TEXT NOT NULL, `progress` REAL, `error` TEXT, `provenance` TEXT NOT NULL DEFAULT 'LOCAL', " +
                "`downloadQuality` TEXT, `favorite` INTEGER NOT NULL DEFAULT 0, `pageUrl` TEXT, `kind` TEXT NOT NULL DEFAULT 'VIDEO', " +
                "PRIMARY KEY(`id`), FOREIGN KEY(`folderId`) REFERENCES `folders`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )",
        )
        db.execSQL(
            "INSERT INTO `local_files` (id, title, titleIsExplicit, origin, storageMode, input, sourceUrl, location, folderId, " +
                "sizeBytes, mimeType, thumbnailPath, addedAt, status, progress, error, provenance, downloadQuality, favorite, pageUrl, kind) " +
                "SELECT id, title, titleIsExplicit, origin, storageMode, input, sourceUrl, location, " +
                // A dangling folder id would fail Room's foreign-key check; such a video belongs in Unsorted.
                "CASE WHEN folderId IN (SELECT id FROM folders) THEN folderId END, " +
                "sizeBytes, mimeType, thumbnailPath, addedAt, status, progress, error, provenance, downloadQuality, favorite, pageUrl, 'VIDEO' " +
                "FROM `local_videos`",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `video_details` (`fileId` TEXT NOT NULL, `durationMs` INTEGER, `width` INTEGER, `height` INTEGER, " +
                "PRIMARY KEY(`fileId`), FOREIGN KEY(`fileId`) REFERENCES `local_files`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
        db.execSQL("INSERT INTO `video_details` (fileId, durationMs, width, height) SELECT id, durationMs, width, height FROM `local_videos`")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `pdf_details` (`fileId` TEXT NOT NULL, `pageCount` INTEGER, `lastPage` INTEGER NOT NULL DEFAULT 0, " +
                "PRIMARY KEY(`fileId`), FOREIGN KEY(`fileId`) REFERENCES `local_files`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `file_tags` (`fileId` TEXT NOT NULL, `tagId` INTEGER NOT NULL, PRIMARY KEY(`fileId`, `tagId`), " +
                "FOREIGN KEY(`fileId`) REFERENCES `local_files`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
                "FOREIGN KEY(`tagId`) REFERENCES `tags`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
        db.execSQL(
            "INSERT INTO `file_tags` (fileId, tagId) SELECT videoId, tagId FROM `video_tags` " +
                "WHERE videoId IN (SELECT id FROM local_files) AND tagId IN (SELECT id FROM tags)",
        )

        // ---- peer catalogs ----
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `remote_files` (`peerId` TEXT NOT NULL, `remoteId` TEXT NOT NULL, `title` TEXT NOT NULL, " +
                "`folderId` INTEGER, `sizeBytes` INTEGER, `mimeType` TEXT, `addedAt` INTEGER NOT NULL, `hasThumbnail` INTEGER NOT NULL, " +
                "`syncedAt` INTEGER NOT NULL, `provenance` TEXT NOT NULL DEFAULT 'PEER', `kind` TEXT NOT NULL DEFAULT 'VIDEO', " +
                "PRIMARY KEY(`peerId`, `remoteId`))",
        )
        db.execSQL(
            "INSERT INTO `remote_files` (peerId, remoteId, title, folderId, sizeBytes, mimeType, addedAt, hasThumbnail, syncedAt, provenance, kind) " +
                "SELECT peerId, remoteId, title, folderId, sizeBytes, mimeType, addedAt, hasThumbnail, syncedAt, provenance, 'VIDEO' " +
                "FROM `remote_videos`",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `remote_video_details` (`peerId` TEXT NOT NULL, `remoteId` TEXT NOT NULL, `durationMs` INTEGER, " +
                "`width` INTEGER, `height` INTEGER, `subtitleLangs` TEXT NOT NULL DEFAULT '', PRIMARY KEY(`peerId`, `remoteId`), " +
                "FOREIGN KEY(`peerId`, `remoteId`) REFERENCES `remote_files`(`peerId`, `remoteId`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
        db.execSQL(
            "INSERT INTO `remote_video_details` (peerId, remoteId, durationMs, width, height, subtitleLangs) " +
                "SELECT peerId, remoteId, durationMs, width, height, subtitleLangs FROM `remote_videos`",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `remote_pdf_details` (`peerId` TEXT NOT NULL, `remoteId` TEXT NOT NULL, `pageCount` INTEGER, " +
                "PRIMARY KEY(`peerId`, `remoteId`), " +
                "FOREIGN KEY(`peerId`, `remoteId`) REFERENCES `remote_files`(`peerId`, `remoteId`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        )

        // ---- old tables (children before parents), then the new tables' indices ----
        db.execSQL("DROP TABLE `video_tags`")
        db.execSQL("DROP TABLE `local_videos`")
        db.execSQL("DROP TABLE `remote_videos`")

        db.execSQL("CREATE INDEX IF NOT EXISTS `index_local_files_folderId` ON `local_files` (`folderId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_local_files_addedAt` ON `local_files` (`addedAt`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_local_files_title` ON `local_files` (`title`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_file_tags_tagId` ON `file_tags` (`tagId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_remote_files_peerId` ON `remote_files` (`peerId`)")
    }
}

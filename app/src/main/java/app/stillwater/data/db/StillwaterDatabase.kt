package app.stillwater.data.db

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        FolderEntity::class, LocalVideoEntity::class, PeerEntity::class,
        RemoteVideoEntity::class, RemoteFolderEntity::class,
        app.stillwater.playback.PlaybackStateEntity::class,
        app.stillwater.subscriptions.SubscriptionEntity::class, app.stillwater.subscriptions.SubscriptionSeenEntity::class,
        TagEntity::class, VideoTagEntity::class, WatchedFolderEntity::class, WatchedSeenEntity::class,
    ],
    version = 8,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3), AutoMigration(from = 3, to = 4), AutoMigration(from = 4, to = 5), AutoMigration(from = 5, to = 6), AutoMigration(from = 6, to = 7), AutoMigration(from = 7, to = 8)],
)
abstract class StillwaterDatabase : RoomDatabase() {
    abstract fun localVideos(): LocalVideoDao
    abstract fun folders(): FolderDao
    abstract fun peers(): PeerDao
    abstract fun remote(): RemoteDao
    abstract fun playback(): app.stillwater.playback.PlaybackDao
    abstract fun subscriptions(): app.stillwater.subscriptions.SubscriptionDao
    abstract fun tags(): TagDao
    abstract fun watchedFolders(): WatchedFolderDao

    companion object {
        fun create(context: Context): StillwaterDatabase =
            Room.databaseBuilder(context, StillwaterDatabase::class.java, "stillwater.db").build()
    }
}

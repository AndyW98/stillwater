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
    ],
    version = 4,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3), AutoMigration(from = 3, to = 4)],
)
abstract class StillwaterDatabase : RoomDatabase() {
    abstract fun localVideos(): LocalVideoDao
    abstract fun folders(): FolderDao
    abstract fun peers(): PeerDao
    abstract fun remote(): RemoteDao

    companion object {
        fun create(context: Context): StillwaterDatabase =
            Room.databaseBuilder(context, StillwaterDatabase::class.java, "stillwater.db").build()
    }
}

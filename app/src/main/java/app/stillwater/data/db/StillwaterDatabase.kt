package app.stillwater.data.db

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [FolderEntity::class, LocalVideoEntity::class, PeerEntity::class],
    version = 2,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2)],
)
abstract class StillwaterDatabase : RoomDatabase() {
    abstract fun localVideos(): LocalVideoDao
    abstract fun folders(): FolderDao
    abstract fun peers(): PeerDao

    companion object {
        fun create(context: Context): StillwaterDatabase =
            Room.databaseBuilder(context, StillwaterDatabase::class.java, "stillwater.db").build()
    }
}

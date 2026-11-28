package app.stillwater.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [FolderEntity::class, LocalVideoEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class StillwaterDatabase : RoomDatabase() {
    abstract fun localVideos(): LocalVideoDao
    abstract fun folders(): FolderDao

    companion object {
        fun create(context: Context): StillwaterDatabase =
            Room.databaseBuilder(context, StillwaterDatabase::class.java, "stillwater.db").build()
    }
}

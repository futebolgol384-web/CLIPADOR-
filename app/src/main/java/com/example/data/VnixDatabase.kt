package com.example.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Dao
interface VideoDao {
    @Query("SELECT * FROM videos ORDER BY createdAt DESC")
    fun observeAllVideos(): Flow<List<VideoEntity>>

    @Query("SELECT * FROM videos WHERE id = :id")
    suspend fun getById(id: String): VideoEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(video: VideoEntity)

    @Query("DELETE FROM videos WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface ClipDao {
    @Query("SELECT * FROM clips ORDER BY videoId ASC, startSec ASC")
    fun observeAllClips(): Flow<List<ClipEntity>>

    @Query("SELECT * FROM clips WHERE id = :id")
    suspend fun getById(id: String): ClipEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(clip: ClipEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(clips: List<ClipEntity>)

    @Query("DELETE FROM clips WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM clips WHERE videoId = :videoId AND origin = 'auto'")
    suspend fun deleteAutoClipsForVideo(videoId: String)

    @Transaction
    suspend fun replaceAutoClips(videoId: String, clips: List<ClipEntity>) {
        deleteAutoClipsForVideo(videoId)
        upsertAll(clips)
    }

    @Query("UPDATE clips SET selected = :selected WHERE videoId = :videoId")
    suspend fun setSelectedForVideo(videoId: String, selected: Boolean)

    @Query("UPDATE clips SET selected = :selected")
    suspend fun setSelectedForAll(selected: Boolean)
}

@Dao
interface ExportDao {
    @Query("SELECT * FROM exports ORDER BY createdAt DESC")
    fun observeAllExports(): Flow<List<ExportEntity>>

    @Query("SELECT * FROM exports WHERE id = :id")
    suspend fun getById(id: String): ExportEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(export: ExportEntity)

    @Query("DELETE FROM exports WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Database(
    entities = [VideoEntity::class, ClipEntity::class, ExportEntity::class],
    version = 3,
    exportSchema = false
)
abstract class VnixDatabase : RoomDatabase() {
    abstract fun videoDao(): VideoDao
    abstract fun clipDao(): ClipDao
    abstract fun exportDao(): ExportDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE clips ADD COLUMN layoutMode TEXT NOT NULL DEFAULT 'normal'")
                db.execSQL("ALTER TABLE clips ADD COLUMN splitJson TEXT")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE clips ADD COLUMN captionsJson TEXT")
                db.execSQL("ALTER TABLE clips ADD COLUMN captionStyleJson TEXT")
            }
        }
    }
}

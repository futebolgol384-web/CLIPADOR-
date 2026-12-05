package com.example.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "videos")
data class VideoEntity(
    @PrimaryKey val id: String,
    val name: String,
    val uriString: String,
    val source: String,
    val width: Int,
    val height: Int,
    val rotation: Int,
    val fps: Float,
    val durationSec: Float,
    val sizeBytes: Long,
    val hasAudio: Boolean,
    val thumbPath: String?,
    val analyzed: Boolean = false,
    val analyzedAt: Long? = null,
    val totalSilenceSec: Float = 0f,
    val sceneChanges: Int = 0,
    val avgRmsDb: Float = -60f,
    val peakMaxDb: Float = -60f,
    val analysisJson: String? = null,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "clips",
    foreignKeys = [
        ForeignKey(
            entity = VideoEntity::class,
            parentColumns = ["id"],
            childColumns = ["videoId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("videoId")]
)
data class ClipEntity(
    @PrimaryKey val id: String,
    val videoId: String,
    val title: String,
    val origin: String, // "auto" or "manual"
    val startSec: Float,
    val endSec: Float,
    val score: Int? = null,
    val audioEnergy: Int = 0,
    val audioPeaks: Int = 0,
    val activeAudioPct: Int = 0,
    val visualMotion: Int = 0,
    val sceneActivity: Int = 0,
    val maxPeakDb: Float? = null,
    val reason: String = "",
    val selected: Boolean = true,
    val resolution: String = "720x1280",
    val autoFollow: Boolean = true,
    val zoom: Float = 1.0f,
    val offsetX: Float = 0.0f,
    val offsetY: Float = 0.0f,
    val keyframesJson: String? = null,
    val layoutMode: String = "normal",
    val splitJson: String? = null,
    val captionsJson: String? = null,
    val captionStyleJson: String? = null,
    val createdAt: Long = System.currentTimeMillis()
) {
    val durationSec: Float get() = (endSec - startSec).coerceAtLeast(0.5f)
}

@Entity(tableName = "exports")
data class ExportEntity(
    @PrimaryKey val id: String,
    val clipId: String,
    val videoId: String,
    val title: String,
    val preset: String,
    val resolution: String,
    val durationSec: Float,
    val autoFollow: Boolean,
    val fileName: String,
    val filePath: String,
    val galleryUri: String?,
    val sizeBytes: Long,
    val createdAt: Long = System.currentTimeMillis()
)

package com.example.data

import com.example.model.AnalysisResultData
import com.example.model.CaptionSegment
import com.example.model.CaptionStyle
import com.example.model.SplitLayout
import com.example.model.TrackKeyframe
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.Json

class VnixRepository(
    private val db: VnixDatabase
) {
    private val json = Json { ignoreUnknownKeys = true }

    val videosFlow: Flow<List<VideoEntity>> = db.videoDao().observeAllVideos()
    val clipsFlow: Flow<List<ClipEntity>> = db.clipDao().observeAllClips()
    val exportsFlow: Flow<List<ExportEntity>> = db.exportDao().observeAllExports()

    suspend fun getVideo(id: String): VideoEntity? = db.videoDao().getById(id)
    suspend fun saveVideo(video: VideoEntity) = db.videoDao().upsert(video)
    suspend fun deleteVideo(id: String) = db.videoDao().deleteById(id)

    suspend fun getClip(id: String): ClipEntity? = db.clipDao().getById(id)
    suspend fun saveClip(clip: ClipEntity) = db.clipDao().upsert(clip)
    suspend fun deleteClip(id: String) = db.clipDao().deleteById(id)
    suspend fun replaceAutoClips(videoId: String, clips: List<ClipEntity>) =
        db.clipDao().replaceAutoClips(videoId, clips)

    suspend fun setSelectedForVideo(videoId: String, selected: Boolean) =
        db.clipDao().setSelectedForVideo(videoId, selected)

    suspend fun setSelectedForAll(selected: Boolean) =
        db.clipDao().setSelectedForAll(selected)

    suspend fun getExport(id: String): ExportEntity? = db.exportDao().getById(id)
    suspend fun saveExport(export: ExportEntity) = db.exportDao().upsert(export)
    suspend fun deleteExport(id: String) = db.exportDao().deleteById(id)

    fun encodeAnalysis(data: AnalysisResultData): String = json.encodeToString(data)

    fun decodeAnalysis(raw: String?): AnalysisResultData? {
        if (raw.isNullOrBlank()) return null
        return runCatching { json.decodeFromString<AnalysisResultData>(raw) }.getOrNull()
    }

    fun encodeKeyframes(keyframes: List<TrackKeyframe>): String = json.encodeToString(keyframes)

    fun decodeKeyframes(raw: String?): List<TrackKeyframe> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<TrackKeyframe>>(raw) }.getOrDefault(emptyList())
    }

    fun encodeSplitLayout(layout: SplitLayout): String = json.encodeToString(layout)

    fun decodeSplitLayout(raw: String?): SplitLayout {
        if (raw.isNullOrBlank()) return SplitLayout()
        return runCatching { json.decodeFromString<SplitLayout>(raw) }.getOrDefault(SplitLayout())
    }

    fun encodeCaptions(captions: List<CaptionSegment>): String = json.encodeToString(captions)

    fun decodeCaptions(raw: String?): List<CaptionSegment> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<CaptionSegment>>(raw) }.getOrDefault(emptyList())
    }

    fun encodeCaptionStyle(style: CaptionStyle): String = json.encodeToString(style)

    fun decodeCaptionStyle(raw: String?): CaptionStyle {
        if (raw.isNullOrBlank()) return CaptionStyle()
        return runCatching { json.decodeFromString<CaptionStyle>(raw) }.getOrDefault(CaptionStyle())
    }
}

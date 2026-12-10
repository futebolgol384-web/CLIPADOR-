package com.example.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.annotation.OptIn
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.util.UnstableApi
import androidx.room.Room
import com.example.data.ClipEntity
import com.example.data.ExportEntity
import com.example.data.SettingsRepository
import com.example.data.VideoEntity
import com.example.data.VnixDatabase
import com.example.data.VnixRepository
import com.example.engine.AudioTranscriber
import com.example.engine.CaptionAiGenerator
import com.example.engine.CaptionAiResult
import com.example.engine.CaptionTools
import com.example.engine.ClipTranscriptionResult
import com.example.engine.CloudAiClipAdvisor
import com.example.engine.MotionTracker
import com.example.engine.PlaceholderCaptionAiGenerator
import com.example.engine.SignalAnalyzer
import com.example.media.MediaProbe
import com.example.media.VideoExporter
import com.example.model.AiConnectionStatus
import com.example.model.AiLabAnalysisResult
import com.example.model.AiProvider
import com.example.model.AnalysisFocusMode
import com.example.model.AnalysisResultData
import com.example.model.CaptionSegment
import com.example.model.CaptionStyle
import com.example.model.CaptionStyleHelper
import com.example.model.DailyAiUsage
import com.example.model.DeviceCapabilities
import com.example.model.ExportPreset
import com.example.model.JobKind
import com.example.model.JobStatus
import com.example.model.ProviderTelemetry
import com.example.model.SplitLayout
import com.example.model.SplitLayoutHelper
import com.example.model.StudioJob
import com.example.model.StudioSettings
import com.example.model.TrackKeyframe
import com.example.model.VideoResolution
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

data class AiLabUiState(
    val isLoading: Boolean = false,
    val statusMessage: String = "",
    val errorMessage: String? = null,
    val result: AiLabAnalysisResult? = null
)

data class VnixUiState(
    val videos: List<VideoEntity> = emptyList(),
    val clips: List<ClipEntity> = emptyList(),
    val exports: List<ExportEntity> = emptyList(),
    val settings: StudioSettings = StudioSettings(),
    val jobs: List<StudioJob> = emptyList(),
    val activeVideoId: String? = null,
    val activeClipId: String? = null,
    val activeAnalysis: AnalysisResultData? = null,
    val activeTrack: List<TrackKeyframe> = emptyList(),
    val isTrackingMotion: Boolean = false,
    val capabilities: DeviceCapabilities? = null,
    val aiLabState: AiLabUiState = AiLabUiState(),
    val telemetryMap: Map<AiProvider, ProviderTelemetry> = emptyMap(),
    val dailyUsage: List<DailyAiUsage> = emptyList(),
    val testingProviders: Set<AiProvider> = emptySet()
) {
    val activeVideo: VideoEntity?
        get() = videos.firstOrNull { it.id == activeVideoId } ?: videos.firstOrNull()

    val activeClip: ClipEntity?
        get() = clips.firstOrNull { it.id == activeClipId }

    val activeJob: StudioJob?
        get() = jobs.firstOrNull { it.status == JobStatus.RUNNING || it.status == JobStatus.QUEUED }

    val smartDecision: CloudAiClipAdvisor.SmartSelectionDecision
        get() = CloudAiClipAdvisor.chooseSmartProvider(settings, telemetryMap)
}

sealed interface StudioEvent {
    data class Toast(val message: String, val isError: Boolean = false) : StudioEvent
    data class NavigateToTab(val route: Any) : StudioEvent
}

private data class QueuedTask(
    val jobId: String,
    val block: suspend () -> Unit
)

class VnixViewModel(application: Application) : AndroidViewModel(application) {

    private val db = Room.databaseBuilder(
        application,
        VnixDatabase::class.java,
        "vnix_clipador.db"
    )
        .addMigrations(VnixDatabase.MIGRATION_1_2, VnixDatabase.MIGRATION_2_3)
        .build()

    private val repository = VnixRepository(db)
    private val settingsRepository = SettingsRepository(application)
    private val captionAiGenerator: CaptionAiGenerator = PlaceholderCaptionAiGenerator()

    private val activeVideoIdFlow = MutableStateFlow<String?>(null)
    private val activeClipIdFlow = MutableStateFlow<String?>(null)
    private val activeTrackFlow = MutableStateFlow<List<TrackKeyframe>>(emptyList())
    private val isTrackingFlow = MutableStateFlow(false)
    private val jobsFlow = MutableStateFlow<List<StudioJob>>(emptyList())
    private val capabilitiesFlow = MutableStateFlow<DeviceCapabilities?>(null)
    private val aiLabStateFlow = MutableStateFlow(AiLabUiState())
    private val testingProvidersFlow = MutableStateFlow<Set<AiProvider>>(emptySet())
    private var aiLabJob: Job? = null

    private val _events = MutableSharedFlow<StudioEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<StudioEvent> = _events.asSharedFlow()

    private val taskQueue = Channel<QueuedTask>(Channel.UNLIMITED)
    private var currentWorkerJob: Job? = null
    private val cancelledJobIds = mutableSetOf<String>()

    private val baseDataFlow = combine(
        repository.videosFlow,
        repository.clipsFlow,
        repository.exportsFlow,
        settingsRepository.settingsFlow
    ) { videos, clips, exports, settings ->
        QuadData(videos, clips, exports, settings)
    }

    private val selectionFlow = combine(
        activeVideoIdFlow,
        activeClipIdFlow,
        activeTrackFlow,
        isTrackingFlow,
        jobsFlow
    ) { vidId, clipId, track, tracking, jobs ->
        SelectionData(vidId, clipId, track, tracking, jobs)
    }

    private val aiMonitoringFlow = combine(
        settingsRepository.telemetryFlow,
        settingsRepository.dailyUsageFlow,
        testingProvidersFlow
    ) { telemetry, dailyUsage, testing ->
        AiMonitoringData(telemetry, dailyUsage, testing)
    }

    val uiState: StateFlow<VnixUiState> = combine(
        baseDataFlow,
        selectionFlow,
        capabilitiesFlow,
        aiLabStateFlow,
        aiMonitoringFlow
    ) { data, sel, caps, aiLab, aiMon ->
        val resolvedVideoId = sel.videoId?.takeIf { id -> data.videos.any { it.id == id } }
            ?: data.videos.firstOrNull()?.id
        val resolvedVideo = data.videos.firstOrNull { it.id == resolvedVideoId }
        val analysis = repository.decodeAnalysis(resolvedVideo?.analysisJson)
        val resolvedClipId = sel.clipId?.takeIf { id -> data.clips.any { it.id == id } }

        VnixUiState(
            videos = data.videos,
            clips = data.clips,
            exports = data.exports,
            settings = data.settings,
            jobs = sel.jobs,
            activeVideoId = resolvedVideoId,
            activeClipId = resolvedClipId,
            activeAnalysis = analysis,
            activeTrack = sel.track,
            isTrackingMotion = sel.tracking,
            capabilities = caps,
            aiLabState = aiLab,
            telemetryMap = aiMon.telemetryMap,
            dailyUsage = aiMon.dailyUsage,
            testingProviders = aiMon.testingProviders
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = VnixUiState()
    )

    init {
        refreshDiagnostics()
        viewModelScope.launch {
            for (task in taskQueue) {
                if (task.jobId in cancelledJobIds) {
                    updateJob(task.jobId, status = JobStatus.CANCELLED, message = "Cancelado pelo usuário.")
                    continue
                }
                updateJob(task.jobId, status = JobStatus.RUNNING, progress = 2, message = "Iniciando...")
                val job = viewModelScope.launch {
                    try {
                        task.block()
                        if (task.jobId in cancelledJobIds) {
                            updateJob(task.jobId, status = JobStatus.CANCELLED, message = "Cancelado pelo usuário.")
                        } else {
                            updateJob(task.jobId, status = JobStatus.DONE, progress = 100, message = "Concluído.")
                        }
                    } catch (_: CancellationException) {
                        updateJob(task.jobId, status = JobStatus.CANCELLED, message = "Tarefa cancelada.")
                    } catch (t: Throwable) {
                        val msg = t.message ?: "Erro inesperado"
                        updateJob(task.jobId, status = JobStatus.ERROR, message = msg)
                        emitToast(msg, isError = true)
                    }
                }
                currentWorkerJob = job
                job.join()
                currentWorkerJob = null
            }
        }
    }

    fun refreshDiagnostics() {
        viewModelScope.launch(Dispatchers.IO) {
            capabilitiesFlow.value = MediaProbe.detectCapabilities(getApplication())
        }
    }

    fun selectVideo(videoId: String) {
        activeVideoIdFlow.value = videoId
        val firstClip = uiState.value.clips.firstOrNull { it.videoId == videoId }
        activeClipIdFlow.value = firstClip?.id
        activeTrackFlow.value = repository.decodeKeyframes(firstClip?.keyframesJson)
    }

    fun selectClip(clipId: String?) {
        activeClipIdFlow.value = clipId
        val clip = uiState.value.clips.firstOrNull { it.id == clipId }
        if (clip != null) {
            activeVideoIdFlow.value = clip.videoId
            activeTrackFlow.value = repository.decodeKeyframes(clip.keyframesJson)
        } else {
            activeTrackFlow.value = emptyList()
        }
    }

    fun importVideoUri(uri: Uri, source: String, persistUriPermission: Boolean = false) {
        if (persistUriPermission) {
            runCatching {
                getApplication<Application>().contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
        }
        enqueueJob(JobKind.IMPORT, "Importar vídeo") { jobId ->
            updateJob(jobId, progress = 25, message = "Extraindo metadados e miniatura...")
            val video = MediaProbe.probeAndCreateVideo(getApplication(), uri, source)
            repository.saveVideo(video)
            activeVideoIdFlow.value = video.id
            activeClipIdFlow.value = null
            activeTrackFlow.value = emptyList()
            emitToast("Vídeo \"${video.name}\" importado!")
        }
    }

    fun deleteVideo(videoId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val v = repository.getVideo(videoId)
            repository.deleteVideo(videoId)
            v?.thumbPath?.let { path -> File(path).delete() }
            if (v?.uriString?.startsWith("file://") == true) {
                runCatching {
                    val file = File(Uri.parse(v.uriString).path ?: "")
                    val importedDir = File(getApplication<Application>().filesDir, "imported_videos")
                    if (file.exists() && file.parentFile?.absolutePath == importedDir.absolutePath) {
                        file.delete()
                    }
                }
            }
            if (activeVideoIdFlow.value == videoId) {
                activeVideoIdFlow.value = null
                activeClipIdFlow.value = null
                activeTrackFlow.value = emptyList()
            }
            emitToast("Vídeo removido.")
        }
    }

    fun runSignalAnalysis(
        videoId: String,
        silenceDb: Int,
        targetDurationSec: Int,
        maxClips: Int,
        exactDuration: Boolean = uiState.value.settings.exactClipDuration,
        focusMode: AnalysisFocusMode = uiState.value.settings.analysisFocus
    ) {
        val video = uiState.value.videos.firstOrNull { it.id == videoId } ?: run {
            emitToast("Selecione um vídeo válido primeiro.", isError = true)
            return
        }
        enqueueJob(JobKind.ANALYZE, "Análise: ${video.name}") { jobId ->
            val currentSettings = settingsRepository.getSettings()
            val clampedTarget = targetDurationSec.coerceIn(5, 180)
            val clampedSilence = silenceDb.coerceIn(-55, -12)
            val clampedMaxClips = maxClips.coerceIn(1, 20)
            val settings = currentSettings.copy(
                silenceDb = clampedSilence,
                targetClipDuration = clampedTarget,
                exactClipDuration = exactDuration,
                maxAutoClips = clampedMaxClips,
                analysisFocus = focusMode
            )
            settingsRepository.updateSettings(settings)
            val output = SignalAnalyzer.analyzeVideo(
                context = getApplication(),
                videoId = video.id,
                uri = Uri.parse(video.uriString),
                durationSec = video.durationSec,
                hasAudio = video.hasAudio,
                settings = settings,
                silenceDb = clampedSilence,
                targetDurationSec = clampedTarget,
                maxClips = clampedMaxClips,
                exactDuration = exactDuration,
                focusMode = focusMode,
                onProgress = { pct, msg -> updateJob(jobId, progress = pct, message = msg) }
            )
            val updatedVideo = video.copy(
                analyzed = true,
                analyzedAt = System.currentTimeMillis(),
                totalSilenceSec = output.analysisData.totalSilenceSec,
                sceneChanges = output.analysisData.sceneChangesCount,
                avgRmsDb = output.analysisData.avgRmsDb,
                peakMaxDb = output.analysisData.peakMaxDb,
                analysisJson = repository.encodeAnalysis(output.analysisData)
            )
            repository.saveVideo(updatedVideo)
            val defaultSplitJson = repository.encodeSplitLayout(
                SplitLayoutHelper.defaultLayout(video.width, video.height)
            )
            val splitReadyClips = output.autoClips.map { c ->
                c.copy(
                    layoutMode = SplitLayoutHelper.MODE_SPLIT,
                    splitJson = defaultSplitJson
                )
            }
            repository.replaceAutoClips(video.id, splitReadyClips)
            splitReadyClips.firstOrNull()?.let { first ->
                activeClipIdFlow.value = first.id
            }
            emitToast("Análise concluída: ${splitReadyClips.size} momentos sugeridos!")
        }
    }

    fun recalculateMotionTrack(videoId: String, startSec: Float, endSec: Float) {
        val video = uiState.value.videos.firstOrNull { it.id == videoId } ?: return
        if (MediaProbe.isAdaptiveStreamUrl(video.uriString)) {
            emitToast("Rastreamento automático funciona apenas em arquivos MP4; ajuste no Editor ou use Rosto + jogo.", isError = false)
            return
        }
        val liteMode = uiState.value.settings.liteMode
        val targetClipId = activeClipIdFlow.value
        viewModelScope.launch {
            isTrackingFlow.value = true
            try {
                val track = MotionTracker.computeMotionTrack(
                    context = getApplication(),
                    uri = Uri.parse(video.uriString),
                    startSec = startSec.coerceIn(0f, video.durationSec),
                    endSec = endSec.coerceIn(startSec + 0.5f, video.durationSec),
                    liteMode = liteMode
                )
                if (activeClipIdFlow.value == targetClipId) {
                    activeTrackFlow.value = track
                }
                val curClip = targetClipId?.let { repository.getClip(it) }
                if (curClip != null && curClip.videoId == videoId) {
                    repository.saveClip(curClip.copy(keyframesJson = repository.encodeKeyframes(track)))
                }
            } catch (t: Throwable) {
                emitToast("Erro ao rastrear movimento: ${t.message}", isError = true)
            } finally {
                isTrackingFlow.value = false
            }
        }
    }

    fun detectCaptionSpeechSlots(
        videoId: String,
        startSec: Float,
        endSec: Float,
        onResult: (List<CaptionSegment>) -> Unit
    ) {
        val video = uiState.value.videos.firstOrNull { it.id == videoId } ?: return
        viewModelScope.launch {
            isTrackingFlow.value = true
            try {
                val clipDur = (endSec - startSec).coerceAtLeast(0.5f)
                val windows = CaptionTools.detectSpeechWindowsLocal(
                    context = getApplication(),
                    uri = Uri.parse(video.uriString),
                    clipStartSec = startSec,
                    clipEndSec = endSec,
                    silenceDb = uiState.value.settings.silenceDb
                )
                val slots = CaptionTools.buildSpeechSlots(windows, clipDur)
                onResult(slots)
                emitToast(
                    if (windows.isNotEmpty()) "${slots.size} tempos de fala marcados (toque para editar ou ditar)."
                    else "Criados ${slots.size} tempos automáticos para você editar."
                )
            } catch (t: Throwable) {
                emitToast("Erro ao detectar falas: ${t.message}", isError = true)
            } finally {
                isTrackingFlow.value = false
            }
        }
    }

    fun transcribeClipCaptions(
        videoId: String,
        startSec: Float,
        endSec: Float,
        maxWordsPerChunk: Int,
        languageTag: String,
        onProgress: (String) -> Unit,
        onResult: (ClipTranscriptionResult) -> Unit
    ) {
        val video = uiState.value.videos.firstOrNull { it.id == videoId } ?: return
        viewModelScope.launch {
            isTrackingFlow.value = true
            try {
                val settings = settingsRepository.getSettings()
                val res = AudioTranscriber.transcribeClipAudio(
                    context = getApplication(),
                    uri = Uri.parse(video.uriString),
                    clipStartSec = startSec,
                    clipEndSec = endSec,
                    silenceDb = settings.silenceDb,
                    maxWordsPerChunk = maxWordsPerChunk,
                    languageTag = languageTag,
                    groqApiKey = settings.groqApiKey,
                    onProgress = onProgress
                )
                res.groqTelemetry?.let { tel ->
                    settingsRepository.saveProviderTelemetry(tel)
                    if (res.usedGroqWhisper) {
                        settingsRepository.recordAiUsage(
                            provider = AiProvider.GROQ,
                            tokensUsed = 0,
                            requestsCount = 1
                        )
                    }
                }
                onResult(res)
                emitToast(
                    message = res.statusMessage,
                    isError = false
                )
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                emitToast("Erro ao transcrever áudio: ${t.message}", isError = true)
            } finally {
                isTrackingFlow.value = false
            }
        }
    }

    fun autoSyncCaptionScript(
        videoId: String,
        startSec: Float,
        endSec: Float,
        rawText: String,
        maxWordsPerChunk: Int,
        onResult: (List<CaptionSegment>) -> Unit
    ) {
        val video = uiState.value.videos.firstOrNull { it.id == videoId } ?: return
        viewModelScope.launch {
            isTrackingFlow.value = true
            try {
                val clipDur = (endSec - startSec).coerceAtLeast(0.5f)
                val srtSegments = CaptionTools.parseSrtOrVtt(rawText, startSec, endSec)
                if (srtSegments.isNotEmpty()) {
                    onResult(srtSegments)
                    emitToast("${srtSegments.size} legendas .SRT importadas!")
                } else {
                    val extracted = CaptionTools.extractSpeechWindowsAndPcm(
                        context = getApplication(),
                        uri = Uri.parse(video.uriString),
                        clipStartSec = startSec,
                        clipEndSec = endSec,
                        silenceDb = uiState.value.settings.silenceDb,
                        capturePcm = false
                    )
                    val chunks = CaptionTools.autoChunkTextToSegments(
                        rawText = rawText,
                        clipDurationSec = clipDur,
                        speechWindows = extracted.fineSpeechWindows.ifEmpty { extracted.speechWindows },
                        maxWordsPerChunk = maxWordsPerChunk,
                        energyProfile = extracted.voiceEnergyBins,
                        energyBinSec = extracted.binDurationSec
                    )
                    onResult(chunks)
                    emitToast("Texto dividido e sincronizado em ${chunks.size} legendas!")
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                emitToast("Erro ao sincronizar texto: ${t.message}", isError = true)
            } finally {
                isTrackingFlow.value = false
            }
        }
    }

    fun realignCaptionsToAudio(
        videoId: String,
        startSec: Float,
        endSec: Float,
        currentCaptions: List<CaptionSegment>,
        onResult: (List<CaptionSegment>) -> Unit
    ) {
        val video = uiState.value.videos.firstOrNull { it.id == videoId } ?: return
        val nonBlank = currentCaptions.filter { it.text.isNotBlank() }
        if (nonBlank.isEmpty()) {
            emitToast("Adicione ou transcreva legendas antes de alinhar ao áudio.", isError = true)
            return
        }
        viewModelScope.launch {
            isTrackingFlow.value = true
            try {
                val clipDur = (endSec - startSec).coerceAtLeast(0.5f)
                val extracted = CaptionTools.extractSpeechWindowsAndPcm(
                    context = getApplication(),
                    uri = Uri.parse(video.uriString),
                    clipStartSec = startSec,
                    clipEndSec = endSec,
                    silenceDb = uiState.value.settings.silenceDb,
                    capturePcm = false
                )
                val synced = CaptionTools.realignSegmentsToSpeech(
                    segments = nonBlank,
                    clipDurationSec = clipDur,
                    speechWindows = extracted.fineSpeechWindows.ifEmpty { extracted.speechWindows },
                    energyProfile = extracted.voiceEnergyBins,
                    energyBinSec = extracted.binDurationSec
                )
                onResult(synced)
                emitToast("Legendas realinhadas com a energia vocal do clipe!")
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                emitToast("Erro ao alinhar legendas ao áudio: ${t.message}", isError = true)
            } finally {
                isTrackingFlow.value = false
            }
        }
    }

    fun generateAiOrSampleCaptions(
        clipDurationSec: Float,
        onResult: (CaptionAiResult) -> Unit
    ) {
        viewModelScope.launch {
            val result = captionAiGenerator.generateSampleOrAiCaptions(clipDurationSec)
            onResult(result)
        }
    }

    suspend fun saveClip(
        clipId: String?,
        videoId: String,
        title: String,
        startSec: Float,
        endSec: Float,
        selected: Boolean,
        resolution: String,
        autoFollow: Boolean,
        zoom: Float,
        offsetX: Float,
        offsetY: Float,
        layoutMode: String = SplitLayoutHelper.MODE_SPLIT,
        splitLayout: SplitLayout = SplitLayout(),
        captions: List<CaptionSegment> = emptyList(),
        captionStyle: CaptionStyle = CaptionStyle()
    ): ClipEntity {
        val video = repository.getVideo(videoId) ?: throw IllegalStateException("Vídeo não encontrado.")
        val clampedStart = startSec.coerceIn(0f, (video.durationSec - 0.5f).coerceAtLeast(0f))
        val clampedEnd = endSec.coerceIn(clampedStart + 0.5f, video.durationSec)
        val existing = clipId?.let { repository.getClip(it) }
        val normalizedMode = if (layoutMode == SplitLayoutHelper.MODE_NORMAL) {
            SplitLayoutHelper.MODE_NORMAL
        } else {
            SplitLayoutHelper.MODE_SPLIT
        }
        val track = activeTrackFlow.value
        val keyframesJson = if (track.isNotEmpty()) repository.encodeKeyframes(track) else existing?.keyframesJson
        val splitJson = if (normalizedMode == SplitLayoutHelper.MODE_SPLIT) {
            val clampedSplit = SplitLayoutHelper.clampLayout(splitLayout, video.width, video.height)
            repository.encodeSplitLayout(clampedSplit)
        } else {
            existing?.splitJson
        }
        val clampedCaptions = CaptionStyleHelper.clampSegments(captions, (clampedEnd - clampedStart))
        val captionsJson = if (clampedCaptions.isNotEmpty()) {
            repository.encodeCaptions(clampedCaptions)
        } else {
            null
        }
        val captionStyleJson = repository.encodeCaptionStyle(CaptionStyleHelper.clampStyle(captionStyle))

        val clip = ClipEntity(
            id = existing?.id ?: "man_${videoId}_${UUID.randomUUID().toString().take(6)}",
            videoId = videoId,
            title = title.trim().ifBlank { "Clipe Manual" }.take(80),
            origin = existing?.origin ?: "manual",
            startSec = clampedStart,
            endSec = clampedEnd,
            score = existing?.score,
            audioEnergy = existing?.audioEnergy ?: 0,
            audioPeaks = existing?.audioPeaks ?: 0,
            activeAudioPct = existing?.activeAudioPct ?: 0,
            visualMotion = existing?.visualMotion ?: 0,
            sceneActivity = existing?.sceneActivity ?: 0,
            maxPeakDb = existing?.maxPeakDb,
            reason = existing?.reason ?: "Corte ajustado manualmente pelo usuário",
            selected = selected,
            resolution = resolution,
            autoFollow = autoFollow,
            zoom = zoom.coerceIn(1.0f, 3.0f),
            offsetX = offsetX.coerceIn(-1f, 1f),
            offsetY = offsetY.coerceIn(-1f, 1f),
            keyframesJson = keyframesJson,
            layoutMode = normalizedMode,
            splitJson = splitJson,
            captionsJson = captionsJson,
            captionStyleJson = captionStyleJson,
            createdAt = existing?.createdAt ?: System.currentTimeMillis()
        )
        repository.saveClip(clip)
        activeClipIdFlow.value = clip.id
        return clip
    }

    fun saveClipAndNotify(
        clipId: String?,
        videoId: String,
        title: String,
        startSec: Float,
        endSec: Float,
        resolution: String,
        autoFollow: Boolean,
        zoom: Float,
        offsetX: Float,
        offsetY: Float,
        layoutMode: String = SplitLayoutHelper.MODE_SPLIT,
        splitLayout: SplitLayout = SplitLayout(),
        captions: List<CaptionSegment> = emptyList(),
        captionStyle: CaptionStyle = CaptionStyle()
    ) {
        viewModelScope.launch {
            runCatching {
                saveClip(
                    clipId = clipId,
                    videoId = videoId,
                    title = title,
                    startSec = startSec,
                    endSec = endSec,
                    selected = true,
                    resolution = resolution,
                    autoFollow = autoFollow,
                    zoom = zoom,
                    offsetX = offsetX,
                    offsetY = offsetY,
                    layoutMode = layoutMode,
                    splitLayout = splitLayout,
                    captions = captions,
                    captionStyle = captionStyle
                )
            }.onSuccess {
                emitToast("Clipe salvo!")
            }.onFailure {
                emitToast(it.message ?: "Erro ao salvar clipe.", isError = true)
            }
        }
    }

    fun deleteClip(clipId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.deleteClip(clipId)
            if (activeClipIdFlow.value == clipId) {
                activeClipIdFlow.value = null
                activeTrackFlow.value = emptyList()
            }
            emitToast("Clipe excluído.")
        }
    }

    fun toggleClipSelected(clipId: String, selected: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            val c = repository.getClip(clipId) ?: return@launch
            repository.saveClip(c.copy(selected = selected))
        }
    }

    fun selectAllClipsForVideo(videoId: String, selected: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.setSelectedForVideo(videoId, selected)
        }
    }

    fun setAllClipsSelected(selected: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.setSelectedForAll(selected)
        }
    }

    @OptIn(UnstableApi::class)
    fun exportSingleFromEditor(
        clipId: String?,
        videoId: String,
        title: String,
        startSec: Float,
        endSec: Float,
        resolution: String,
        autoFollow: Boolean,
        zoom: Float,
        offsetX: Float,
        offsetY: Float,
        layoutMode: String = SplitLayoutHelper.MODE_SPLIT,
        splitLayout: SplitLayout = SplitLayout(),
        captions: List<CaptionSegment> = emptyList(),
        captionStyle: CaptionStyle = CaptionStyle(),
        preset: ExportPreset
    ) {
        viewModelScope.launch {
            val savedClip = runCatching {
                saveClip(
                    clipId = clipId,
                    videoId = videoId,
                    title = title,
                    startSec = startSec,
                    endSec = endSec,
                    selected = true,
                    resolution = resolution,
                    autoFollow = autoFollow,
                    zoom = zoom,
                    offsetX = offsetX,
                    offsetY = offsetY,
                    layoutMode = layoutMode,
                    splitLayout = splitLayout,
                    captions = captions,
                    captionStyle = captionStyle
                )
            }.getOrElse {
                emitToast(it.message ?: "Erro ao preparar clipe.", isError = true)
                return@launch
            }
            enqueueExportClip(savedClip, preset, null, uiState.value.settings.autoSaveGallery)
            emitToast("Exportação enviada para fila!")
        }
    }

    @OptIn(UnstableApi::class)
    fun exportSelectedBatch(
        preset: ExportPreset,
        resolutionOverride: VideoResolution?,
        saveToGallery: Boolean
    ) {
        val selected = uiState.value.clips.filter { it.selected }
        if (selected.isEmpty()) {
            emitToast("Marque pelo menos um clipe para exportar.", isError = true)
            return
        }
        selected.forEach { clip ->
            enqueueExportClip(clip, preset, resolutionOverride, saveToGallery)
        }
        emitToast("${selected.size} clipe(s) adicionados à fila sequencial.")
    }

    @OptIn(UnstableApi::class)
    private fun enqueueExportClip(
        clip: ClipEntity,
        preset: ExportPreset,
        resolutionOverride: VideoResolution?,
        saveToGallery: Boolean
    ) {
        enqueueJob(JobKind.EXPORT, "Exportar (${preset.shortLabel}): ${clip.title}") { jobId ->
            val video = repository.getVideo(clip.videoId)
                ?: throw IllegalStateException("Vídeo de origem não encontrado.")
            val settings = settingsRepository.getSettings()
            val isSplitMode = clip.layoutMode == SplitLayoutHelper.MODE_SPLIT
            val isAdaptiveStream = MediaProbe.isAdaptiveStreamUrl(video.uriString)
            var track = if (isSplitMode || isAdaptiveStream) emptyList() else repository.decodeKeyframes(clip.keyframesJson)
            if (!isSplitMode && !isAdaptiveStream && clip.autoFollow && track.isEmpty()) {
                updateJob(jobId, progress = 5, message = "Calculando rastreamento de movimento...")
                track = MotionTracker.computeMotionTrack(
                    context = getApplication(),
                    uri = Uri.parse(video.uriString),
                    startSec = clip.startSec,
                    endSec = clip.endSec,
                    liteMode = settings.liteMode
                )
                repository.saveClip(clip.copy(keyframesJson = repository.encodeKeyframes(track)))
            }
            val exportEntity = VideoExporter.exportClip(
                context = getApplication(),
                video = video,
                clip = clip,
                keyframes = track,
                preset = preset,
                resolutionOverride = resolutionOverride,
                qualityPreset = settings.encodePreset,
                saveToGallery = saveToGallery,
                liteMode = settings.liteMode,
                onProgress = { pct, msg -> updateJob(jobId, progress = pct, message = msg) }
            )
            repository.saveExport(exportEntity)
            emitToast("Clipe \"${exportEntity.title}\" exportado com sucesso!")
        }
    }

    fun saveExportToGallery(export: ExportEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            val file = File(export.filePath)
            if (!file.exists()) {
                emitToast("Arquivo MP4 não encontrado.", isError = true)
                return@launch
            }
            val uri = VideoExporter.copyToMediaStoreGallery(getApplication(), file)
            if (uri != null) {
                repository.saveExport(export.copy(galleryUri = uri.toString()))
                emitToast("Salvo em Filmes / VNIX Clipes na Galeria!")
            } else {
                emitToast("Não foi possível salvar na Galeria.", isError = true)
            }
        }
    }

    fun deleteExport(export: ExportEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            File(export.filePath).delete()
            repository.deleteExport(export.id)
            emitToast("Exportação excluída.")
        }
    }

    fun updateSettings(newSettings: StudioSettings) {
        viewModelScope.launch {
            settingsRepository.updateSettings(newSettings)
            emitToast("Configurações salvas!")
        }
    }

    fun updateAiConfig(provider: AiProvider, groqKey: String, geminiKey: String) {
        viewModelScope.launch {
            val current = settingsRepository.getSettings()
            val cleanGroq = groqKey.trim()
            val cleanGemini = geminiKey.trim()
            settingsRepository.updateSettings(
                current.copy(
                    aiProvider = provider,
                    groqApiKey = cleanGroq,
                    geminiApiKey = cleanGemini
                )
            )
            if (cleanGroq != current.groqApiKey) {
                if (cleanGroq.isBlank()) settingsRepository.clearProviderTelemetry(AiProvider.GROQ)
                else settingsRepository.saveProviderTelemetry(
                    ProviderTelemetry(providerId = AiProvider.GROQ.id, status = AiConnectionStatus.UNTESTED)
                )
            }
            if (cleanGemini != current.geminiApiKey) {
                if (cleanGemini.isBlank()) settingsRepository.clearProviderTelemetry(AiProvider.GEMINI)
                else settingsRepository.saveProviderTelemetry(
                    ProviderTelemetry(providerId = AiProvider.GEMINI.id, status = AiConnectionStatus.UNTESTED)
                )
            }
            emitToast("Configuração de IA (${provider.label}) salva no aparelho!")
        }
    }

    fun saveApiKey(provider: AiProvider, rawKey: String) {
        viewModelScope.launch {
            val cleanKey = rawKey.trim()
            val current = settingsRepository.getSettings()
            val updated = when (provider) {
                AiProvider.GROQ -> current.copy(groqApiKey = cleanKey)
                AiProvider.GEMINI -> current.copy(geminiApiKey = cleanKey)
            }
            settingsRepository.updateSettings(updated)
            if (cleanKey.isBlank()) {
                settingsRepository.clearProviderTelemetry(provider)
                emitToast("Chave da ${provider.label} removida.")
            } else {
                val prevKey = current.keyFor(provider)
                if (prevKey != cleanKey) {
                    settingsRepository.saveProviderTelemetry(
                        ProviderTelemetry(
                            providerId = provider.id,
                            status = AiConnectionStatus.UNTESTED
                        )
                    )
                }
                emitToast("Chave da ${provider.label} salva com segurança!")
            }
        }
    }

    fun clearAiKey(provider: AiProvider) {
        viewModelScope.launch {
            val current = settingsRepository.getSettings()
            val updated = when (provider) {
                AiProvider.GROQ -> current.copy(groqApiKey = "")
                AiProvider.GEMINI -> current.copy(geminiApiKey = "")
            }
            settingsRepository.updateSettings(updated)
            settingsRepository.clearProviderTelemetry(provider)
            emitToast("Chave da ${provider.label} removida.")
        }
    }

    fun setSmartAiMode(enabled: Boolean) {
        viewModelScope.launch {
            val current = settingsRepository.getSettings()
            settingsRepository.updateSettings(current.copy(smartAiMode = enabled))
            emitToast(
                if (enabled) "Modo Inteligente ativado!"
                else "Seleção manual de IA ativada."
            )
        }
    }

    fun setManualAiProvider(provider: AiProvider) {
        viewModelScope.launch {
            val current = settingsRepository.getSettings()
            settingsRepository.updateSettings(
                current.copy(aiProvider = provider, smartAiMode = false)
            )
            emitToast("IA definida para ${provider.label}.")
        }
    }

    fun testApiConnection(provider: AiProvider, keyOverride: String? = null) {
        if (provider in testingProvidersFlow.value) return
        viewModelScope.launch {
            testingProvidersFlow.update { it + provider }
            try {
                val current = settingsRepository.getSettings()
                val keyToTest = (keyOverride ?: current.keyFor(provider)).trim()
                if (keyOverride != null && keyToTest != current.keyFor(provider)) {
                    val updated = when (provider) {
                        AiProvider.GROQ -> current.copy(groqApiKey = keyToTest)
                        AiProvider.GEMINI -> current.copy(geminiApiKey = keyToTest)
                    }
                    settingsRepository.updateSettings(updated)
                }
                val outcome = CloudAiClipAdvisor.testConnection(provider, keyToTest)
                settingsRepository.saveProviderTelemetry(outcome.telemetry)
                if (outcome.tokensUsed > 0 || outcome.requestsCount > 0) {
                    settingsRepository.recordAiUsage(
                        provider = provider,
                        tokensUsed = outcome.tokensUsed,
                        requestsCount = outcome.requestsCount
                    )
                }
                emitToast(
                    message = outcome.message,
                    isError = outcome.telemetry.status != AiConnectionStatus.CONNECTED &&
                        outcome.telemetry.status != AiConnectionStatus.UNCONFIGURED
                )
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                val msg = t.message ?: "Erro ao testar ${provider.label}."
                settingsRepository.saveProviderTelemetry(
                    ProviderTelemetry(
                        providerId = provider.id,
                        status = AiConnectionStatus.ERROR,
                        lastCheckedAtMs = System.currentTimeMillis(),
                        lastError = msg
                    )
                )
                emitToast(msg, isError = true)
            } finally {
                testingProvidersFlow.update { it - provider }
            }
        }
    }

    fun clearAiUsageHistory() {
        viewModelScope.launch {
            settingsRepository.clearDailyUsageHistory()
            emitToast("Histórico de consumo diário limpo.")
        }
    }

    fun analyzeClipWithAi(clipId: String) {
        val clip = uiState.value.clips.firstOrNull { it.id == clipId } ?: run {
            emitToast("Selecione um clipe válido para testar na IA.", isError = true)
            return
        }
        val video = uiState.value.videos.firstOrNull { it.id == clip.videoId } ?: run {
            emitToast("Vídeo de origem do clipe não encontrado.", isError = true)
            return
        }
        aiLabJob?.cancel()
        aiLabJob = viewModelScope.launch {
            val settings = settingsRepository.getSettings()
            val telemetry = settingsRepository.telemetryFlow.first()
            val decision = CloudAiClipAdvisor.chooseSmartProvider(settings, telemetry)
            val primary = decision.primary

            if (primary == null || settings.keyFor(primary).isBlank()) {
                val msg = "Nenhuma chave API configurada. Adicione Groq ou Gemini na aba Config."
                aiLabStateFlow.update {
                    it.copy(isLoading = false, statusMessage = "", errorMessage = msg)
                }
                emitToast(msg, isError = true)
                return@launch
            }

            aiLabStateFlow.update {
                it.copy(
                    isLoading = true,
                    statusMessage = "${decision.reason} — lendo legendas...",
                    errorMessage = null
                )
            }

            val existingCaptions = repository.decodeCaptions(clip.captionsJson)

            suspend fun executeFor(provider: AiProvider): CloudAiClipAdvisor.AiAnalysisOutcome {
                val outcome = CloudAiClipAdvisor.analyzeClipWithCloudAi(
                    provider = provider,
                    apiKey = settings.keyFor(provider),
                    video = video,
                    clip = clip,
                    clipCaptions = existingCaptions,
                    onProgress = { msg ->
                        aiLabStateFlow.update { state -> state.copy(statusMessage = msg) }
                    }
                )
                settingsRepository.saveProviderTelemetry(outcome.telemetry)
                settingsRepository.recordAiUsage(
                    provider = provider,
                    tokensUsed = outcome.tokensUsed,
                    requestsCount = 1
                )
                return outcome
            }

            try {
                val outcome = executeFor(primary)
                aiLabStateFlow.value = AiLabUiState(
                    isLoading = false,
                    statusMessage = "Concluído!",
                    errorMessage = null,
                    result = outcome.result
                )
                emitToast("Nota de viralização: ${outcome.result.viralScore}/100!")
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                if (t is CloudAiClipAdvisor.AiAnalysisException) {
                    settingsRepository.saveProviderTelemetry(t.telemetry)
                }

                val fallback = decision.fallback
                if (settings.smartAiMode && fallback != null && settings.keyFor(fallback).isNotBlank()) {
                    aiLabStateFlow.update {
                        it.copy(
                            statusMessage = "${primary.label} indisponível/limite. Modo Inteligente alternando para ${fallback.label}..."
                        )
                    }
                    try {
                        val fbOutcome = executeFor(fallback)
                        aiLabStateFlow.value = AiLabUiState(
                            isLoading = false,
                            statusMessage = "Concluído via ${fallback.label}!",
                            errorMessage = null,
                            result = fbOutcome.result
                        )
                        emitToast("Alternado para ${fallback.label} • Nota ${fbOutcome.result.viralScore}/100!")
                        return@launch
                    } catch (fbErr: Throwable) {
                        if (fbErr is CancellationException) throw fbErr
                        if (fbErr is CloudAiClipAdvisor.AiAnalysisException) {
                            settingsRepository.saveProviderTelemetry(fbErr.telemetry)
                        }
                        val combinedMsg = "${primary.label}: ${t.message} | ${fallback.label}: ${fbErr.message}"
                        aiLabStateFlow.update {
                            it.copy(isLoading = false, statusMessage = "", errorMessage = combinedMsg)
                        }
                        emitToast(fbErr.message ?: "Falha nas APIs configuradas.", isError = true)
                        return@launch
                    }
                }

                val msg = t.message ?: "Falha ao consultar a API de IA."
                aiLabStateFlow.update {
                    it.copy(
                        isLoading = false,
                        statusMessage = "",
                        errorMessage = msg
                    )
                }
                emitToast(msg, isError = true)
            }
        }
    }

    fun applyAiTitleToClip(clipId: String, newTitle: String) {
        val cleanTitle = newTitle.trim().take(80)
        if (cleanTitle.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            val existing = repository.getClip(clipId) ?: return@launch
            repository.saveClip(existing.copy(title = cleanTitle))
            aiLabStateFlow.update { cur ->
                val res = cur.result
                if (res != null && res.clipId == clipId) {
                    cur.copy(result = res.copy(clipTitle = cleanTitle))
                } else cur
            }
            emitToast("Título \"$cleanTitle\" aplicado no clipe!")
        }
    }

    fun cleanupTempCache() {
        viewModelScope.launch(Dispatchers.IO) {
            val count = MediaProbe.cleanupTempFiles(getApplication())
            emitToast("Cache limpo ($count arquivo(s) removido(s)).")
        }
    }

    fun cancelJob(jobId: String) {
        cancelledJobIds.add(jobId)
        val cur = jobsFlow.value.firstOrNull { it.id == jobId }
        if (cur?.status == JobStatus.RUNNING) {
            currentWorkerJob?.cancel()
        } else if (cur?.status == JobStatus.QUEUED) {
            updateJob(jobId, status = JobStatus.CANCELLED, message = "Cancelado pelo usuário.")
        }
    }

    private fun enqueueJob(kind: JobKind, title: String, block: suspend (String) -> Unit) {
        val jobId = UUID.randomUUID().toString().replace("-", "").take(10)
        val job = StudioJob(id = jobId, kind = kind, title = title)
        jobsFlow.update { list -> (listOf(job) + list).take(25) }
        taskQueue.trySend(QueuedTask(jobId) { block(jobId) })
    }

    private fun updateJob(
        jobId: String,
        status: JobStatus? = null,
        progress: Int? = null,
        message: String? = null
    ) {
        jobsFlow.update { list ->
            list.map { j ->
                if (j.id == jobId) {
                    j.copy(
                        status = status ?: j.status,
                        progress = progress ?: j.progress,
                        message = message ?: j.message
                    )
                } else j
            }
        }
    }

    fun emitToast(message: String, isError: Boolean = false) {
        _events.tryEmit(StudioEvent.Toast(message, isError))
    }

    private data class QuadData(
        val videos: List<VideoEntity>,
        val clips: List<ClipEntity>,
        val exports: List<ExportEntity>,
        val settings: StudioSettings
    )

    private data class SelectionData(
        val videoId: String?,
        val clipId: String?,
        val track: List<TrackKeyframe>,
        val tracking: Boolean,
        val jobs: List<StudioJob>
    )

    private data class AiMonitoringData(
        val telemetryMap: Map<AiProvider, ProviderTelemetry>,
        val dailyUsage: List<DailyAiUsage>,
        val testingProviders: Set<AiProvider>
    )
}

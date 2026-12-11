package com.example.engine

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.annotation.RequiresApi
import com.example.media.MediaProbe
import com.example.model.CaptionSegment
import com.example.model.ProviderTelemetry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

data class ClipTranscriptionResult(
    val segments: List<CaptionSegment>,
    val transcribedCount: Int,
    val statusMessage: String,
    val usedPlaceholderSlots: Boolean,
    val groqTelemetry: ProviderTelemetry? = null,
    val usedGroqWhisper: Boolean = false,
    val modelUsed: String? = null,
    val wordsCount: Int = 0,
    val errorMessage: String? = null
)

object AudioTranscriber {

    suspend fun transcribeClipAudio(
        context: Context,
        uri: Uri,
        clipStartSec: Float,
        clipEndSec: Float,
        silenceDb: Int,
        maxWordsPerChunk: Int,
        languageTag: String = "pt-BR",
        groqApiKey: String = "",
        onProgress: (String) -> Unit = {}
    ): ClipTranscriptionResult {
        val clipDur = (clipEndSec - clipStartSec).coerceAtLeast(0.5f)

        if (MediaProbe.isAdaptiveStreamUrl(uri.toString())) {
            val slots = CaptionTools.buildSpeechSlots(emptyList(), clipDur)
            return ClipTranscriptionResult(
                segments = slots,
                transcribedCount = 0,
                statusMessage = "Streams (.m3u8/.mpd) não permitem decodificar o áudio localmente. Use o microfone de cada linha ou digite abaixo.",
                usedPlaceholderSlots = true,
                errorMessage = "Streams (.m3u8/.mpd) não permitem decodificar o áudio localmente."
            )
        }

        val cleanGroqKey = groqApiKey.trim()
        val needPcm = cleanGroqKey.isNotEmpty() || Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        onProgress("Extraindo áudio do clipe...")
        val extracted = CaptionTools.extractSpeechWindowsAndPcm(
            context = context,
            uri = uri,
            clipStartSec = clipStartSec,
            clipEndSec = clipEndSec,
            silenceDb = silenceDb,
            capturePcm = needPcm
        )

        var capturedGroqTelemetry: ProviderTelemetry? = null
        var groqFallbackNote: String? = null
        var groqErrorMsg: String? = null
        if (cleanGroqKey.isNotEmpty() && extracted.fullPcm16kMonoLe.size >= 3200) {
            onProgress("Transcrevendo com Groq Whisper (whisper-large-v3-turbo)...")
            try {
                val wavBytes = CaptionTools.encodePcm16kMonoToWavBytes(extracted.fullPcm16kMonoLe, sampleRate = 16000)
                val whisperRes = CloudAiClipAdvisor.transcribeWavWithGroqWhisper(
                    apiKey = cleanGroqKey,
                    wavBytes = wavBytes,
                    clipDurationSec = clipDur,
                    maxWordsPerChunk = maxWordsPerChunk,
                    languageTag = languageTag
                )
                capturedGroqTelemetry = whisperRes.telemetry
                if (whisperRes.segments.isNotEmpty()) {
                    return ClipTranscriptionResult(
                        segments = whisperRes.segments,
                        transcribedCount = whisperRes.segments.size,
                        statusMessage = "${whisperRes.segments.size} bloco(s) e ${whisperRes.wordsCount} palavra(s) transcritas via ${whisperRes.modelUsed}!",
                        usedPlaceholderSlots = false,
                        groqTelemetry = capturedGroqTelemetry,
                        usedGroqWhisper = true,
                        modelUsed = whisperRes.modelUsed,
                        wordsCount = whisperRes.wordsCount
                    )
                } else {
                    return ClipTranscriptionResult(
                        segments = emptyList(),
                        transcribedCount = 0,
                        statusMessage = "Groq Whisper (${whisperRes.modelUsed}) não detectou fala audível neste trecho.",
                        usedPlaceholderSlots = true,
                        groqTelemetry = capturedGroqTelemetry,
                        usedGroqWhisper = true,
                        modelUsed = whisperRes.modelUsed,
                        wordsCount = 0
                    )
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                if (t is CloudAiClipAdvisor.AiAnalysisException) {
                    capturedGroqTelemetry = t.telemetry
                }
                val errText = t.message?.takeIf { it.isNotBlank() } ?: "Falha na API Groq Whisper."
                groqErrorMsg = errText
                groqFallbackNote = "Groq Whisper indisponível (${errText.take(65)}); tentando voz local."
            }
        } else if (cleanGroqKey.isNotEmpty()) {
            groqErrorMsg = "Não foi possível extrair áudio PCM suficiente deste trecho para enviar ao Whisper."
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            val slots = CaptionTools.buildSpeechSlots(extracted.speechWindows, clipDur)
            return ClipTranscriptionResult(
                segments = slots,
                transcribedCount = 0,
                statusMessage = "Criados ${slots.size} tempos de fala. Transcrição direta do arquivo de vídeo requer Android 13+ — toque no microfone de cada linha ou cole o texto.",
                usedPlaceholderSlots = true
            )
        }

        val hasDefaultRecognizer = SpeechRecognizer.isRecognitionAvailable(context)
        val hasOnDeviceRecognizer = SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        if (!hasDefaultRecognizer && !hasOnDeviceRecognizer) {
            val slots = CaptionTools.buildSpeechSlots(extracted.speechWindows, clipDur)
            return ClipTranscriptionResult(
                segments = slots,
                transcribedCount = 0,
                statusMessage = "Reconhecimento de voz do Android indisponível neste aparelho. Criados ${slots.size} tempos para editar ou colar .SRT.",
                usedPlaceholderSlots = true
            )
        }

        val phraseWindows = extracted.phrasePcmWindows
        if (phraseWindows.isEmpty()) {
            val slots = CaptionTools.buildSpeechSlots(extracted.speechWindows, clipDur)
            return ClipTranscriptionResult(
                segments = slots,
                transcribedCount = 0,
                statusMessage = "Nenhuma faixa de áudio clara encontrada neste trecho. Você pode usar o microfone de cada linha ou digitar abaixo.",
                usedPlaceholderSlots = true
            )
        }

        val resultSegments = mutableListOf<CaptionSegment>()
        var preferOnDevice = !hasDefaultRecognizer && hasOnDeviceRecognizer
        var lastErrorCode: Int? = null
        var transcribedPhraseCount = 0

        phraseWindows.forEachIndexed { idx, window ->
            onProgress("Transcrevendo fala ${idx + 1} de ${phraseWindows.size}...")
            var outcome = transcribePcmWindowApi33(
                context = context,
                pcm16kMonoLe = window.pcm16kMonoLe,
                languageTag = languageTag,
                useOnDevice = preferOnDevice
            )

            // If primary recognizer backend errored out on the first try, fallback to the other backend.
            if (outcome.text.isBlank() && outcome.errorCode != null) {
                val canSwitchToOnDevice = !preferOnDevice && hasOnDeviceRecognizer
                val canSwitchToDefault = preferOnDevice && hasDefaultRecognizer
                if (canSwitchToOnDevice || canSwitchToDefault) {
                    val alt = transcribePcmWindowApi33(
                        context = context,
                        pcm16kMonoLe = window.pcm16kMonoLe,
                        languageTag = languageTag,
                        useOnDevice = !preferOnDevice
                    )
                    if (alt.text.isNotBlank()) {
                        preferOnDevice = !preferOnDevice
                        outcome = alt
                    }
                }
            }

            if (outcome.errorCode != null) {
                lastErrorCode = outcome.errorCode
            }

            val spoken = outcome.text.trim()
            if (spoken.isNotEmpty()) {
                transcribedPhraseCount++
                val activeSubWindows = window.fineSpeechWindows.ifEmpty {
                    listOf(window.startSec to window.endSec)
                }
                val windowOrigin = activeSubWindows.first().first
                val spanDur = (activeSubWindows.last().second - windowOrigin).coerceAtLeast(0.4f)
                val localSubWindows = activeSubWindows.map { (fs, fe) ->
                    (fs - windowOrigin).coerceAtLeast(0f) to (fe - windowOrigin).coerceAtLeast(0.15f)
                }
                val energyOffsetInLocal = if (window.voiceEnergyBins.isNotEmpty()) {
                    window.energyOriginSec - windowOrigin
                } else {
                    0f
                }
                val prevEnd = resultSegments.lastOrNull()?.endSec ?: 0f
                val chunked = CaptionTools.autoChunkTextToSegments(
                    rawText = spoken,
                    clipDurationSec = spanDur,
                    speechWindows = localSubWindows,
                    maxWordsPerChunk = maxWordsPerChunk,
                    energyProfile = window.voiceEnergyBins,
                    energyBinSec = window.binDurationSec,
                    energyOriginOffsetSec = energyOffsetInLocal
                ).map { seg ->
                    val absS = (windowOrigin + seg.startSec).coerceIn(prevEnd, (clipDur - 0.15f).coerceAtLeast(prevEnd))
                    val absE = (windowOrigin + seg.endSec).coerceIn((absS + 0.18f).coerceAtMost(clipDur), clipDur)
                    seg.copy(startSec = absS, endSec = absE)
                }
                resultSegments.addAll(chunked)
            }
        }

        if (resultSegments.isNotEmpty()) {
            val suffix = if (groqFallbackNote != null) " ($groqFallbackNote)" else ""
            return ClipTranscriptionResult(
                segments = resultSegments.sortedBy { it.startSec },
                transcribedCount = resultSegments.size,
                statusMessage = "${resultSegments.size} legenda(s) transcrita(s) localmente ($transcribedPhraseCount/${phraseWindows.size} falas)$suffix.",
                usedPlaceholderSlots = false,
                groqTelemetry = capturedGroqTelemetry,
                usedGroqWhisper = false,
                modelUsed = "Reconhecimento Local (Android)",
                wordsCount = resultSegments.sumOf { it.text.split(Regex("\\s+")).count { w -> w.isNotEmpty() } }
            )
        }

        val slots = CaptionTools.buildSpeechSlots(extracted.speechWindows, clipDur)
        val reason = when (lastErrorCode) {
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Permissão de áudio/microfone necessária para o reconhecedor do sistema."
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "Idioma '$languageTag' sem pacote de fala ativo no aparelho."
            SpeechRecognizer.ERROR_NETWORK,
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Sem conexão para o serviço de fala do aparelho (ou baixe o pacote offline nas configurações do Google)."
            else -> "O serviço de voz do aparelho não retornou texto para este trecho (música/ruído ou aparelho sem suporte a arquivo de áudio)."
        }
        val combinedReason = if (!groqErrorMsg.isNullOrBlank()) "$groqErrorMsg • $reason" else reason
        return ClipTranscriptionResult(
            segments = slots,
            transcribedCount = 0,
            statusMessage = "$combinedReason Foram criados ${slots.size} tempos em branco para ditar ou digitar.",
            usedPlaceholderSlots = true,
            groqTelemetry = capturedGroqTelemetry,
            errorMessage = groqErrorMsg ?: reason
        )
    }

    private data class WindowAsrOutcome(
        val text: String,
        val errorCode: Int? = null
    )

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private suspend fun transcribePcmWindowApi33(
        context: Context,
        pcm16kMonoLe: ByteArray,
        languageTag: String,
        useOnDevice: Boolean
    ): WindowAsrOutcome = withContext(Dispatchers.Main) {
        val result = withTimeoutOrNull(18_000L) {
            suspendCancellableCoroutine { cont ->
                var recognizer: SpeechRecognizer? = null
                var readFd: ParcelFileDescriptor? = null
                var writeFd: ParcelFileDescriptor? = null
                var writerJob: kotlinx.coroutines.Job? = null
                var finished = false
                var latestPartial = ""

                fun finishOnce(outcome: WindowAsrOutcome) {
                    if (finished) return
                    finished = true
                    writerJob?.cancel()
                    runCatching { writeFd?.close() }
                    runCatching { readFd?.close() }
                    runCatching { recognizer?.destroy() }
                    if (cont.isActive) {
                        cont.resume(outcome)
                    }
                }

                try {
                    val pipe = ParcelFileDescriptor.createPipe()
                    readFd = pipe[0]
                    writeFd = pipe[1]

                    val createdRecognizer = if (useOnDevice && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
                        SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
                    } else {
                        SpeechRecognizer.createSpeechRecognizer(context)
                    }
                    recognizer = createdRecognizer

                    createdRecognizer.setRecognitionListener(object : RecognitionListener {
                        override fun onReadyForSpeech(params: Bundle?) {}
                        override fun onBeginningOfSpeech() {}
                        override fun onRmsChanged(rmsdB: Float) {}
                        override fun onBufferReceived(buffer: ByteArray?) {}
                        override fun onEndOfSpeech() {}
                        override fun onError(error: Int) {
                            val fallback = latestPartial.trim()
                            if (fallback.isNotEmpty() && (error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT || error == SpeechRecognizer.ERROR_NO_MATCH)) {
                                finishOnce(WindowAsrOutcome(fallback))
                            } else {
                                finishOnce(WindowAsrOutcome(fallback, errorCode = error))
                            }
                        }

                        override fun onResults(results: Bundle?) {
                            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            val best = matches?.firstOrNull()?.trim().orEmpty().ifEmpty { latestPartial.trim() }
                            finishOnce(WindowAsrOutcome(best))
                        }

                        override fun onPartialResults(partialResults: Bundle?) {
                            val partial = partialResults
                                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                ?.firstOrNull()
                                ?.trim()
                            if (!partial.isNullOrEmpty()) {
                                latestPartial = partial
                            }
                        }

                        override fun onEvent(eventType: Int, params: Bundle?) {}
                    })

                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
                        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, readFd)
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 16000)
                    }

                    createdRecognizer.startListening(intent)

                    val fdToWrite = writeFd
                    writerJob = CoroutineScope(Dispatchers.IO).launch {
                        try {
                            ParcelFileDescriptor.AutoCloseOutputStream(fdToWrite).use { out ->
                                val chunkBytes = 3200 // 100ms of 16kHz 16-bit mono
                                var offset = 0
                                while (offset < pcm16kMonoLe.size) {
                                    val len = minOf(chunkBytes, pcm16kMonoLe.size - offset)
                                    out.write(pcm16kMonoLe, offset, len)
                                    out.flush()
                                    offset += len
                                    delay(16L)
                                }
                                // 450ms trailing silence so recognizer endpointing completes cleanly
                                val silence = ByteArray(14400)
                                out.write(silence)
                                out.flush()
                            }
                        } catch (_: CancellationException) {
                            // Ignored on cancellation
                        } catch (_: Throwable) {
                            // Pipe closed by recognizer when utterance completes
                        }
                    }

                    cont.invokeOnCancellation {
                        finishOnce(WindowAsrOutcome(""))
                    }
                } catch (_: Throwable) {
                    finishOnce(WindowAsrOutcome("", errorCode = SpeechRecognizer.ERROR_CLIENT))
                }
            }
        }
        result ?: WindowAsrOutcome("", errorCode = SpeechRecognizer.ERROR_NETWORK_TIMEOUT)
    }
}

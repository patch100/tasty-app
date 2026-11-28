package dev.tasty.ai

import android.graphics.Bitmap
import android.util.Log
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.ImagePart
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * On-device Gemini Nano via the ML Kit GenAI Prompt API.
 * Only works on supported devices (e.g. recent Pixels / flagships with AICore) and while the app
 * is in the foreground. Everything ML Kit-specific lives in this file so it's easy to adjust as the
 * (beta) API changes.
 */
class NanoDescriber(private val scope: CoroutineScope) {
    private val model by lazy { Generation.getClient() }
    @Volatile private var downloading = false

    enum class Status { AVAILABLE, DOWNLOADABLE, DOWNLOADING, UNAVAILABLE }

    suspend fun status(): Status = runCatching {
        when (model.checkStatus()) {
            FeatureStatus.AVAILABLE -> Status.AVAILABLE
            FeatureStatus.DOWNLOADABLE -> Status.DOWNLOADABLE
            FeatureStatus.DOWNLOADING -> Status.DOWNLOADING
            else -> Status.UNAVAILABLE
        }
    }.getOrElse {
        Log.w(TAG, "checkStatus failed", it)
        Status.UNAVAILABLE
    }

    /** Kicks off the model download in the background if the device supports it. */
    fun downloadIfNeeded() {
        if (downloading) return
        downloading = true
        scope.launch {
            runCatching {
                model.download().collect { s ->
                    when (s) {
                        is DownloadStatus.DownloadCompleted -> Log.i(TAG, "Gemini Nano ready")
                        is DownloadStatus.DownloadFailed -> Log.w(TAG, "Nano download failed", s.e)
                        else -> Unit
                    }
                }
            }.onFailure { Log.w(TAG, "download failed", it) }
            downloading = false
        }
    }

    /** Returns null if Nano isn't usable right now. */
    suspend fun describe(bitmap: Bitmap?, prompt: String): String? {
        when (status()) {
            Status.AVAILABLE -> Unit
            Status.DOWNLOADABLE -> { downloadIfNeeded(); return null }
            else -> return null
        }
        return runCatching {
            val response = if (bitmap != null) {
                model.generateContent(generateContentRequest(ImagePart(bitmap), TextPart(prompt)) {})
            } else {
                model.generateContent(prompt)
            }
            response.candidates.firstOrNull()?.text
        }.onFailure { Log.w(TAG, "Nano inference failed", it) }.getOrNull()
    }

    private companion object { const val TAG = "NanoDescriber" }
}

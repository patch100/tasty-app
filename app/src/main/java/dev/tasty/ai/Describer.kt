package dev.tasty.ai

import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import dev.tasty.data.ImageStore
import dev.tasty.data.LibraryRepository
import dev.tasty.data.Settings
import dev.tasty.data.Urls
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Writes a short "vibe" description for a saved item.
 * Tries on-device Gemini Nano first; falls back to the Gemini API (Flash-Lite) if the user
 * pasted an API key in Settings.
 */
class Describer(
    private val repo: () -> LibraryRepository,
    private val images: ImageStore,
    private val settings: Settings,
    private val scope: CoroutineScope,
) {
    val nano = NanoDescriber(scope)
    private val queue = Channel<Long>(Channel.UNLIMITED)
    private val _busy = MutableStateFlow<Set<Long>>(emptySet())
    val busy: StateFlow<Set<Long>> = _busy.asStateFlow()
    private val _failures = MutableStateFlow<Map<Long, String>>(emptyMap())
    /** Why the last attempt for an item produced nothing, so the UI isn't silent. */
    val failures: StateFlow<Map<Long, String>> = _failures.asStateFlow()

    init {
        scope.launch {
            for (id in queue) {
                _busy.value += id
                runCatching { describeNow(id) }.onFailure {
                    Log.w(TAG, "describe $id failed", it)
                    _failures.value += id to ((it as? DescribeException)?.message ?: "Couldn't describe this one.")
                }
                _busy.value -= id
            }
        }
    }

    fun enqueue(itemId: Long) {
        _failures.value -= itemId
        queue.trySend(itemId)
    }

    fun onItemSaved(itemId: Long) { if (settings.autoDescribe.value) enqueue(itemId) }

    suspend fun describeAllMissing(): Int {
        val missing = repo().itemsWithoutDescription()
        missing.forEach { enqueue(it.id) }
        return missing.size
    }

    private suspend fun describeNow(itemId: Long) {
        val item = repo().getItem(itemId) ?: return
        val bitmap = item.imagePath?.let { images.loadForModel(it) }
        val prompt = buildPrompt(item.title, item.sourceUrl, hasImage = bitmap != null)
        val text = try {
            nano.describe(bitmap, prompt) ?: run {
                if (settings.geminiApiKey.value.isBlank()) throw DescribeException(
                    "On-device Gemini Nano isn't ready on this phone. Add a Gemini API key in Settings to use the cloud instead.",
                )
                cloudDescribe(bitmap, prompt)
            }
        } finally {
            bitmap?.recycle()
        }
        val clean = text?.trim()?.trim('"')?.lines()?.joinToString(" ")?.take(280)
        if (clean.isNullOrBlank()) throw DescribeException("The model returned an empty description. Try again.")
        repo().setDescription(itemId, clean)
    }

    private fun buildPrompt(title: String?, url: String?, hasImage: Boolean) = buildString {
        append("You are helping someone catalog their taste. ")
        if (hasImage) append("Look at this image") else append("Consider this link")
        title?.let { append(" titled \"$it\"") }
        Urls.domain(url)?.let { append(" from $it") }
        append(". Write ONE short, vivid sentence (max 25 words) describing what it is and its style or vibe ")
        append("(e.g. colors, era, mood, materials). No preamble, no hashtags.")
    }

    private suspend fun cloudDescribe(bitmap: Bitmap?, prompt: String): String? {
        val key = settings.geminiApiKey.value
        val model = settings.geminiModel.value.ifBlank { Settings.DEFAULT_CLOUD_MODEL }
        return withContext(Dispatchers.IO) {
            val result = runCatching {
                val body = buildJsonObject {
                    putJsonArray("contents") {
                        addJsonObject {
                            putJsonArray("parts") {
                                if (bitmap != null) addJsonObject {
                                    putJsonObject("inline_data") {
                                        put("mime_type", "image/jpeg")
                                        put("data", bitmap.toBase64Jpeg())
                                    }
                                }
                                addJsonObject { put("text", prompt) }
                            }
                        }
                    }
                    putJsonObject("generationConfig") {
                        put("maxOutputTokens", 100)
                        put("temperature", 0.6)
                    }
                }.toString()
                val conn = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                    .openConnection() as HttpURLConnection
                conn.requestMethod = "POST"
                conn.connectTimeout = 15_000
                conn.readTimeout = 30_000
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.setRequestProperty("x-goog-api-key", key)
                conn.outputStream.use { it.write(body.toByteArray()) }
                val code = conn.responseCode
                if (code !in 200..299) {
                    Log.w(TAG, "Gemini API $code: ${conn.errorStream?.bufferedReader()?.readText()}")
                    throw DescribeException(
                        when (code) {
                            400, 401, 403 -> "Gemini API rejected the request (HTTP $code). Check the API key in Settings."
                            404 -> "Gemini API doesn't know the model \"$model\". Check the model name in Settings."
                            429 -> "Gemini API rate limit hit. Try again in a minute."
                            else -> "Gemini API error (HTTP $code)."
                        },
                    )
                }
                val json = Json.parseToJsonElement(conn.inputStream.bufferedReader().readText()).jsonObject
                json["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
                    ?.get("content")?.jsonObject?.get("parts")?.jsonArray
                    ?.joinToString("") { it.jsonObject["text"]?.jsonPrimitive?.content.orEmpty() }
            }
            result.exceptionOrNull()?.let { e ->
                throw e as? DescribeException ?: DescribeException("Couldn't reach the Gemini API: ${e.javaClass.simpleName}")
            }
            result.getOrNull()
        }
    }

    private fun Bitmap.toBase64Jpeg(): String {
        val out = ByteArrayOutputStream()
        compress(Bitmap.CompressFormat.JPEG, 80, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    private companion object { const val TAG = "Describer" }
}

class DescribeException(message: String) : Exception(message)

package dev.tasty.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.util.UUID
import kotlin.math.max

/**
 * Stores images in app-private storage (filesDir/images), normalized to JPEG with a bounded size
 * so they're cheap to show and quick to beam to a nearby phone.
 */
class ImageStore(private val context: Context) {
    private val dir = File(context.filesDir, "images").apply { mkdirs() }

    suspend fun saveFromUri(uri: Uri): String? = withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver
            save({ resolver.openInputStream(uri) ?: error("cannot open $uri") })
        }.getOrNull()
    }

    suspend fun saveFromBytes(bytes: ByteArray): String? = withContext(Dispatchers.IO) {
        runCatching { save({ ByteArrayInputStream(bytes) }) }.getOrNull()
    }

    suspend fun saveFromFile(file: File): String? = withContext(Dispatchers.IO) {
        runCatching { save({ file.inputStream() }) }.getOrNull()
    }

    fun delete(path: String?) {
        if (path != null && path.startsWith(dir.absolutePath)) File(path).delete()
    }

    /** Small bitmap for on-device / cloud model input. */
    suspend fun loadForModel(path: String, maxDim: Int = 768): Bitmap? = withContext(Dispatchers.IO) {
        runCatching { decodeSampled({ File(path).inputStream() }, maxDim) }.getOrNull()
    }

    private fun save(open: () -> InputStream): String {
        val bitmap = decodeSampled(open, MAX_DIM) ?: error("decode failed")
        val out = File(dir, "${UUID.randomUUID()}.jpg")
        out.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        bitmap.recycle()
        return out.absolutePath
    }

    companion object {
        const val MAX_DIM = 1600

        fun decodeSampled(open: () -> InputStream, maxDim: Int): Bitmap? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            open().use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var sample = 1
            while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxDim) sample *= 2
            val decoded = open().use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
            } ?: return null

            val rotation = runCatching {
                open().use { ExifInterface(it).rotationDegrees }
            }.getOrDefault(0)

            val scale = maxDim.toFloat() / max(decoded.width, decoded.height)
            if (rotation == 0 && scale >= 1f) return decoded

            val matrix = Matrix().apply {
                if (scale < 1f) postScale(scale, scale)
                if (rotation != 0) postRotate(rotation.toFloat())
            }
            val result = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
            if (result !== decoded) decoded.recycle()
            return result
        }
    }
}

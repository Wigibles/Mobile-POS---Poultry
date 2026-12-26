package com.example.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.core.graphics.scale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max

/**
 * Prepares product photos for clean, fast multi-device display:
 * - Creates FileProvider Uris for the system camera (`TakePicture`)
 * - Resizes down to max 1024 px and compresses to JPEG (~82% quality)
 * - Fixes camera EXIF orientation so sideways photos render upright
 * - Saves a local backup copy so the photo previews immediately even offline
 */
object ProductImageHelper {
    private const val MAX_DIMENSION_PX = 1024
    private const val JPEG_QUALITY = 82

    fun createCameraPhotoUri(context: Context): Uri {
        val dir = File(context.cacheDir, "product_photos").apply { mkdirs() }
        val file = File(dir, "capture_${System.currentTimeMillis()}.jpg")
        return FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
    }

    suspend fun compressAndCacheLocal(context: Context, uri: Uri): Pair<ByteArray, String>? =
        withContext(Dispatchers.IO) {
            try {
                // First pass: decode image bounds only (avoids OOM on large camera photos)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, bounds)
                }
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null

                var sampleSize = 1
                val largest = max(bounds.outWidth, bounds.outHeight)
                while (largest / sampleSize > MAX_DIMENSION_PX * 2) {
                    sampleSize *= 2
                }

                // Second pass: decode subsampled bitmap
                val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
                val raw = context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, decodeOpts)
                } ?: return@withContext null

                // Read EXIF orientation safely (API 24+ InputStream constructor; some providers omit it)
                @Suppress("ExifInterface")
                val rotationDegrees = try {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        when (
                            android.media.ExifInterface(stream).getAttributeInt(
                                android.media.ExifInterface.TAG_ORIENTATION,
                                android.media.ExifInterface.ORIENTATION_NORMAL
                            )
                        ) {
                            android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                            android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                            android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                            else -> 0f
                        }
                    } ?: 0f
                } catch (_: Exception) {
                    0f
                }

                val upright = if (rotationDegrees != 0f) {
                    val matrix = Matrix().apply { postRotate(rotationDegrees) }
                    Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true).also {
                        if (it !== raw) raw.recycle()
                    }
                } else {
                    raw
                }

                // Final exact scale to <= MAX_DIMENSION_PX
                val maxSide = max(upright.width, upright.height)
                val scaled = if (maxSide > MAX_DIMENSION_PX) {
                    val ratio = MAX_DIMENSION_PX.toFloat() / maxSide.toFloat()
                    val w = (upright.width * ratio).toInt().coerceAtLeast(1)
                    val h = (upright.height * ratio).toInt().coerceAtLeast(1)
                    upright.scale(w, h).also {
                        if (it !== upright) upright.recycle()
                    }
                } else {
                    upright
                }

                val bytes = ByteArrayOutputStream().use { out ->
                    scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
                    out.toByteArray()
                }
                scaled.recycle()

                val imagesDir = File(context.filesDir, "product_images").apply { if (!exists()) mkdirs() }
                val destFile = File(imagesDir, "prod_${System.currentTimeMillis()}.jpg")
                destFile.writeBytes(bytes)

                bytes to destFile.absolutePath
            } catch (_: Exception) {
                null
            }
        }
}

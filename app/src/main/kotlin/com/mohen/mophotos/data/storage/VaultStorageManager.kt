package com.mohen.mophotos.data.storage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.os.Build
import android.webkit.MimeTypeMap
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

data class StreamWriteResult(
    val tempFile: File,
    val sizeBytes: Long,
    val sha256Hex: String
)

data class ExtractedMediaInfo(
    val width: Int,
    val height: Int,
    val durationMs: Long,
    val thumbRelativePath: String?
)

class VaultStorageManager(context: Context) {
    private val appContext = context.applicationContext

    val vaultRoot: File = File(appContext.filesDir, "vault").apply { mkdirs() }
    val thumbsRoot: File = File(appContext.filesDir, "thumbs").apply { mkdirs() }
    val tempRoot: File = File(appContext.cacheDir, "import_tmp").apply { mkdirs() }

    fun resolveMediaFile(relativePath: String): File = File(vaultRoot, relativePath)

    fun resolveThumbFile(relativePath: String?): File? =
        relativePath?.let { File(thumbsRoot, it) }

    fun clearStaleTempFiles() {
        tempRoot.listFiles()?.forEach { runCatching { it.deleteRecursively() } }
    }

    /**
     * 单遍流式读取外部文件流，同时写入内部临时文件并计算 SHA-256，大视频零内存膨胀。
     */
    suspend fun writeStreamWithHash(
        input: InputStream,
        maxBytes: Long? = null,
        onBytesCopied: ((Long) -> Unit)? = null
    ): StreamWriteResult = withContext(Dispatchers.IO) {
        tempRoot.mkdirs()
        val tempFile = File(tempRoot, "tmp_${UUID.randomUUID()}.part")
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        val buffer = ByteArray(128 * 1024)

        try {
            FileOutputStream(tempFile).use { fos ->
                while (true) {
                    val toRead = if (maxBytes != null) {
                        val rem = maxBytes - total
                        if (rem <= 0L) break
                        minOf(buffer.size.toLong(), rem).toInt()
                    } else {
                        buffer.size
                    }
                    val read = input.read(buffer, 0, toRead)
                    if (read <= 0) break
                    fos.write(buffer, 0, read)
                    digest.update(buffer, 0, read)
                    total += read
                    onBytesCopied?.invoke(total)
                }
                fos.fd.sync()
            }
        } catch (t: Throwable) {
            runCatching { tempFile.delete() }
            throw t
        }

        val hashHex = digest.digest().joinToString("") { "%02x".format(it) }
        StreamWriteResult(
            tempFile = tempFile,
            sizeBytes = total,
            sha256Hex = hashHex
        )
    }

    /**
     * 将校验通过的临时文件原子移入私有沙盒目录（同一内部文件系统 rename 瞬间完成）。
     */
    suspend fun commitTempFileToVault(
        tempFile: File,
        originalName: String,
        mimeType: String
    ): String = withContext(Dispatchers.IO) {
        val uuid = UUID.randomUUID().toString().replace("-", "")
        val shard = uuid.substring(0, 2)
        val ext = resolveSafeExtension(originalName, mimeType)
        val fileName = if (ext.isNotEmpty()) "$uuid.$ext" else uuid
        val relativePath = "$shard/$fileName"
        val destFile = File(vaultRoot, relativePath)
        destFile.parentFile?.mkdirs()

        if (!tempFile.renameTo(destFile)) {
            tempFile.copyTo(destFile, overwrite = true)
            tempFile.delete()
        }
        relativePath
    }

    suspend fun extractMetadataAndGenerateThumb(
        mediaFile: File,
        vaultRelativePath: String,
        isVideo: Boolean
    ): ExtractedMediaInfo = withContext(Dispatchers.IO) {
        val stem = vaultRelativePath.substringBeforeLast('.')
        val thumbRel = "$stem.webp"
        val thumbDest = File(thumbsRoot, thumbRel).apply { parentFile?.mkdirs() }

        if (isVideo) {
            extractVideoInfo(mediaFile, thumbDest, thumbRel)
        } else {
            extractImageInfo(mediaFile, thumbDest, thumbRel)
        }
    }

    private fun extractVideoInfo(
        mediaFile: File,
        thumbDest: File,
        thumbRel: String
    ): ExtractedMediaInfo {
        val retriever = MediaMetadataRetriever()
        var width = 0
        var height = 0
        var durationMs = 0L
        var savedThumb: String? = null

        try {
            retriever.setDataSource(mediaFile.absolutePath)
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            val rawW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull() ?: 0
            val rawH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull() ?: 0
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                ?.toIntOrNull() ?: 0

            if (rotation == 90 || rotation == 270) {
                width = rawH
                height = rawW
            } else {
                width = rawW
                height = rawH
            }

            // 避开片头 0 秒黑屏，优先取 2.5 秒或 1/4 处的关键帧
            val targetTimeUs = when {
                durationMs > 5_000L -> 2_500_000L
                durationMs > 0L -> (durationMs * 1000L) / 3L
                else -> 0L
            }

            var frame = retriever.getScaledFrameAtTime(
                targetTimeUs,
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                512,
                512
            )
            if (frame == null || isMostlyBlack(frame)) {
                val fallback = retriever.getScaledFrameAtTime(
                    (durationMs * 500L).coerceAtLeast(0L),
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    512,
                    512
                )
                if (fallback != null) {
                    frame?.recycle()
                    frame = fallback
                }
            }

            if (frame != null) {
                if (saveWebpThumb(frame, thumbDest)) {
                    savedThumb = thumbRel
                }
                frame.recycle()
            }
        } catch (_: Throwable) {
            // 某些编码无法提帧时允许回退为无静态缩略图，由 Coil VideoFrameDecoder 兜底
        } finally {
            runCatching { retriever.release() }
        }

        return ExtractedMediaInfo(
            width = width,
            height = height,
            durationMs = durationMs,
            thumbRelativePath = savedThumb
        )
    }

    private fun extractImageInfo(
        mediaFile: File,
        thumbDest: File,
        thumbRel: String
    ): ExtractedMediaInfo {
        var width = 0
        var height = 0
        var savedThumb: String? = null

        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(mediaFile.absolutePath, bounds)
            val rawW = bounds.outWidth.coerceAtLeast(0)
            val rawH = bounds.outHeight.coerceAtLeast(0)

            val exifRotation = runCatching {
                val exif = ExifInterface(mediaFile)
                when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
            }.getOrDefault(0)

            if (exifRotation == 90 || exifRotation == 270) {
                width = rawH
                height = rawW
            } else {
                width = rawW
                height = rawH
            }

            if (rawW > 0 && rawH > 0) {
                var sampleSize = 1
                val maxSide = maxOf(rawW, rawH)
                while (maxSide / (sampleSize * 2) >= 512) {
                    sampleSize *= 2
                }
                val decodeOpts = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                var decoded = BitmapFactory.decodeFile(mediaFile.absolutePath, decodeOpts)
                if (decoded != null) {
                    if (exifRotation != 0) {
                        val matrix = Matrix().apply { postRotate(exifRotation.toFloat()) }
                        val rotated = Bitmap.createBitmap(
                            decoded, 0, 0, decoded.width, decoded.height, matrix, true
                        )
                        if (rotated !== decoded) decoded.recycle()
                        decoded = rotated
                    }
                    val scaled = scaleDownMaxSide(decoded, 512)
                    if (scaled !== decoded) decoded.recycle()
                    if (saveWebpThumb(scaled, thumbDest)) {
                        savedThumb = thumbRel
                    }
                    scaled.recycle()
                }
            }
        } catch (_: Throwable) {
        }

        return ExtractedMediaInfo(
            width = width,
            height = height,
            durationMs = 0L,
            thumbRelativePath = savedThumb
        )
    }

    private fun scaleDownMaxSide(src: Bitmap, targetMax: Int): Bitmap {
        val w = src.width
        val h = src.height
        val maxSide = maxOf(w, h)
        if (maxSide <= targetMax || maxSide <= 0) return src
        val ratio = targetMax.toFloat() / maxSide.toFloat()
        val nw = (w * ratio).toInt().coerceAtLeast(1)
        val nh = (h * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, nw, nh, true)
    }

    private fun isMostlyBlack(bmp: Bitmap): Boolean {
        val w = bmp.width
        val h = bmp.height
        if (w <= 0 || h <= 0) return true
        var brightSamples = 0
        val stepX = (w / 5).coerceAtLeast(1)
        val stepY = (h / 5).coerceAtLeast(1)
        var totalSamples = 0
        var y = stepY / 2
        while (y < h) {
            var x = stepX / 2
            while (x < w) {
                val pixel = bmp.getPixel(x, y)
                val r = (pixel shr 16) and 0xFF
                val g = (pixel shr 8) and 0xFF
                val b = pixel and 0xFF
                if (r + g + b > 45) brightSamples++
                totalSamples++
                x += stepX
            }
            y += stepY
        }
        return totalSamples > 0 && brightSamples * 5 < totalSamples
    }

    @Suppress("DEPRECATION")
    private fun saveWebpThumb(bitmap: Bitmap, dest: File): Boolean {
        return runCatching {
            FileOutputStream(dest).use { fos ->
                val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Bitmap.CompressFormat.WEBP_LOSSY
                } else {
                    Bitmap.CompressFormat.WEBP
                }
                bitmap.compress(format, 82, fos)
            }
            dest.exists() && dest.length() > 0L
        }.getOrDefault(false)
    }

    suspend fun deletePhysicalMedia(vaultRelativePath: String, thumbRelativePath: String?) =
        withContext(Dispatchers.IO) {
            runCatching { resolveMediaFile(vaultRelativePath).delete() }
            runCatching { resolveThumbFile(thumbRelativePath)?.delete() }
        }

    fun resolveSafeExtension(fileName: String, mimeType: String): String {
        val fromName = fileName.substringAfterLast('.', "")
            .lowercase(Locale.US)
            .filter { it.isLetterOrDigit() }
            .take(8)
        if (fromName.isNotEmpty()) return fromName

        return MimeTypeMap.getSingleton()
            .getExtensionFromMimeType(mimeType.lowercase(Locale.US))
            ?.lowercase(Locale.US)
            .orEmpty()
    }

    companion object {
        fun guessMimeType(fileName: String, fallback: String? = null): String {
            if (!fallback.isNullOrBlank() && (fallback.startsWith("image/") || fallback.startsWith("video/"))) {
                return fallback
            }
            val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
            return when (ext) {
                "mp4", "m4v" -> "video/mp4"
                "mkv" -> "video/x-matroska"
                "mov" -> "video/quicktime"
                "webm" -> "video/webm"
                "avi" -> "video/x-msvideo"
                "flv" -> "video/x-flv"
                "ts", "m2ts" -> "video/mp2t"
                "3gp" -> "video/3gpp"
                "jpg", "jpeg" -> "image/jpeg"
                "png" -> "image/png"
                "gif" -> "image/gif"
                "webp" -> "image/webp"
                "heic", "heif" -> "image/heic"
                "bmp" -> "image/bmp"
                "avif" -> "image/avif"
                else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
            }
        }

        fun isSupportedMediaMime(mimeType: String, fileName: String): Boolean {
            val resolved = guessMimeType(fileName, mimeType)
            return resolved.startsWith("image/") || resolved.startsWith("video/")
        }
    }
}

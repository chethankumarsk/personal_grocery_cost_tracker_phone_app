package dev.groceryledger.data.scan

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import androidx.core.content.FileProvider
import dev.groceryledger.domain.scan.BillMediaPayload
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import java.util.UUID

/**
 * Prepares camera photos and shared images/PDFs in memory for bill scanning and keeps
 * temporary camera captures strictly inside `cacheDir/scan_tmp/`.
 */
class BillMediaPreprocessor(context: Context) {
    private val appContext = context.applicationContext
    private val tempDir: File = File(appContext.cacheDir, TEMP_DIR_NAME)

    fun createCameraCaptureFile(): File = createCaptureFileIn(tempDir)

    fun contentUriFor(file: File): Uri =
        FileProvider.getUriForFile(appContext, "${appContext.packageName}.updates", file)

    /** Reads, validates, and (for images) downsamples/rotates the media off the main thread. */
    fun prepare(uri: Uri): BillMediaPayload {
        val mime = appContext.contentResolver.getType(uri)?.trim()?.lowercase(Locale.ROOT)
        return when {
            mime == MIME_PDF -> readPdf(uri, invalidMessage = "Selected file is not a valid PDF.")
            mime != null && mime.startsWith("image/") -> readAndCompressImage(uri)
            mime.isNullOrEmpty() || mime == MIME_OCTET_STREAM -> {
                readPdf(uri, invalidMessage = "Unsupported file type. Share an image or PDF.")
            }
            else -> throw IllegalArgumentException("Unsupported file type: $mime")
        }
    }

    fun deleteTempFile(file: File?) {
        deleteTempFileIn(tempDir, file)
    }

    private fun readPdf(uri: Uri, invalidMessage: String): BillMediaPayload {
        val bytes = openInputStream(uri).use { input ->
            readPdfWithLimit(input, MAX_PDF_BYTES, invalidHeaderMessage = invalidMessage)
        }
        return BillMediaPayload(bytes = bytes, mimeType = MIME_PDF)
    }

    private fun readAndCompressImage(uri: Uri): BillMediaPayload {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        openInputStream(uri).use { input ->
            BitmapFactory.decodeStream(input, null, bounds)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw IllegalArgumentException("Could not read image dimensions.")
        }

        val orientation = runCatching {
            openInputStream(uri).use { input ->
                ExifInterface(input).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            }
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, MAX_IMAGE_DIMENSION)
        }
        val decoded = openInputStream(uri).use { input ->
            BitmapFactory.decodeStream(input, null, decodeOptions)
        } ?: throw IllegalArgumentException("Could not decode the selected image.")

        var processed: Bitmap = decoded
        try {
            val matrix = buildTransformMatrix(
                width = decoded.width,
                height = decoded.height,
                orientation = orientation,
                maxDim = MAX_IMAGE_DIMENSION,
            )
            if (matrix != null) {
                processed = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
            }
            val jpegBytes = compressToJpeg(processed, MAX_IMAGE_BYTES)
            return BillMediaPayload(bytes = jpegBytes, mimeType = MIME_JPEG)
        } finally {
            if (processed !== decoded) {
                processed.recycle()
            }
            decoded.recycle()
        }
    }

    private fun openInputStream(uri: Uri): InputStream =
        appContext.contentResolver.openInputStream(uri)
            ?: throw IOException("Could not open the selected file.")

    private fun buildTransformMatrix(
        width: Int,
        height: Int,
        orientation: Int,
        maxDim: Int,
    ): Matrix? {
        val matrix = Matrix()
        var transformed = false

        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> {
                matrix.postScale(-1f, 1f)
                transformed = true
            }
            ExifInterface.ORIENTATION_ROTATE_180 -> {
                matrix.postRotate(180f)
                transformed = true
            }
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
                matrix.postRotate(180f)
                matrix.postScale(-1f, 1f)
                transformed = true
            }
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
                transformed = true
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> {
                matrix.postRotate(90f)
                transformed = true
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(-90f)
                matrix.postScale(-1f, 1f)
                transformed = true
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> {
                matrix.postRotate(-90f)
                transformed = true
            }
        }

        val longest = maxOf(width, height)
        if (longest > maxDim) {
            val scale = maxDim.toFloat() / longest.toFloat()
            matrix.postScale(scale, scale)
            transformed = true
        }

        return if (transformed) matrix else null
    }

    private fun compressToJpeg(bitmap: Bitmap, maxBytes: Int): ByteArray {
        val output = ByteArrayOutputStream()
        if (!bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY_PRIMARY, output)) {
            throw IOException("Could not compress image to JPEG.")
        }
        if (output.size() <= maxBytes) {
            return output.toByteArray()
        }

        output.reset()
        if (!bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY_FALLBACK, output)) {
            throw IOException("Could not compress image to JPEG.")
        }
        if (output.size() > maxBytes) {
            throw IllegalArgumentException("Image exceeds the 4 MB limit after compression.")
        }
        return output.toByteArray()
    }

    companion object {
        const val TEMP_DIR_NAME = "scan_tmp"
        const val MAX_PDF_BYTES = 10 * 1024 * 1024
        const val MAX_IMAGE_BYTES = 4 * 1024 * 1024
        const val MAX_IMAGE_DIMENSION = 2048

        private const val MIME_PDF = "application/pdf"
        private const val MIME_JPEG = "image/jpeg"
        private const val MIME_OCTET_STREAM = "application/octet-stream"
        private const val JPEG_QUALITY_PRIMARY = 82
        private const val JPEG_QUALITY_FALLBACK = 70
        private const val STREAM_BUFFER_BYTES = 8 * 1024
        private val PDF_MAGIC = byteArrayOf(
            '%'.code.toByte(),
            'P'.code.toByte(),
            'D'.code.toByte(),
            'F'.code.toByte(),
            '-'.code.toByte(),
        )

        fun cleanupTempFiles(tempDir: File) {
            if (!tempDir.exists() || !tempDir.isDirectory) return
            val rootPath = runCatching { tempDir.canonicalFile.toPath() }.getOrNull() ?: return
            val children = tempDir.listFiles() ?: return
            for (child in children) {
                runCatching {
                    val childPath = child.canonicalFile.toPath()
                    if (childPath != rootPath && childPath.startsWith(rootPath)) {
                        if (child.isDirectory) {
                            child.deleteRecursively()
                        } else {
                            child.delete()
                        }
                    }
                }
            }
        }

        internal fun createCaptureFileIn(tempDir: File): File {
            if (!tempDir.exists() && !tempDir.mkdirs() && !tempDir.isDirectory) {
                throw IOException("Could not create temporary scan directory.")
            }
            val fileName = "bill_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}.jpg"
            return File(tempDir, fileName)
        }

        internal fun deleteTempFileIn(tempDir: File, file: File?) {
            if (file == null) return
            runCatching {
                val rootPath = tempDir.canonicalFile.toPath()
                val targetPath = file.canonicalFile.toPath()
                if (targetPath != rootPath && targetPath.startsWith(rootPath) && file.exists()) {
                    file.delete()
                }
            }
        }

        internal fun isPdfHeader(bytes: ByteArray): Boolean {
            if (bytes.size < PDF_MAGIC.size) return false
            for (i in PDF_MAGIC.indices) {
                if (bytes[i] != PDF_MAGIC[i]) return false
            }
            return true
        }

        internal fun computeInSampleSize(width: Int, height: Int, maxDim: Int): Int {
            if (width <= 0 || height <= 0 || maxDim <= 0) return 1
            val longest = maxOf(width, height).toLong()
            val threshold = maxDim.toLong() * 2L
            var inSampleSize = 1
            while (longest / inSampleSize >= threshold) {
                inSampleSize *= 2
            }
            return inSampleSize
        }

        internal fun readPdfWithLimit(
            input: InputStream,
            maxBytes: Int = MAX_PDF_BYTES,
            invalidHeaderMessage: String = "Selected file is not a valid PDF.",
        ): ByteArray {
            val header = ByteArray(PDF_MAGIC.size)
            var headerRead = 0
            while (headerRead < header.size) {
                val read = input.read(header, headerRead, header.size - headerRead)
                if (read < 0) break
                headerRead += read
            }
            if (headerRead < PDF_MAGIC.size || !isPdfHeader(header)) {
                throw IllegalArgumentException(invalidHeaderMessage)
            }
            if (headerRead > maxBytes) {
                throw IllegalArgumentException(pdfLimitMessage(maxBytes))
            }

            val output = ByteArrayOutputStream()
            output.write(header, 0, headerRead)
            val buffer = ByteArray(STREAM_BUFFER_BYTES)
            var total = headerRead
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > maxBytes) {
                    throw IllegalArgumentException(pdfLimitMessage(maxBytes))
                }
                output.write(buffer, 0, read)
            }
            return output.toByteArray()
        }

        private fun pdfLimitMessage(maxBytes: Int): String =
            if (maxBytes >= 1024 * 1024 && maxBytes % (1024 * 1024) == 0) {
                "PDF exceeds the ${maxBytes / (1024 * 1024)} MB limit."
            } else {
                "PDF exceeds the $maxBytes-byte limit."
            }
    }
}

package com.example.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

data class UploadedAttachment(
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val extractedText: String? = null,
    val bitmaps: List<Bitmap> = emptyList(),
    val isImage: Boolean = false
)

object FileAttachmentHelper {
    private const val MAX_FILE_BYTES = 15L * 1024L * 1024L // 15 MB safety limit
    private const val MAX_EXTRACTED_CHARS = 36_000

    private val ALLOWED_TEXT_EXTENSIONS = setOf(
        "txt", "md", "csv", "json", "kt", "kts", "java", "py", "js", "jsx",
        "ts", "tsx", "html", "css", "xml", "sql", "yaml", "yml", "sh", "c", "cpp", "h"
    )

    suspend fun loadFromUri(context: Context, uri: Uri): Result<UploadedAttachment> =
        withContext(Dispatchers.IO) {
            try {
                val resolver = context.contentResolver
                val mimeType = resolver.getType(uri).orEmpty().lowercase()
                val (fileName, fileSize) = queryFileMeta(context, uri)
                val ext = fileName.substringAfterLast('.', "").lowercase()

                if (fileSize > MAX_FILE_BYTES) {
                    return@withContext Result.failure(
                        IllegalArgumentException("File exceeds 15 MB limit (${fileSize / (1024 * 1024)} MB).")
                    )
                }

                when {
                    mimeType.startsWith("image/") || ext in setOf("png", "jpg", "jpeg", "webp") -> {
                        val bmp = decodeScaledBitmap(context, uri, maxDim = 1600)
                            ?: return@withContext Result.failure(IllegalArgumentException("Could not decode image."))
                        Result.success(
                            UploadedAttachment(
                                fileName = fileName,
                                mimeType = mimeType.ifBlank { "image/jpeg" },
                                sizeBytes = fileSize,
                                bitmaps = listOf(bmp),
                                isImage = true
                            )
                        )
                    }
                    mimeType == "application/pdf" || ext == "pdf" -> {
                        val pfd = resolver.openFileDescriptor(uri, "r")
                            ?: return@withContext Result.failure(IllegalArgumentException("Cannot open PDF."))
                        val renderedPages = mutableListOf<Bitmap>()
                        pfd.use { descriptor ->
                            PdfRenderer(descriptor).use { renderer ->
                                val pageLimit = minOf(renderer.pageCount, 3)
                                for (i in 0 until pageLimit) {
                                    renderer.openPage(i).use { page ->
                                        val scale = minOf(1200f / page.width.coerceAtLeast(1), 2f)
                                        val w = (page.width * scale).toInt().coerceAtLeast(1)
                                        val h = (page.height * scale).toInt().coerceAtLeast(1)
                                        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                                        Canvas(bitmap).drawColor(Color.WHITE)
                                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                        renderedPages.add(bitmap)
                                    }
                                }
                                Result.success(
                                    UploadedAttachment(
                                        fileName = fileName,
                                        mimeType = "application/pdf",
                                        sizeBytes = fileSize,
                                        extractedText = "Attached PDF document '$fileName' (${renderer.pageCount} total pages; first $pageLimit pages rendered for analysis).",
                                        bitmaps = renderedPages,
                                        isImage = false
                                    )
                                )
                            }
                        }
                    }
                    ext == "docx" || mimeType == "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> {
                        val bytes = resolver.openInputStream(uri)?.use { it.readBytes() }
                            ?: return@withContext Result.failure(IllegalArgumentException("Cannot read DOCX file."))
                        if (bytes.size > MAX_FILE_BYTES) {
                            return@withContext Result.failure(IllegalArgumentException("DOCX file exceeds 15 MB limit."))
                        }
                        val text = extractDocxText(bytes).take(MAX_EXTRACTED_CHARS)
                        if (text.isBlank()) {
                            return@withContext Result.failure(IllegalArgumentException("No readable text found in DOCX."))
                        }
                        Result.success(
                            UploadedAttachment(
                                fileName = fileName,
                                mimeType = "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                                sizeBytes = bytes.size.toLong(),
                                extractedText = text,
                                isImage = false
                            )
                        )
                    }
                    mimeType.startsWith("text/") || ext in ALLOWED_TEXT_EXTENSIONS -> {
                        val bytes = resolver.openInputStream(uri)?.use { it.readBytes() }
                            ?: return@withContext Result.failure(IllegalArgumentException("Cannot read text/code file."))
                        if (bytes.size > MAX_FILE_BYTES) {
                            return@withContext Result.failure(IllegalArgumentException("File exceeds 15 MB limit."))
                        }
                        val content = String(bytes, Charsets.UTF_8).take(MAX_EXTRACTED_CHARS)
                        Result.success(
                            UploadedAttachment(
                                fileName = fileName,
                                mimeType = mimeType.ifBlank { "text/plain" },
                                sizeBytes = bytes.size.toLong(),
                                extractedText = content,
                                isImage = false
                            )
                        )
                    }
                    else -> {
                        Result.failure(
                            IllegalArgumentException(
                                "Unsupported file type ($fileName). Supported: PDF, TXT, DOCX, Images, and Code files."
                            )
                        )
                    }
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    private fun queryFileMeta(context: Context, uri: Uri): Pair<String, Long> {
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "attachment"
        var size = 0L
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (cursor.moveToFirst()) {
                if (nameIdx >= 0) name = cursor.getString(nameIdx) ?: name
                if (sizeIdx >= 0) size = cursor.getLong(sizeIdx)
            }
        }
        return name to size
    }

    private fun decodeScaledBitmap(context: Context, uri: Uri, maxDim: Int): Bitmap? {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, boundsOpts)
        }
        var inSampleSize = 1
        val maxSide = maxOf(boundsOpts.outWidth, boundsOpts.outHeight)
        while (maxSide / inSampleSize > maxDim) {
            inSampleSize *= 2
        }
        val opts = BitmapFactory.Options().apply { this.inSampleSize = inSampleSize }
        return context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, opts)
        }
    }

    private fun extractDocxText(zipBytes: ByteArray): String {
        val sb = StringBuilder()
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (entry.name == "word/document.xml") {
                    val xmlBytes = zis.readBytes()
                    val parser = Xml.newPullParser()
                    parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")
                    var eventType = parser.eventType
                    while (eventType != XmlPullParser.END_DOCUMENT) {
                        when (eventType) {
                            XmlPullParser.TEXT -> sb.append(parser.text)
                            XmlPullParser.END_TAG -> if (parser.name == "p") sb.append("\n")
                        }
                        eventType = parser.next()
                    }
                    break
                }
                entry = zis.nextEntry
            }
        }
        return sb.toString().trim()
    }
}

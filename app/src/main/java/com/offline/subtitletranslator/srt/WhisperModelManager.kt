package com.offline.subtitletranslator.srt

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class WhisperModelPreset(
    val fileName: String,
    val titleAr: String,
    val approxSizeLabel: String,
    val minExpectedBytes: Long
) {
    val downloadUrl: String
        get() = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/$fileName"
}

data class InstalledWhisperModel(
    val fileName: String,
    val absolutePath: String,
    val sizeBytes: Long
)

sealed class WhisperDownloadState {
    data object Idle : WhisperDownloadState()
    data class Downloading(
        val fileName: String,
        val progress: Float,
        val downloadedMb: Float,
        val totalMb: Float
    ) : WhisperDownloadState()

    data class Importing(val fileName: String) : WhisperDownloadState()
    data class Error(val message: String) : WhisperDownloadState()
}

class WhisperModelManager(private val context: Context) {

    companion object {
        private const val MODELS_DIR_NAME = "whisper_models"
        private const val MIN_CUSTOM_MODEL_BYTES = 10L * 1024L * 1024L // 10 MB sanity guard

        val PRESETS = listOf(
            WhisperModelPreset(
                fileName = "ggml-tiny-q5_1.bin",
                titleAr = "فائق الخفة (للتجربة)",
                approxSizeLabel = "~32 MB",
                minExpectedBytes = 25L * 1024L * 1024L
            ),
            WhisperModelPreset(
                fileName = "ggml-base-q5_1.bin",
                titleAr = "خفيف / سريع (موصى به)",
                approxSizeLabel = "~60 MB",
                minExpectedBytes = 48L * 1024L * 1024L
            ),
            WhisperModelPreset(
                fileName = "ggml-small-q5_1.bin",
                titleAr = "أدق / أبطأ",
                approxSizeLabel = "~181 MB",
                minExpectedBytes = 150L * 1024L * 1024L
            )
        )
    }

    private val modelsDir = File(context.filesDir, MODELS_DIR_NAME)

    fun listInstalledModels(): List<InstalledWhisperModel> {
        if (!modelsDir.exists()) return emptyList()
        return modelsDir.listFiles { f -> f.isFile && f.name.endsWith(".bin", ignoreCase = true) && !f.name.endsWith(".part") }
            ?.sortedBy { it.name }
            ?.map {
                InstalledWhisperModel(
                    fileName = it.name,
                    absolutePath = it.absolutePath,
                    sizeBytes = it.length()
                )
            }
            .orEmpty()
    }

    fun getModelFile(fileName: String?): File? {
        if (fileName.isNullOrBlank()) return null
        val file = File(modelsDir, fileName)
        return if (file.exists() && file.length() > MIN_CUSTOM_MODEL_BYTES) file else null
    }

    fun deleteModel(fileName: String): Boolean {
        val file = File(modelsDir, fileName)
        return file.exists() && file.delete()
    }

    suspend fun importModelFromUri(
        uri: Uri,
        onState: (WhisperDownloadState) -> Unit
    ): Result<InstalledWhisperModel> = withContext(Dispatchers.IO) {
        var displayName = "custom-whisper-model.bin"
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && !cursor.isNull(idx)) {
                    displayName = cursor.getString(idx)
                }
            }
        }
        val safeName = displayName
            .replace(Regex("""[^a-zA-Z0-9._-]"""), "_")
            .let { if (it.endsWith(".bin", ignoreCase = true)) it else "$it.bin" }

        modelsDir.mkdirs()
        val tempFile = File(modelsDir, "$safeName.part")
        val finalFile = File(modelsDir, safeName)

        try {
            onState(WhisperDownloadState.Importing(safeName))
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempFile).use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buf)
                        if (read == -1) break
                        output.write(buf, 0, read)
                    }
                    output.flush()
                }
            } ?: throw IllegalStateException("تعذر قراءة الملف المحدد.")

            if (tempFile.length() < MIN_CUSTOM_MODEL_BYTES) {
                tempFile.delete()
                throw IllegalStateException("الملف صغير جداً ولا يبدو كنموذج Whisper (.bin) صالح.")
            }

            if (!hasValidGgmlHeader(tempFile)) {
                tempFile.delete()
                throw IllegalStateException("ترويسة الملف غير مطابقة لصيغة GGML الخاصة بـ whisper.cpp.")
            }

            if (finalFile.exists()) finalFile.delete()
            if (!tempFile.renameTo(finalFile)) {
                tempFile.copyTo(finalFile, overwrite = true)
                tempFile.delete()
            }

            onState(WhisperDownloadState.Idle)
            Result.success(InstalledWhisperModel(finalFile.name, finalFile.absolutePath, finalFile.length()))
        } catch (e: CancellationException) {
            tempFile.delete()
            onState(WhisperDownloadState.Idle)
            throw e
        } catch (e: Exception) {
            tempFile.delete()
            val msg = e.localizedMessage ?: "فشل استيراد ملف الموديل."
            onState(WhisperDownloadState.Error(msg))
            Result.failure(e)
        }
    }

    suspend fun downloadPreset(
        preset: WhisperModelPreset,
        onState: (WhisperDownloadState) -> Unit
    ): Result<InstalledWhisperModel> = withContext(Dispatchers.IO) {
        modelsDir.mkdirs()
        val tempFile = File(modelsDir, "${preset.fileName}.part")
        val finalFile = File(modelsDir, preset.fileName)
        var connection: HttpURLConnection? = null

        try {
            if (tempFile.exists()) tempFile.delete()
            var currentUrl = preset.downloadUrl
            var redirects = 0

            while (redirects < 6) {
                currentCoroutineContext().ensureActive()
                val url = URL(currentUrl)
                connection = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 25_000
                    readTimeout = 30_000
                    instanceFollowRedirects = false
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", "OfflineSubtitleTranslator/1.3")
                }
                connection.connect()

                val code = connection.responseCode
                if (code in listOf(301, 302, 303, 307, 308)) {
                    val location = connection.getHeaderField("Location")
                        ?: throw IllegalStateException("تعذر تتبع رابط التحميل من الخادم.")
                    connection.disconnect()
                    connection = null
                    currentUrl = URL(url, location).toString()
                    redirects++
                    continue
                }
                if (code != HttpURLConnection.HTTP_OK) {
                    throw IllegalStateException("فشل التحميل (رمز الاستجابة: $code).")
                }

                val totalBytes = connection.contentLengthLong
                var downloaded = 0L
                var lastReportMs = 0L

                BufferedInputStream(connection.inputStream, 32 * 1024).use { input ->
                    FileOutputStream(tempFile).use { output ->
                        val buf = ByteArray(32 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buf)
                            if (read == -1) break
                            output.write(buf, 0, read)
                            downloaded += read

                            val now = System.currentTimeMillis()
                            if (now - lastReportMs >= 120L || (totalBytes > 0 && downloaded == totalBytes)) {
                                lastReportMs = now
                                val totalMb = if (totalBytes > 0) totalBytes / (1024f * 1024f) else 60f
                                val dlMb = downloaded / (1024f * 1024f)
                                val prog = if (totalBytes > 0) (downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
                                onState(WhisperDownloadState.Downloading(preset.fileName, prog, dlMb, totalMb))
                            }
                        }
                        output.flush()
                    }
                }
                break
            }

            if (tempFile.length() < preset.minExpectedBytes || !hasValidGgmlHeader(tempFile)) {
                tempFile.delete()
                throw IllegalStateException("الملف المحمّل غير مكتمل أو تالف. يرجى إعادة المحاولة أو استيراده يدوياً.")
            }

            if (finalFile.exists()) finalFile.delete()
            if (!tempFile.renameTo(finalFile)) {
                tempFile.copyTo(finalFile, overwrite = true)
                tempFile.delete()
            }

            onState(WhisperDownloadState.Idle)
            Result.success(InstalledWhisperModel(finalFile.name, finalFile.absolutePath, finalFile.length()))
        } catch (e: CancellationException) {
            tempFile.delete()
            onState(WhisperDownloadState.Idle)
            throw e
        } catch (e: Exception) {
            tempFile.delete()
            val msg = "فشل تحميل الموديل: ${e.localizedMessage ?: "تحقق من الإنترنت"}"
            onState(WhisperDownloadState.Error(msg))
            Result.failure(e)
        } finally {
            connection?.disconnect()
        }
    }

    private fun hasValidGgmlHeader(file: File): Boolean {
        return runCatching {
            FileInputStream(file).use { fis ->
                val magic = ByteArray(4)
                if (fis.read(magic) < 4) return false
                // Official whisper.cpp GGML models use little-endian magic 0x67676d6c ("lmgg"),
                // while older/alternate variants may use "ggml" or "ggjt" or "ggmf"
                val ascii = String(magic, Charsets.US_ASCII)
                val reversed = ascii.reversed()
                ascii in setOf("lmgg", "ggml", "ggjt", "ggmf", "GGUF") ||
                    reversed in setOf("lmgg", "ggml", "ggjt", "ggmf", "GGUF")
            }
        }.getOrDefault(false)
    }
}

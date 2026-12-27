package com.offline.subtitletranslator.ml

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

sealed class ModelDownloadState {
    data object NotDownloaded : ModelDownloadState()
    data class Downloading(
        val progress: Float,
        val downloadedMb: Float,
        val totalMb: Float
    ) : ModelDownloadState()

    data class Extracting(val fileName: String) : ModelDownloadState()
    data class Ready(val modelDirPath: String) : ModelDownloadState()
    data class Error(val message: String) : ModelDownloadState()
}

class VoskModelManager(private val context: Context) {

    companion object {
        const val MODEL_NAME = "vosk-model-small-en-us-0.15"
        const val MODEL_URL = "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip"
        private const val MIN_VALID_ZIP_BYTES = 35_000_000L
        private const val READY_MARKER = ".model_ready"
    }

    private val modelsRootDir = File(context.filesDir, "vosk_models")
    private val modelDir = File(modelsRootDir, MODEL_NAME)
    private val tempZipFile = File(modelsRootDir, "$MODEL_NAME.zip.part")
    private val readyMarkerFile = File(modelDir, READY_MARKER)

    fun isModelReady(): Boolean {
        return readyMarkerFile.exists() && validateModelStructure(modelDir)
    }

    fun getModelPath(): String? {
        return if (isModelReady()) modelDir.absolutePath else null
    }

    suspend fun downloadAndInstall(
        onStateChanged: (ModelDownloadState) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        if (isModelReady()) {
            onStateChanged(ModelDownloadState.Ready(modelDir.absolutePath))
            return@withContext Result.success(modelDir.absolutePath)
        }

        try {
            modelsRootDir.mkdirs()
            if (tempZipFile.exists()) tempZipFile.delete()
            if (modelDir.exists()) modelDir.deleteRecursively()

            val expectedSize = downloadZipWithRedirects(MODEL_URL, tempZipFile) { downloaded, total ->
                val totalMb = if (total > 0) total / (1024f * 1024f) else 40f
                val downloadedMb = downloaded / (1024f * 1024f)
                val progress = if (total > 0) (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                onStateChanged(ModelDownloadState.Downloading(progress, downloadedMb, totalMb))
            }

            // Integrity check on downloaded archive size
            val actualSize = tempZipFile.length()
            if (actualSize < MIN_VALID_ZIP_BYTES || (expectedSize > 0 && actualSize != expectedSize)) {
                tempZipFile.delete()
                val msg = "الملف المحمّل غير مكتمل أو تالف (${actualSize / (1024 * 1024)} MB). يرجى إعادة المحاولة."
                onStateChanged(ModelDownloadState.Error(msg))
                return@withContext Result.failure(IllegalStateException(msg))
            }

            onStateChanged(ModelDownloadState.Extracting("جارٍ فك ضغط النموذج الصوتي..."))
            extractZipSafely(tempZipFile, modelsRootDir) { entryName ->
                onStateChanged(ModelDownloadState.Extracting(entryName))
            }

            tempZipFile.delete()

            if (!validateModelStructure(modelDir)) {
                modelDir.deleteRecursively()
                val msg = "بنية نموذج Vosk غير صالحة بعد فك الضغط."
                onStateChanged(ModelDownloadState.Error(msg))
                return@withContext Result.failure(IllegalStateException(msg))
            }

            readyMarkerFile.writeText("ok:$MODEL_NAME:$actualSize")
            onStateChanged(ModelDownloadState.Ready(modelDir.absolutePath))
            Result.success(modelDir.absolutePath)
        } catch (e: Exception) {
            tempZipFile.delete()
            val msg = "فشل تحميل نموذج الصوت: ${e.localizedMessage ?: "خطأ في الاتصال"}"
            onStateChanged(ModelDownloadState.Error(msg))
            Result.failure(e)
        }
    }

    private fun downloadZipWithRedirects(
        startUrl: String,
        targetFile: File,
        onProgress: (downloaded: Long, total: Long) -> Unit
    ): Long {
        var currentUrl = startUrl
        var redirects = 0
        var connection: HttpURLConnection? = null

        try {
            while (redirects < 5) {
                val url = URL(currentUrl)
                connection = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 20_000
                    readTimeout = 30_000
                    instanceFollowRedirects = false
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", "OfflineSubtitleTranslator/1.0")
                }
                connection.connect()

                val code = connection.responseCode
                if (code in listOf(
                        HttpURLConnection.HTTP_MOVED_PERM,
                        HttpURLConnection.HTTP_MOVED_TEMP,
                        HttpURLConnection.HTTP_SEE_OTHER,
                        307,
                        308
                    )
                ) {
                    val location = connection.getHeaderField("Location")
                        ?: throw IllegalStateException("رابط إعادة التوجيه غير موجود")
                    connection.disconnect()
                    currentUrl = URL(url, location).toString()
                    redirects++
                    continue
                }

                if (code != HttpURLConnection.HTTP_OK) {
                    throw IllegalStateException("رمز استجابة الخادم: $code")
                }

                val totalBytes = connection.contentLengthLong
                var downloadedBytes = 0L
                var lastReportTime = 0L

                BufferedInputStream(connection.inputStream, 16 * 1024).use { input ->
                    FileOutputStream(targetFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val count = input.read(buffer)
                            if (count == -1) break
                            output.write(buffer, 0, count)
                            downloadedBytes += count

                            val now = System.currentTimeMillis()
                            if (now - lastReportTime >= 120L || (totalBytes > 0 && downloadedBytes == totalBytes)) {
                                lastReportTime = now
                                onProgress(downloadedBytes, totalBytes)
                            }
                        }
                        output.flush()
                    }
                }
                return totalBytes
            }
            throw IllegalStateException("تجاوز الحد الأقصى لإعادة التوجيه")
        } finally {
            connection?.disconnect()
        }
    }

    private fun extractZipSafely(
        zipFile: File,
        destinationDir: File,
        onEntry: (String) -> Unit
    ) {
        val canonicalDestPath = destinationDir.canonicalPath + File.separator
        ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { zis ->
            val buffer = ByteArray(16 * 1024)
            var entry = zis.nextEntry
            var lastReport = 0L
            while (entry != null) {
                val outFile = File(destinationDir, entry.name)
                // Protect against Zip-Slip path traversal
                if (!outFile.canonicalPath.startsWith(canonicalDestPath)) {
                    throw SecurityException("مسار غير آمن داخل الملف المضغوط: ${entry.name}")
                }
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    FileOutputStream(outFile).use { fos ->
                        while (true) {
                            val read = zis.read(buffer)
                            if (read == -1) break
                            fos.write(buffer, 0, read)
                        }
                        fos.flush()
                    }
                }
                val now = System.currentTimeMillis()
                if (now - lastReport > 180L) {
                    lastReport = now
                    onEntry(entry.name.substringAfterLast('/'))
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
    }

    private fun validateModelStructure(dir: File): Boolean {
        if (!dir.exists() || !dir.isDirectory) return false
        val amFinal = File(dir, "am/final.mdl")
        val mfccConf = File(dir, "conf/mfcc.conf")
        val graphDir = File(dir, "graph")
        val ivectorDir = File(dir, "ivector")
        return amFinal.exists() && amFinal.length() > 0 &&
            mfccConf.exists() &&
            graphDir.exists() && graphDir.isDirectory &&
            ivectorDir.exists() && ivectorDir.isDirectory
    }
}

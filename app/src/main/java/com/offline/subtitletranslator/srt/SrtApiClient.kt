package com.offline.subtitletranslator.srt

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.util.UUID
import kotlin.math.roundToLong

class SrtApiException(
    val httpCode: Int?,
    message: String,
    val retryable: Boolean = false
) : Exception(message)

object SrtApiClient {

    private const val GEMINI_BASE_URL = "https://generativelanguage.googleapis.com"
    private const val GEMINI_INLINE_MAX_BYTES = 12 * 1024 * 1024L
    private const val TRANSLATION_BATCH_SIZE = 25
    private const val MAX_RETRIES = 3

    private val NUMBERED_LINE_REGEX = Regex("""^\[?(\d+)\]?[\s:.\-]+(.+)$""")

    suspend fun fetchOpenAiModels(baseUrl: String, apiKey: String): List<String> =
        withContext(Dispatchers.IO) {
            val cleanBase = normalizeBaseUrl(baseUrl)
            val url = "$cleanBase/models"
            val body = executeWithRetry {
                val conn = openConnection(url, "GET", timeoutMs = 20_000)
                conn.setRequestProperty("Authorization", "Bearer ${apiKey.trim()}")
                readResponse(conn)
            }
            val json = JSONObject(body)
            val data = json.optJSONArray("data") ?: JSONArray()
            val models = ArrayList<String>(data.length())
            for (i in 0 until data.length()) {
                val id = data.optJSONObject(i)?.optString("id").orEmpty().trim()
                if (id.isNotEmpty()) models.add(id)
            }
            models.sorted()
        }

    suspend fun fetchGeminiModels(apiKey: String): List<String> =
        withContext(Dispatchers.IO) {
            val url = "$GEMINI_BASE_URL/v1beta/models"
            val body = executeWithRetry {
                val conn = openConnection(url, "GET", timeoutMs = 20_000)
                conn.setRequestProperty("x-goog-api-key", apiKey.trim())
                readResponse(conn)
            }
            val json = JSONObject(body)
            val modelsArr = json.optJSONArray("models") ?: JSONArray()
            val models = ArrayList<String>()
            for (i in 0 until modelsArr.length()) {
                val obj = modelsArr.optJSONObject(i) ?: continue
                val methods = obj.optJSONArray("supportedGenerationMethods")
                var supportsGenerate = false
                if (methods != null) {
                    for (m in 0 until methods.length()) {
                        if (methods.optString(m) == "generateContent") {
                            supportsGenerate = true
                            break
                        }
                    }
                }
                if (supportsGenerate) {
                    val name = obj.optString("name").removePrefix("models/").trim()
                    if (name.isNotEmpty()) models.add(name)
                }
            }
            models.sorted()
        }

    suspend fun transcribeOpenAiChunk(
        baseUrl: String,
        apiKey: String,
        model: String,
        audioFile: File,
        languageCode: String?
    ): List<SrtCue> = withContext(Dispatchers.IO) {
        val cleanBase = normalizeBaseUrl(baseUrl)
        val url = "$cleanBase/audio/transcriptions"

        val body = executeWithRetry {
            val boundary = "----SubtitleBoundary${UUID.randomUUID().toString().replace("-", "")}"
            val conn = openConnection(url, "POST", timeoutMs = 120_000).apply {
                doOutput = true
                setChunkedStreamingMode(16 * 1024)
                setRequestProperty("Authorization", "Bearer ${apiKey.trim()}")
                setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            }

            DataOutputStream(conn.outputStream).use { out ->
                fun writeFormField(name: String, value: String) {
                    out.writeBytes("--$boundary\r\n")
                    out.writeBytes("Content-Disposition: form-data; name=\"$name\"\r\n\r\n")
                    out.write(value.toByteArray(Charsets.UTF_8))
                    out.writeBytes("\r\n")
                }

                writeFormField("model", model.trim())
                writeFormField("response_format", "verbose_json")
                if (!languageCode.isNullOrBlank()) {
                    writeFormField("language", languageCode.trim())
                }

                out.writeBytes("--$boundary\r\n")
                out.writeBytes(
                    "Content-Disposition: form-data; name=\"file\"; filename=\"${audioFile.name}\"\r\n"
                )
                out.writeBytes("Content-Type: audio/mp4\r\n\r\n")
                BufferedInputStream(FileInputStream(audioFile)).use { fis ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val read = fis.read(buf)
                        if (read == -1) break
                        out.write(buf, 0, read)
                    }
                }
                out.writeBytes("\r\n--$boundary--\r\n")
                out.flush()
            }
            readResponse(conn)
        }

        // Parse verbose_json segments first; fallback to SRT text if server returns SRT
        val trimmed = body.trim()
        if (trimmed.startsWith("{")) {
            val json = JSONObject(trimmed)
            val segments = json.optJSONArray("segments")
            if (segments != null && segments.length() > 0) {
                val cues = ArrayList<SrtCue>(segments.length())
                for (i in 0 until segments.length()) {
                    val seg = segments.optJSONObject(i) ?: continue
                    val startMs = (seg.optDouble("start", 0.0) * 1000.0).roundToLong().coerceAtLeast(0L)
                    val endMs = (seg.optDouble("end", 0.0) * 1000.0).roundToLong()
                        .coerceAtLeast(startMs + 250L)
                    val text = seg.optString("text", "").trim()
                    if (text.isNotEmpty()) {
                        cues.add(SrtCue(index = cues.size + 1, startMs = startMs, endMs = endMs, text = text))
                    }
                }
                return@withContext cues
            }
            val plainText = json.optString("text", "").trim()
            if (plainText.isNotEmpty()) {
                return@withContext listOf(SrtCue(1, 0L, 4_000L, plainText))
            }
            return@withContext emptyList()
        } else {
            return@withContext SrtParserAndStitcher.parseSrt(trimmed)
        }
    }

    /**
     * Translates source-language cues into natural Arabic-only subtitles in numbered batches.
     * Automatically splits any batch in half and retries if numbering breaks or a line is dropped.
     */
    suspend fun translateCuesOpenAi(
        baseUrl: String,
        apiKey: String,
        model: String,
        cues: List<SrtCue>,
        sourceLanguageLabel: String
    ): List<SrtCue> = withContext(Dispatchers.IO) {
        if (cues.isEmpty()) return@withContext emptyList()
        val cleanBase = normalizeBaseUrl(baseUrl)
        val out = ArrayList<SrtCue>(cues.size)
        for (batch in cues.chunked(TRANSLATION_BATCH_SIZE)) {
            val translatedTexts = translateBatchRecursive(
                baseUrl = cleanBase,
                apiKey = apiKey,
                model = model,
                texts = batch.map { it.text },
                sourceLanguageLabel = sourceLanguageLabel
            )
            batch.forEachIndexed { idx, cue ->
                val arText = SrtParserAndStitcher.formatCueLines(translatedTexts[idx])
                if (arText.isNotEmpty()) {
                    out.add(cue.copy(text = arText))
                }
            }
        }
        out
    }

    private suspend fun translateBatchRecursive(
        baseUrl: String,
        apiKey: String,
        model: String,
        texts: List<String>,
        sourceLanguageLabel: String
    ): List<String> {
        if (texts.isEmpty()) return emptyList()
        val numberedInput = texts.mapIndexed { i, t -> "[${i + 1}] ${t.replace('\n', ' ').trim()}" }
            .joinToString("\n")

        val systemPrompt = """
            أنت مترجم أفلام محترف من ($sourceLanguageLabel) إلى اللغة العربية الفصحى السلسة والطبيعية المناسبة للترجمة السينمائية.
            القواعد الصارمة:
            1. ترجم كل سطر مرقم إلى العربية فقط بدون كتابة النص الأصلي أو أي شرح أو مقدمة.
            2. حافظ حرفياً على نفس الترقيم ونفس عدد الأسطر بصيغة: [1] الترجمة العربية
            3. لا تدمج سطرين معاً ولا تحذف أي رقم.
        """.trimIndent()

        val payload = JSONObject().apply {
            put("model", model.trim())
            put("temperature", 0.2)
            put(
                "messages",
                JSONArray().apply {
                    put(JSONObject().put("role", "system").put("content", systemPrompt))
                    put(JSONObject().put("role", "user").put("content", numberedInput))
                }
            )
        }

        val url = "$baseUrl/chat/completions"
        val body = executeWithRetry {
            val conn = openConnection(url, "POST", timeoutMs = 90_000).apply {
                doOutput = true
                setRequestProperty("Authorization", "Bearer ${apiKey.trim()}")
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            }
            conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            readResponse(conn)
        }

        val content = JSONObject(body)
            .optJSONArray("choices")
            ?.optJSONObject(0)
            ?.optJSONObject("message")
            ?.optString("content")
            .orEmpty()
            .trim()

        val parsedMap = parseNumberedLines(content)
        if (parsedMap.size == texts.size && (1..texts.size).all { !parsedMap[it].isNullOrBlank() }) {
            return (1..texts.size).map { parsedMap[it]!!.trim() }
        }

        // Single-line fallback
        if (texts.size == 1) {
            val cleaned = content
                .replace(Regex("""^\[\d+\]\s*"""), "")
                .replace("```", "")
                .trim()
            return listOf(cleaned.ifEmpty { texts.first() })
        }

        // Automatic binary split retry if numbering broke or a line was dropped
        val mid = texts.size / 2
        val left = translateBatchRecursive(baseUrl, apiKey, model, texts.subList(0, mid), sourceLanguageLabel)
        val right = translateBatchRecursive(baseUrl, apiKey, model, texts.subList(mid, texts.size), sourceLanguageLabel)
        return left + right
    }

    private fun parseNumberedLines(content: String): Map<Int, String> {
        val map = LinkedHashMap<Int, String>()
        var currentIndex: Int? = null
        val cleaned = content.replace("```", "").trim()
        for (rawLine in cleaned.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val match = NUMBERED_LINE_REGEX.matchEntire(line)
            if (match != null) {
                val idx = match.groupValues[1].toIntOrNull()
                val text = match.groupValues[2].trim()
                if (idx != null) {
                    currentIndex = idx
                    map[idx] = text
                    continue
                }
            }
            // Append wrapped continuation line to previous index if present
            if (currentIndex != null && map.containsKey(currentIndex)) {
                map[currentIndex] = "${map[currentIndex]} $line".trim()
            }
        }
        return map
    }

    suspend fun transcribeAndTranslateGeminiChunk(
        apiKey: String,
        model: String,
        audioFile: File,
        languageCode: String?
    ): List<SrtCue> = withContext(Dispatchers.IO) {
        val cleanModel = model.trim().removePrefix("models/")
        val langHint = if (languageCode.isNullOrBlank()) {
            "اكتشف لغة الكلام تلقائياً"
        } else {
            "لغة الكلام في المقطع هي ($languageCode)"
        }

        val prompt = """
            استمع إلى هذا المقطع الصوتي ($langHint) وأخرج ملف ترجمة بصيغة SRT باللغة العربية فقط (ترجمة طبيعية وسلسة للأفلام).
            الشروط الصارمة:
            - ابدأ التوقيت من 00:00:00,000 نسبةً لبداية هذا المقطع الصوتي.
            - استخدم الصيغة القياسية الدقيقة:
              1
              00:00:01,200 --> 00:00:04,500
              النص العربي فقط (بحد أقصى سطرين)
            - لا تكتب أي نص باللغة الأصلية.
            - لا تكتب أي مقدمة أو شرح أو تعليق أو علامات Markdown مثل ```.
            - إذا لم يوجد كلام مفهوم في المقطع، أرجع استجابة فارغة.
        """.trimIndent()

        var uploadedFileName: String? = null
        try {
            val audioPart = if (audioFile.length() <= GEMINI_INLINE_MAX_BYTES) {
                val bytes = audioFile.readBytes()
                val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                JSONObject().put(
                    "inline_data",
                    JSONObject()
                        .put("mime_type", "audio/mp4")
                        .put("data", b64)
                )
            } else {
                val uploaded = uploadGeminiFile(apiKey, audioFile)
                uploadedFileName = uploaded.first
                JSONObject().put(
                    "file_data",
                    JSONObject()
                        .put("mime_type", "audio/mp4")
                        .put("file_uri", uploaded.second)
                )
            }

            val payload = JSONObject().apply {
                put(
                    "contents",
                    JSONArray().put(
                        JSONObject().put(
                            "parts",
                            JSONArray()
                                .put(audioPart)
                                .put(JSONObject().put("text", prompt))
                        )
                    )
                )
                put(
                    "generationConfig",
                    JSONObject().put("temperature", 0.1)
                )
            }

            val url = "$GEMINI_BASE_URL/v1beta/models/$cleanModel:generateContent"
            val body = executeWithRetry {
                val conn = openConnection(url, "POST", timeoutMs = 150_000).apply {
                    doOutput = true
                    setRequestProperty("x-goog-api-key", apiKey.trim())
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                }
                conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                readResponse(conn)
            }

            val responseJson = JSONObject(body)
            val candidates = responseJson.optJSONArray("candidates")
            val textBuilder = StringBuilder()
            if (candidates != null && candidates.length() > 0) {
                val parts = candidates.optJSONObject(0)
                    ?.optJSONObject("content")
                    ?.optJSONArray("parts")
                if (parts != null) {
                    for (i in 0 until parts.length()) {
                        textBuilder.append(parts.optJSONObject(i)?.optString("text").orEmpty())
                    }
                }
            }
            val cleaned = SrtParserAndStitcher.stripMarkdownAndNoise(textBuilder.toString())
            if (cleaned.isEmpty()) return@withContext emptyList()
            SrtParserAndStitcher.parseSrt(cleaned)
        } finally {
            uploadedFileName?.let { deleteGeminiFileQuietly(apiKey, it) }
        }
    }

    private suspend fun uploadGeminiFile(apiKey: String, audioFile: File): Pair<String, String> {
        val initUrl = "$GEMINI_BASE_URL/upload/v1beta/files"
        val startConn = openConnection(initUrl, "POST", timeoutMs = 30_000).apply {
            doOutput = true
            setRequestProperty("x-goog-api-key", apiKey.trim())
            setRequestProperty("X-Goog-Upload-Protocol", "resumable")
            setRequestProperty("X-Goog-Upload-Command", "start")
            setRequestProperty("X-Goog-Upload-Header-Content-Length", audioFile.length().toString())
            setRequestProperty("X-Goog-Upload-Header-Content-Type", "audio/mp4")
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        }
        val meta = JSONObject().put("file", JSONObject().put("display_name", audioFile.name))
        startConn.outputStream.use { it.write(meta.toString().toByteArray(Charsets.UTF_8)) }
        val code = startConn.responseCode
        val uploadUrl = startConn.getHeaderField("X-Goog-Upload-URL")
        if (code !in 200..299 || uploadUrl.isNullOrBlank()) {
            val err = runCatching { startConn.errorStream?.bufferedReader()?.readText() }.getOrNull().orEmpty()
            startConn.disconnect()
            throw mapHttpError(code, err)
        }
        startConn.disconnect()

        val uploadConn = openConnection(uploadUrl, "POST", timeoutMs = 180_000).apply {
            doOutput = true
            setFixedLengthStreamingMode(audioFile.length())
            setRequestProperty("X-Goog-Upload-Offset", "0")
            setRequestProperty("X-Goog-Upload-Command", "upload, finalize")
        }
        uploadConn.outputStream.use { out ->
            BufferedInputStream(FileInputStream(audioFile)).use { fis ->
                val buf = ByteArray(32 * 1024)
                while (true) {
                    val read = fis.read(buf)
                    if (read == -1) break
                    out.write(buf, 0, read)
                }
            }
            out.flush()
        }
        val uploadResp = readResponse(uploadConn)
        val fileObj = JSONObject(uploadResp).getJSONObject("file")
        val fileName = fileObj.getString("name")
        var fileUri = fileObj.getString("uri")
        var state = fileObj.optString("state", "ACTIVE")

        var waitTries = 0
        while (state == "PROCESSING" && waitTries < 30) {
            delay(2000L)
            val statusConn = openConnection("$GEMINI_BASE_URL/v1beta/$fileName", "GET", timeoutMs = 15_000)
            statusConn.setRequestProperty("x-goog-api-key", apiKey.trim())
            val statusJson = JSONObject(readResponse(statusConn))
            state = statusJson.optString("state", "ACTIVE")
            fileUri = statusJson.optString("uri", fileUri)
            waitTries++
        }
        if (state == "FAILED") {
            throw SrtApiException(null, "فشلت معالجة ملف الصوت على خادم Gemini.")
        }
        return fileName to fileUri
    }

    private fun deleteGeminiFileQuietly(apiKey: String, fileName: String) {
        runCatching {
            val conn = openConnection("$GEMINI_BASE_URL/v1beta/$fileName", "DELETE", timeoutMs = 10_000)
            conn.setRequestProperty("x-goog-api-key", apiKey.trim())
            conn.responseCode
            conn.disconnect()
        }
    }

    private fun normalizeBaseUrl(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        if (!trimmed.startsWith("https://") && !trimmed.startsWith("http://")) {
            throw SrtApiException(null, "رابط Base URL غير صالح. يجب أن يبدأ بـ https://")
        }
        return trimmed
    }

    private fun openConnection(urlStr: String, method: String, timeoutMs: Int): HttpURLConnection {
        return (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 25_000
            readTimeout = timeoutMs
            useCaches = false
            setRequestProperty("User-Agent", "OfflineSubtitleTranslator/1.2")
        }
    }

    private fun readResponse(conn: HttpURLConnection): String {
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.let {
                BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { r -> r.readText() }
            }.orEmpty()
            if (code !in 200..299) {
                throw mapHttpError(code, body)
            }
            return body
        } finally {
            conn.disconnect()
        }
    }

    private fun mapHttpError(code: Int, rawBody: String): SrtApiException {
        val shortDetail = runCatching {
            val json = JSONObject(rawBody)
            json.optJSONObject("error")?.optString("message").orEmpty()
        }.getOrDefault("").take(140)

        return when (code) {
            401, 403 -> SrtApiException(
                httpCode = code,
                message = "مفتاح API غير صالح أو لا يملك صلاحية ($code). تأكد من نسخ المفتاح الصحيح.",
                retryable = false
            )
            404 -> SrtApiException(
                httpCode = code,
                message = "الموديل المطلوب أو الرابط غير موجود ($code). اضغط «جلب الموديلات المتاحة» واختر موديلاً مدعوماً.",
                retryable = false
            )
            429 -> SrtApiException(
                httpCode = code,
                message = "تم تجاوز الحد المسموح للطلبات (429 Rate Limit). انتظر قليلاً ثم استكمل من آخر جزء مكتمل.",
                retryable = true
            )
            in 500..599 -> SrtApiException(
                httpCode = code,
                message = "خطأ مؤقت في خادم المزوّد ($code). ${if (shortDetail.isNotEmpty()) shortDetail else "أعد المحاولة لاحقاً."}",
                retryable = true
            )
            else -> SrtApiException(
                httpCode = code,
                message = "رفض الخادم الطلب ($code)${if (shortDetail.isNotEmpty()) ": $shortDetail" else "."}",
                retryable = false
            )
        }
    }

    private suspend fun <T> executeWithRetry(block: () -> T): T {
        var attempt = 0
        var backoffMs = 1500L
        while (true) {
            try {
                return block()
            } catch (e: SrtApiException) {
                if (!e.retryable || attempt >= MAX_RETRIES) throw e
                attempt++
                delay(backoffMs)
                backoffMs *= 2
            } catch (e: SocketTimeoutException) {
                if (attempt >= MAX_RETRIES) {
                    throw SrtApiException(null, "انتهت مهلة الاتصال بالخادم. تحقق من الإنترنت ثم اضغط «استكمال».")
                }
                attempt++
                delay(backoffMs)
                backoffMs *= 2
            } catch (e: IOException) {
                if (attempt >= MAX_RETRIES) {
                    throw SrtApiException(null, "انقطع الاتصال بالإنترنت. يمكنك الاستكمال لاحقاً من آخر جزء مكتمل.")
                }
                attempt++
                delay(backoffMs)
                backoffMs *= 2
            }
        }
    }
}

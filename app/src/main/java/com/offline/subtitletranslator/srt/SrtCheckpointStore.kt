package com.offline.subtitletranslator.srt

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

data class SavedChunkResult(
    val chunkIndex: Int,
    val startMs: Long,
    val cues: List<SrtCue>
)

class SrtCheckpointStore(private val context: Context) {

    private val rootDir = File(context.filesDir, "srt_checkpoints")
    private val outputDir = File(context.filesDir, "srt_output")

    companion object {
        private const val META_FILE = "meta.json"
        private const val LATEST_SRT_NAME = "last_output.ar.srt"

        fun computeFingerprint(displayName: String, sizeBytes: Long, durationMs: Long): String {
            val raw = "$displayName|$sizeBytes|$durationMs"
            val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
            return digest.take(12).joinToString("") { "%02x".format(it) }
        }
    }

    private fun dirFor(fingerprint: String): File = File(rootDir, fingerprint)

    private fun chunkFile(fingerprint: String, index: Int): File {
        return File(dirFor(fingerprint), "chunk_%04d.json".format(index))
    }

    fun saveMeta(
        fingerprint: String,
        displayName: String,
        sizeBytes: Long,
        durationMs: Long,
        selectedTrackIndex: Int,
        languageCode: String?,
        chunkMinutes: Int,
        overlapSeconds: Int,
        totalChunks: Int
    ) {
        val dir = dirFor(fingerprint).apply { mkdirs() }
        val json = JSONObject().apply {
            put("displayName", displayName)
            put("sizeBytes", sizeBytes)
            put("durationMs", durationMs)
            put("selectedTrackIndex", selectedTrackIndex)
            put("languageCode", languageCode ?: "")
            put("chunkMinutes", chunkMinutes)
            put("overlapSeconds", overlapSeconds)
            put("totalChunks", totalChunks)
        }
        File(dir, META_FILE).writeText(json.toString(), Charsets.UTF_8)
    }

    fun saveChunkResult(fingerprint: String, chunkIndex: Int, startMs: Long, cues: List<SrtCue>) {
        val dir = dirFor(fingerprint).apply { mkdirs() }
        val arr = JSONArray()
        cues.forEach { cue ->
            arr.put(
                JSONObject().apply {
                    put("startMs", cue.startMs)
                    put("endMs", cue.endMs)
                    put("text", cue.text)
                }
            )
        }
        val json = JSONObject().apply {
            put("chunkIndex", chunkIndex)
            put("startMs", startMs)
            put("cues", arr)
        }
        val target = File(dir, "chunk_%04d.json".format(chunkIndex))
        val tmp = File(dir, "chunk_%04d.json.tmp".format(chunkIndex))
        tmp.writeText(json.toString(), Charsets.UTF_8)
        tmp.renameTo(target)
    }

    fun loadChunkResult(fingerprint: String, chunkIndex: Int): SavedChunkResult? {
        val file = chunkFile(fingerprint, chunkIndex)
        if (!file.exists()) return null
        return runCatching {
            val json = JSONObject(file.readText(Charsets.UTF_8))
            val startMs = json.getLong("startMs")
            val arr = json.getJSONArray("cues")
            val cues = ArrayList<SrtCue>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                cues.add(
                    SrtCue(
                        index = i + 1,
                        startMs = obj.getLong("startMs"),
                        endMs = obj.getLong("endMs"),
                        text = obj.getString("text")
                    )
                )
            }
            SavedChunkResult(chunkIndex = chunkIndex, startMs = startMs, cues = cues)
        }.getOrNull()
    }

    fun getResumeInfo(fingerprint: String): ResumeCheckpointInfo? {
        val dir = dirFor(fingerprint)
        val metaFile = File(dir, META_FILE)
        if (!metaFile.exists()) return null
        return runCatching {
            val meta = JSONObject(metaFile.readText(Charsets.UTF_8))
            val totalChunks = meta.optInt("totalChunks", 0)
            if (totalChunks <= 0) return null
            val completed = dir.listFiles { f ->
                f.isFile && f.name.startsWith("chunk_") && f.name.endsWith(".json")
            }?.size ?: 0
            if (completed == 0 || completed >= totalChunks) return null
            val langRaw = meta.optString("languageCode", "")
            ResumeCheckpointInfo(
                fingerprint = fingerprint,
                completedChunks = completed,
                totalChunks = totalChunks,
                selectedTrackIndex = meta.optInt("selectedTrackIndex", 0),
                languageCode = langRaw.ifEmpty { null }
            )
        }.getOrNull()
    }

    fun clearCheckpoint(fingerprint: String) {
        val dir = dirFor(fingerprint)
        if (dir.exists()) {
            dir.deleteRecursively()
        }
    }

    fun writeFinalSrt(content: String): File {
        outputDir.mkdirs()
        val outFile = File(outputDir, LATEST_SRT_NAME)
        outFile.writeText(content, Charsets.UTF_8)
        return outFile
    }

    fun getLatestOutputFile(): File? {
        val file = File(outputDir, LATEST_SRT_NAME)
        return if (file.exists() && file.length() > 0) file else null
    }
}

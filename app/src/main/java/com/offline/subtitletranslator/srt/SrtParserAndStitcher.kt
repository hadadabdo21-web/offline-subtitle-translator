package com.offline.subtitletranslator.srt

import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

object SrtParserAndStitcher {

    private val TIMESTAMP_LINE_REGEX = Regex(
        """(\d{1,2}:\d{2}:\d{2}[,.]\d{1,3}|\d{1,2}:\d{2}[,.]\d{1,3})\s*-->\s*(\d{1,2}:\d{2}:\d{2}[,.]\d{1,3}|\d{1,2}:\d{2}[,.]\d{1,3})"""
    )
    private val INDEX_ONLY_REGEX = Regex("""^\d+$""")
    private val WHITESPACE_REGEX = Regex("""\s+""")
    private val PUNCT_REGEX = Regex("""[^\p{L}\p{N}\s]""")
    private val MARKDOWN_FENCE_REGEX = Regex("""```[a-zA-Z]*""")

    fun formatTimestamp(ms: Long): String {
        val clamped = ms.coerceAtLeast(0L)
        val hours = clamped / 3_600_000L
        val minutes = (clamped % 3_600_000L) / 60_000L
        val seconds = (clamped % 60_000L) / 1_000L
        val millis = clamped % 1_000L
        return String.format(Locale.US, "%02d:%02d:%02d,%03d", hours, minutes, seconds, millis)
    }

    fun formatDurationReadable(ms: Long): String {
        val clamped = ms.coerceAtLeast(0L)
        val hours = clamped / 3_600_000L
        val minutes = (clamped % 3_600_000L) / 60_000L
        val seconds = (clamped % 60_000L) / 1_000L
        return if (hours > 0) {
            String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }

    fun parseTimestampToMs(raw: String): Long? {
        val normalized = raw.trim().replace('.', ',')
        val parts = normalized.split(',')
        if (parts.isEmpty()) return null
        val millis = if (parts.size >= 2) {
            parts[1].padEnd(3, '0').take(3).toLongOrNull() ?: 0L
        } else {
            0L
        }
        val hms = parts[0].split(':')
        return when (hms.size) {
            3 -> {
                val h = hms[0].toLongOrNull() ?: return null
                val m = hms[1].toLongOrNull() ?: return null
                val s = hms[2].toLongOrNull() ?: return null
                h * 3_600_000L + m * 60_000L + s * 1_000L + millis
            }
            2 -> {
                val m = hms[0].toLongOrNull() ?: return null
                val s = hms[1].toLongOrNull() ?: return null
                m * 60_000L + s * 1_000L + millis
            }
            else -> null
        }
    }

    fun stripMarkdownAndNoise(raw: String): String {
        var cleaned = raw.replace("\r\n", "\n").replace('\r', '\n')
        cleaned = MARKDOWN_FENCE_REGEX.replace(cleaned, "")
        // Trim any preamble before the first timestamp block
        val firstTsMatch = TIMESTAMP_LINE_REGEX.find(cleaned)
        if (firstTsMatch != null) {
            val prefixLines = cleaned.substring(0, firstTsMatch.range.first).lines()
            val lastLine = prefixLines.lastOrNull()?.trim().orEmpty()
            cleaned = if (INDEX_ONLY_REGEX.matches(lastLine)) {
                "$lastLine\n" + cleaned.substring(firstTsMatch.range.first)
            } else {
                cleaned.substring(firstTsMatch.range.first)
            }
        }
        return cleaned.trim()
    }

    fun parseSrt(raw: String): List<SrtCue> {
        val cleaned = stripMarkdownAndNoise(raw)
        if (cleaned.isEmpty()) return emptyList()

        val lines = cleaned.lines()
        val result = ArrayList<SrtCue>()
        var i = 0
        while (i < lines.size) {
            val line = lines[i].trim()
            if (line.isEmpty() || INDEX_ONLY_REGEX.matches(line)) {
                i++
                continue
            }
            val match = TIMESTAMP_LINE_REGEX.find(line)
            if (match == null) {
                i++
                continue
            }
            val startMs = parseTimestampToMs(match.groupValues[1])
            val endMs = parseTimestampToMs(match.groupValues[2])
            i++

            val textBuilder = StringBuilder()
            while (i < lines.size) {
                val t = lines[i].trim()
                if (t.isEmpty()) {
                    i++
                    break
                }
                if (TIMESTAMP_LINE_REGEX.containsMatchIn(t)) {
                    break
                }
                // Stop if next cue index appears right before a timestamp line
                if (INDEX_ONLY_REGEX.matches(t) && i + 1 < lines.size &&
                    TIMESTAMP_LINE_REGEX.containsMatchIn(lines[i + 1])
                ) {
                    break
                }
                if (textBuilder.isNotEmpty()) textBuilder.append(' ')
                textBuilder.append(t)
                i++
            }

            val text = textBuilder.toString().replace(WHITESPACE_REGEX, " ").trim()
            if (startMs != null && endMs != null && startMs >= 0L && endMs > startMs && text.isNotEmpty()) {
                result.add(SrtCue(index = result.size + 1, startMs = startMs, endMs = endMs, text = text))
            }
        }
        return result
    }

    /**
     * Wraps a single Arabic cue into at most 2 comfortable balanced lines without breaking words.
     */
    fun formatCueLines(rawText: String): String {
        val singleLine = rawText.replace('\n', ' ').replace(WHITESPACE_REGEX, " ").trim()
        if (singleLine.isEmpty()) return ""
        val maxSingleLineChars = 42
        if (singleLine.length <= maxSingleLineChars) return singleLine

        val words = singleLine.split(' ')
        if (words.size <= 1) return singleLine

        val targetMid = singleLine.length / 2
        var bestSplitIdx = 1
        var bestDiff = Int.MAX_VALUE
        var runningLen = 0
        for (idx in 0 until words.size - 1) {
            runningLen += words[idx].length + if (idx > 0) 1 else 0
            val diff = abs(runningLen - targetMid)
            if (diff < bestDiff) {
                bestDiff = diff
                bestSplitIdx = idx + 1
            }
        }
        val line1 = words.subList(0, bestSplitIdx).joinToString(" ").trim()
        val line2 = words.subList(bestSplitIdx, words.size).joinToString(" ").trim()
        return if (line2.isEmpty()) line1 else "$line1\n$line2"
    }

    /**
     * Shifts each chunk by its exact chunkStartMs (Long milliseconds), deduplicates cues across
     * chunk overlaps, ensures valid monotonically ordered timestamps, and renumbers 1..N.
     */
    fun stitchChunks(chunks: List<Pair<Long, List<SrtCue>>>): List<SrtCue> {
        val shifted = ArrayList<SrtCue>()
        for ((chunkStartMs, chunkCues) in chunks.sortedBy { it.first }) {
            for (cue in chunkCues) {
                val absStart = (chunkStartMs + cue.startMs).coerceAtLeast(0L)
                val absEnd = (chunkStartMs + cue.endMs).coerceAtLeast(absStart + 250L)
                val formatted = formatCueLines(cue.text)
                if (formatted.isNotEmpty() && absEnd > absStart) {
                    shifted.add(SrtCue(index = 0, startMs = absStart, endMs = absEnd, text = formatted))
                }
            }
        }

        if (shifted.isEmpty()) return emptyList()
        shifted.sortWith(compareBy<SrtCue> { it.startMs }.thenBy { it.endMs })

        val deduped = ArrayList<SrtCue>(shifted.size)
        for (cue in shifted) {
            val prev = deduped.lastOrNull()
            if (prev != null && isDuplicateInOverlap(prev, cue)) {
                // Prefer the longer / cleaner cue when overlap duplicates occur
                if (cue.text.length > prev.text.length && cue.endMs >= prev.endMs) {
                    deduped[deduped.lastIndex] = cue.copy(startMs = prev.startMs)
                }
                continue
            }
            var adjustedStart = cue.startMs
            var adjustedEnd = cue.endMs
            if (prev != null && adjustedStart < prev.endMs) {
                val overlapMs = prev.endMs - adjustedStart
                if (overlapMs <= 1200L) {
                    adjustedStart = prev.endMs + 20L
                    if (adjustedEnd <= adjustedStart + 180L) {
                        adjustedEnd = adjustedStart + 250L
                    }
                }
            }
            if (adjustedEnd > adjustedStart) {
                deduped.add(cue.copy(index = deduped.size + 1, startMs = adjustedStart, endMs = adjustedEnd))
            }
        }
        return deduped
    }

    private fun isDuplicateInOverlap(a: SrtCue, b: SrtCue): Boolean {
        val overlap = min(a.endMs, b.endMs) - max(a.startMs, b.startMs)
        val closeStart = abs(b.startMs - a.startMs) <= 2200L
        if (overlap <= -500L && !closeStart) return false

        val normA = normalizeForCompare(a.text)
        val normB = normalizeForCompare(b.text)
        if (normA.isEmpty() || normB.isEmpty()) return false
        if (normA == normB) return true
        if ((overlap > 0L || closeStart) && (normA.contains(normB) || normB.contains(normA))) {
            return true
        }
        val similarity = wordJaccardSimilarity(normA, normB)
        return overlap > 0L && similarity >= 0.65
    }

    private fun normalizeForCompare(text: String): String {
        return PUNCT_REGEX.replace(text, " ")
            .replace(WHITESPACE_REGEX, " ")
            .trim()
            .lowercase(Locale.ROOT)
    }

    private fun wordJaccardSimilarity(a: String, b: String): Double {
        val setA = a.split(' ').filter { it.isNotEmpty() }.toSet()
        val setB = b.split(' ').filter { it.isNotEmpty() }.toSet()
        if (setA.isEmpty() || setB.isEmpty()) return 0.0
        val intersection = setA.intersect(setB).size.toDouble()
        val union = setA.union(setB).size.toDouble()
        return intersection / union
    }

    fun toSrtString(cues: List<SrtCue>): String {
        val sb = StringBuilder()
        cues.forEachIndexed { idx, cue ->
            if (idx > 0) sb.append("\n\n")
            sb.append(idx + 1)
            sb.append('\n')
            sb.append(formatTimestamp(cue.startMs))
            sb.append(" --> ")
            sb.append(formatTimestamp(cue.endMs))
            sb.append('\n')
            sb.append(formatCueLines(cue.text))
        }
        sb.append('\n')
        return sb.toString()
    }
}

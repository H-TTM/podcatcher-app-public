package app.podcatcher.ads

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** A timed line of transcript. */
@kotlinx.serialization.Serializable
data class TranscriptLine(val startSec: Double, val endSec: Double, val text: String)

/** Parses the transcript formats podcasts publish in their feeds (Podcasting 2.0 JSON, WebVTT, SRT). */
object FeedTranscript {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val cueTime = Regex("""((?:\d+:)?\d{1,2}:\d{2}[.,]\d{1,3})\s*-->\s*((?:\d+:)?\d{1,2}:\d{2}[.,]\d{1,3})""")
    private val tags = Regex("<[^>]+>")

    fun parse(body: String, type: String?): List<TranscriptLine> {
        val trimmed = body.trimStart()
        val cues = if (type?.contains("json") == true || trimmed.startsWith("{")) parseJson(trimmed) else parseCues(body)
        return mergeIntoLines(cues)
    }

    private fun parseJson(body: String): List<TranscriptLine> {
        val root = json.parseToJsonElement(body) as? JsonObject ?: return emptyList()
        return root["segments"]?.jsonArray.orEmpty().mapNotNull { seg ->
            val o = seg.jsonObject
            val start = o["startTime"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
            val end = o["endTime"]?.jsonPrimitive?.doubleOrNull ?: start
            val text = o["body"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (text.isEmpty()) null else TranscriptLine(start, end, text)
        }
    }

    /** WebVTT and SRT share the "start --> end" cue line followed by text lines. */
    private fun parseCues(body: String): List<TranscriptLine> {
        val out = mutableListOf<TranscriptLine>()
        val lines = body.replace("\r", "").split("\n")
        var i = 0
        while (i < lines.size) {
            val m = cueTime.find(lines[i])
            if (m == null) { i++; continue }
            val text = StringBuilder()
            i++
            while (i < lines.size && lines[i].isNotBlank()) {
                text.append(lines[i].replace(tags, "").trim()).append(' ')
                i++
            }
            val t = text.toString().trim()
            if (t.isNotEmpty()) out += TranscriptLine(seconds(m.groupValues[1]), seconds(m.groupValues[2]), t)
        }
        return out
    }

    private fun seconds(s: String): Double =
        s.replace(',', '.').split(":").fold(0.0) { acc, part -> acc * 60 + (part.toDoubleOrNull() ?: 0.0) }

    /** Word-level transcripts become sentence-ish lines of up to ~20 seconds, so the prompt stays small. */
    private fun mergeIntoLines(cues: List<TranscriptLine>): List<TranscriptLine> {
        val out = mutableListOf<TranscriptLine>()
        var start = 0.0; var end = 0.0; val text = StringBuilder()
        fun flush() {
            if (text.isNotBlank()) out += TranscriptLine(start, end, text.toString().trim())
            text.clear()
        }
        for (c in cues.sortedBy { it.startSec }) {
            if (text.isEmpty()) start = c.startSec
            text.append(c.text).append(' ')
            end = c.endSec
            val sentenceEnd = c.text.endsWith('.') || c.text.endsWith('?') || c.text.endsWith('!')
            if (end - start >= 20 || (sentenceEnd && end - start >= 6)) flush()
        }
        flush()
        return out
    }
}

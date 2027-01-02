package com.gentastic.isle.data

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Synced lyrics for the expanded player, from LRCLIB (the
 * source studied in Arusaky/Dynamic-Island-; that project is
 * all-rights-reserved, this is an independent implementation
 * against LRCLIB's public API). Only title/artist/duration
 * are sent, only while the expanded player is open, and the
 * settings toggle turns it off entirely. Lines carry real
 * LRC timestamps; no line is shown during an instrumental
 * intro, and a miss shows nothing rather than a placeholder. */
object Lyrics {
    data class Line(val atMs: Long, val text: String)

    private val cache = object : LinkedHashMap<String, List<Line>>(24, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, List<Line>>) = size > 24
    }
    private val misses = mutableSetOf<String>()

    fun key(title: String, artist: String) =
        title.trim().lowercase() + "|" + artist.trim().lowercase()

    fun cached(title: String, artist: String): List<Line>? =
        synchronized(cache) { cache[key(title, artist)] }

    /** Blocking; call from IO. Returns empty on any miss. */
    fun fetch(title: String, artist: String, durationMs: Long): List<Line> {
        val k = key(title, artist)
        cached(title, artist)?.let { return it }
        synchronized(cache) { if (k in misses) return emptyList() }
        val lines = try {
            val q = "track_name=${enc(title)}&artist_name=${enc(artist)}" +
                if (durationMs > 0) "&duration=${durationMs / 1000}" else ""
            val body = get("https://lrclib.net/api/get?$q")
            val synced = body?.let { JSONObject(it).optString("syncedLyrics") }
            if (synced.isNullOrBlank()) emptyList() else parse(synced)
        } catch (e: Exception) {
            emptyList()
        }
        synchronized(cache) {
            if (lines.isEmpty()) misses.add(k) else cache[k] = lines
        }
        return lines
    }

    fun lineAt(lines: List<Line>, posMs: Long): String {
        var current = ""
        for (l in lines) {
            if (l.atMs <= posMs) current = l.text else break
        }
        return current
    }

    /** Fraction sung through the current line (karaoke fill). */
    fun progressAt(lines: List<Line>, posMs: Long): Float {
        var cur: Line? = null; var next: Line? = null
        for (l in lines) { if (l.atMs <= posMs) cur = l else { next = l; break } }
        val c = cur ?: return 0f
        val end = next?.atMs ?: (c.atMs + 4000)
        if (end <= c.atMs) return 1f
        return ((posMs - c.atMs).toFloat() / (end - c.atMs)).coerceIn(0f, 1f)
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun get(url: String): String? {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 6000
        conn.readTimeout = 6000
        conn.setRequestProperty("User-Agent", "Isle (github.com/gentastic20/isle)")
        return try {
            if (conn.responseCode != 200) null
            else conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private val stamp = Regex("""\[(\d+):(\d+(?:\.\d+)?)]""")

    fun parse(lrc: String): List<Line> {
        val out = mutableListOf<Line>()
        for (raw in lrc.lineSequence()) {
            val stamps = stamp.findAll(raw).toList()
            if (stamps.isEmpty()) continue
            val text = raw.substring(stamps.last().range.last + 1).trim()
            for (m in stamps) {
                val min = m.groupValues[1].toLongOrNull() ?: continue
                val sec = m.groupValues[2].toDoubleOrNull() ?: continue
                out.add(Line(min * 60_000 + (sec * 1000).toLong(), text))
            }
        }
        return out.sortedBy { it.atMs }
    }
}

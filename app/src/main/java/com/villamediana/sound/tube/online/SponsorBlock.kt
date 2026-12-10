package com.villamediana.sound.tube.online

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.security.MessageDigest

/**
 * SponsorBlock (sponsor.ajay.app): stretches of a video its viewers marked as sponsorship,
 * self-promotion or "subscribe" reminders. Asked privately: only the first 4 hex digits of the
 * video id's SHA-256 go out (the answer lists every video with that prefix; ours is picked here).
 */
class SponsorBlock(private val http: OkHttpClient) {
    /** One stretch to skip, in ms. */
    data class Segment(val startMs: Long, val endMs: Long)

    @Serializable
    private data class Entry(val videoID: String = "", val segments: List<Seg> = emptyList())

    @Serializable
    private data class Seg(val category: String = "", val segment: List<Double> = emptyList(), val actionType: String = "skip")

    private val json = Json { ignoreUnknownKeys = true }

    private val cache = object : LinkedHashMap<String, List<Segment>>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<Segment>>?): Boolean = size > 64
    }

    /** The stretches to skip in [videoId] (empty when none, or when the service doesn't answer). */
    suspend fun segments(videoId: String): List<Segment> {
        synchronized(cache) { cache[videoId] }?.let { return it }
        val list = withContext(Dispatchers.IO) {
            runCatching {
                val prefix = sha256(videoId).take(4)
                val categories = "%5B%22sponsor%22%2C%22selfpromo%22%2C%22interaction%22%5D"
                val request = Request.Builder().url("https://sponsor.ajay.app/api/skipSegments/$prefix?categories=$categories").build()
                http.newCall(request).execute().use { response ->
                    // 404 = nothing marked for any video with that prefix.
                    if (!response.isSuccessful) return@runCatching emptyList()
                    parse(response.body.string(), videoId)
                }
            }.getOrNull()
        } ?: return emptyList()
        synchronized(cache) { cache[videoId] = list }
        return list
    }

    internal fun parse(body: String, videoId: String): List<Segment> =
        json.decodeFromString<List<Entry>>(body)
            .firstOrNull { it.videoID == videoId }
            ?.segments.orEmpty()
            .filter { it.actionType == "skip" && it.segment.size == 2 }
            .map { Segment((it.segment[0] * 1000).toLong(), (it.segment[1] * 1000).toLong()) }
            .filter { it.endMs - it.startMs >= 1_000 }
            .sortedBy { it.startMs }

    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
}

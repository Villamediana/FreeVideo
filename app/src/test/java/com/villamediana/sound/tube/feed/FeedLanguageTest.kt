package com.villamediana.sound.tube.feed

import com.villamediana.sound.tube.data.Subscription
import com.villamediana.sound.tube.data.WatchEntry
import com.villamediana.sound.tube.feed.FeedEngine.Candidate
import com.villamediana.sound.tube.feed.FeedEngine.Reason
import com.villamediana.sound.tube.online.VideoItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** The feed prefers the app's language (FreeVideo 1.7: "os títulos vêm em inglês"). */
class FeedLanguageTest {
    private val now = 1_800_000_000_000L
    private val day = 86_400_000L

    private fun ch(n: Int) = "https://www.youtube.com/channel/UC" + n.toString().padStart(22, '0')

    private fun video(id: String, channel: Int, title: String) = VideoItem(
        id = id.padEnd(11, '_').take(11),
        title = title,
        channelName = "Channel $channel",
        channelUrl = ch(channel),
        durationMs = 600_000,
        views = 10_000,
        uploadedAt = now - 2 * day,
    )

    private fun watched(v: VideoItem) = WatchEntry(
        videoId = v.id, title = v.title, channelName = v.channelName, channelUrl = v.channelUrl, thumbnailUrl = null,
        durationMs = v.durationMs, positionMs = v.durationMs, watchedMs = v.durationMs, plays = 1,
        firstWatchedAt = now - day, lastWatchedAt = now - day,
    )

    @Test
    fun titlesInTheThreeLanguagesAreTold() {
        assertEquals("pt", FeedEngine.titleLanguage("Como fazer pão em casa sem sovar"))
        assertEquals("pt", FeedEngine.titleLanguage("Não acredito que isso aconteceu com a gente"))
        assertEquals("en", FeedEngine.titleLanguage("I Spent 100 Days In The Wilderness"))
        assertEquals("en", FeedEngine.titleLanguage("How to make bread at home without kneading"))
        assertEquals("es", FeedEngine.titleLanguage("¿Cómo hacer pan en casa? La mejor receta del año"))
        // What is in brackets doesn't count: a Brazilian song with "(Official Music Video)".
        assertEquals("pt", FeedEngine.titleLanguage("Ana Castela - Você é a minha vida (Official Music Video)"))
        // Too little to say.
        assertNull(FeedEngine.titleLanguage("Anitta - Envolver"))
        assertNull(FeedEngine.titleLanguage("MrBeast"))
    }

    @Test
    fun aVideoInAnotherLanguageFromAnUnknownChannelComesLess() {
        val pt = video("pt", 1, "Como fazer pão em casa sem sovar")
        val en = video("en", 2, "How to make bread at home without kneading")
        val taste = FeedEngine.buildTaste(FeedEngine.Input(now = now, language = "pt"))
        val ranked = FeedEngine.rank(listOf(Candidate(en, 1.0, Reason.Topic("pão")), Candidate(pt, 1.0, Reason.Topic("pão"))), taste, now, seed = 1)
        assertEquals(pt.id, ranked.first().video.id)
        val ptScore = ranked.first { it.video.id == pt.id }.score
        val enScore = ranked.first { it.video.id == en.id }.score
        assertTrue("english $enScore vs portuguese $ptScore", enScore < ptScore * 0.6)
    }

    @Test
    fun someoneWhoWatchesThatLanguageGetsItAsBefore() {
        val history = (1..6).map { watched(video("h$it", 10 + it, "How I built the best $it things in the world")) }
        val taste = FeedEngine.buildTaste(FeedEngine.Input(history = history, now = now, language = "pt"))
        assertTrue(taste.languages["en"]!! > 0.9)
        assertEquals(1.0, FeedEngine.languageFactor("How to make bread at home without kneading", taste, followed = false), 1e-9)
    }

    @Test
    fun aChannelFollowedKeepsItsLanguage() {
        val en = video("en", 2, "How to make bread at home without kneading")
        val input = FeedEngine.Input(subscriptions = listOf(Subscription(ch(2), "Channel 2", null, now)), now = now, language = "pt")
        val taste = FeedEngine.buildTaste(input)
        assertEquals(1.0, FeedEngine.languageFactor(en.title, taste, followed = true), 1e-9)
        val ranked = FeedEngine.rank(listOf(Candidate(en, 1.0, Reason.Subscription)), taste, now)
        assertEquals(1, ranked.size)
    }

    @Test
    fun theSavedHomeIsOnlyShownInTheLanguageItWasSavedIn() {
        val dir = Files.createTempDirectory("feed").toFile()
        var lang = "en"
        val cache = FeedCache(File(dir, "feed.json"), language = { lang })
        val e = FeedEngine.Entry(video("a", 1, "I Spent 100 Days"), 1.0, Reason.Trending, setOf(FeedEngine.Source.TRENDING))
        cache.write(listOf(e))
        assertEquals(1, cache.read().size)
        lang = "pt"
        assertTrue(cache.read().isEmpty())
        dir.deleteRecursively()
    }
}

package com.villamediana.sound.tube

import android.app.Application
import com.villamediana.sound.download.ROBOLECTRIC_SDK
import com.villamediana.sound.online.NewPipeHttp
import com.villamediana.sound.tube.feed.FeedEngine
import com.villamediana.sound.tube.online.TubeSource
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * FreeVideo 1.7 against the real YouTube (SOUND_LIVE=1 only): RSS titles come in the channel's own
 * language and [TubeSource.localize] brings the app's; a channel's Shorts; Shorts of a search; SponsorBlock.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [ROBOLECTRIC_SDK], application = Application::class)
class TubeTitlesLiveTest {
    private val http = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()

    @Test
    fun rssTitlesComeInTheAppsLanguageAfterLocalize() = runBlocking {
        assumeTrue(System.getProperty("sound.live") == "1")
        NewPipeHttp.init(http, Locale.forLanguageTag("pt-BR"))
        NewPipeHttp.relocalize(Locale.forLanguageTag("pt-BR"))
        val source = TubeSource(http)
        // An English channel that translates its titles (MrBeast).
        val url = "https://www.youtube.com/channel/UCX6OQ3DkcsbYNE6H8uQQuVA"
        val rss = source.latest(url, "MrBeast")
        println("rss: ${rss.size} videos")
        assertTrue(rss.isNotEmpty())
        val localized = source.localize(rss)
        var changed = 0
        rss.zip(localized).take(8).forEach { (a, b) ->
            if (a.title != b.title) changed++
            println("  ${a.id}  RSS: ${a.title}\n               pt: ${b.title}  [${FeedEngine.titleLanguage(a.title)} → ${FeedEngine.titleLanguage(b.title)}]  ${b.durationMs / 1000}s")
        }
        println("titles changed: $changed of ${minOf(8, rss.size)}; still RSS-only: ${localized.count { source.needsTitle(it) }}")
        assertTrue("no title came in Portuguese", changed > 0)
    }

    @Test
    fun shortsAndSponsorsAnswer() = runBlocking {
        assumeTrue(System.getProperty("sound.live") == "1")
        NewPipeHttp.init(http, Locale.forLanguageTag("pt-BR"))
        val source = TubeSource(http)
        val chShorts = runCatching { source.channelShorts("https://www.youtube.com/channel/UCX6OQ3DkcsbYNE6H8uQQuVA", "MrBeast") }
        println("channel shorts: ${chShorts.getOrNull()?.size} ${chShorts.exceptionOrNull()?.message.orEmpty().take(120)}")
        chShorts.getOrNull()?.take(3)?.forEach { println("  ${it.id} ${it.title} · ${it.views} views") }
        // A video with a sponsor stretch marked at its start.
        val segments = source.sponsors.segments("aQp-iM0bCs4")
        println("sponsor segments: $segments")
        assertTrue((chShorts.getOrNull()?.size ?: 0) > 0)
    }
}

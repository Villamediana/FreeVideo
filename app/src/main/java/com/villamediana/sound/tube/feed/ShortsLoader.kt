package com.villamediana.sound.tube.feed

import com.villamediana.sound.tube.data.TubeLibrary
import com.villamediana.sound.tube.feed.FeedEngine.Candidate
import com.villamediana.sound.tube.feed.FeedEngine.Reason
import com.villamediana.sound.tube.online.TubeSource
import com.villamediana.sound.tube.online.VideoItem
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.cancellation.CancellationException
import kotlin.random.Random

/**
 * The Shorts tab's endless line, made on the phone like the home ([FeedEngine]): the Shorts of the
 * channels followed and watched, Shorts about the person's topics, and the ones the home came across —
 * ranked by the same taste, never one already shown in this scroll.
 */
class ShortsLoader(
    private val source: TubeSource,
    private val library: TubeLibrary,
    private val starterTopics: () -> List<String>,
    private val language: () -> String = { "" },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val gate = Semaphore(4)

    class Session internal constructor(val seed: Long) {
        internal val pool = LinkedHashMap<String, Candidate>()
        internal val shown = LinkedHashSet<String>()
        internal val channelsUsed: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet<String>())
        internal val topicsUsed = HashSet<String>()
        internal var page = 0
    }

    fun newSession(seed: Long = clock()): Session = Session(seed)

    /** Shorts from elsewhere (the home's shelf): they join this scroll's pool. */
    fun offer(session: Session, shorts: List<VideoItem>) {
        shorts.filter { it.short }.forEach { session.pool.putIfAbsent(it.id, Candidate(it, 0.8, Reason.Trending)) }
    }

    /** The next [count] Shorts; empty only when nothing answers. */
    suspend fun next(session: Session, count: Int = 10): List<VideoItem> {
        val input = library.snapshot().copy(language = language())
        val rnd = Random(session.seed + session.page * 7919L)
        val taste = FeedEngine.buildTaste(input, seed = session.seed + session.page, seedCount = 0)
        var round = 0
        val out = ArrayList<VideoItem>()
        while (out.size < count && round < 3) {
            gather(session, input, taste, rnd)
            val ranked = FeedEngine.rank(session.pool.values.toList(), taste, input.now, seed = session.seed + session.page * 31L + round, limit = count - out.size, shown = session.shown, allowShorts = true)
                .map { it.video }.filter { it.short }
            ranked.forEach { session.shown += it.id; session.pool.remove(it.id) }
            out += ranked
            round++
            if (ranked.isEmpty() && session.pool.isEmpty()) break
        }
        session.page++
        return source.localize(out)
    }

    private suspend fun gather(session: Session, input: FeedEngine.Input, taste: FeedEngine.Taste, rnd: Random) = coroutineScope {
        val jobs = ArrayList<Deferred<List<Candidate>>>()
        val first = session.page == 0
        // 1. The Shorts tab of channels followed and watched a lot (a couple more each time).
        val channels = (input.subscriptions.map { Triple(it.channelUrl, it.name, it.avatarUrl) }.shuffled(rnd) +
            taste.frequentChannels.map { Triple(it.url, it.name, null) })
            .distinctBy { FeedEngine.channelKey(it.first, it.second) }
            .filter { it.first !in session.channelsUsed }
            .take(if (first) 5 else 2)
        for ((url, name, avatar) in channels) {
            session.channelsUsed += url
            val followed = taste.subscribed.contains(FeedEngine.channelKey(url, name))
            jobs += async { fetch { source.channelShorts(url, name, avatar) }.take(12).mapIndexed { i, v -> Candidate(v, (if (followed) 0.9 else 0.75) * weight(i), if (followed) Reason.Subscription else Reason.Channel(name)) } }
        }
        // 2. Shorts about what the person likes (and, for someone new, about what's popular).
        val topics = (taste.topics + if (taste.isNew || taste.topics.size < 2) starterTopics().shuffled(rnd) else emptyList())
            .filter { it !in session.topicsUsed }
            .take(if (first) 3 else 2)
        // (YouTube's search doesn't hand its Shorts to NewPipe: the channels a topic's search shows do, from their Shorts tab.)
        for (t in topics) {
            session.topicsUsed += t
            jobs += async {
                val channels = fetch { source.searchVideos(t) }
                    .filter { !it.channelUrl.isNullOrBlank() && it.channelUrl !in session.channelsUsed }
                    .distinctBy { it.channelUrl }
                    .take(2)
                channels.flatMap { v ->
                    val url = v.channelUrl!!
                    session.channelsUsed += url
                    fetch { source.channelShorts(url, v.channelName, v.channelAvatar) }.take(8).mapIndexed { i, s -> Candidate(s, 0.8 * weight(i), Reason.Topic(t)) }
                }
            }
        }
        jobs.awaitAll().flatten().forEach { c ->
            val old = session.pool[c.video.id]
            if (old == null || old.weight < c.weight) session.pool[c.video.id] = c
        }
    }

    private suspend fun <T> fetch(block: suspend () -> List<T>): List<T> = try {
        gate.withPermit { withTimeoutOrNull(15_000) { block() } }.orEmpty()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        emptyList()
    }

    private fun weight(i: Int): Double = 1.0 / (1.0 + i * 0.05)
}

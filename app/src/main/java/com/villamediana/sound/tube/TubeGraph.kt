package com.villamediana.sound.tube

import android.content.Context
import com.villamediana.sound.R
import com.villamediana.sound.online.NewPipeHttp
import com.villamediana.sound.tube.data.TubeDatabase
import com.villamediana.sound.tube.data.TubeLibrary
import com.villamediana.sound.tube.data.TubeSettings
import com.villamediana.sound.tube.feed.FeedCache
import com.villamediana.sound.tube.feed.FeedLoader
import com.villamediana.sound.tube.online.TubeSource
import com.villamediana.sound.tube.player.TubePlayer
import kotlinx.coroutines.CoroutineScope
import okhttp3.OkHttpClient
import java.io.File

/** FreeVideo's services (one of each per process), hung off [com.villamediana.sound.AppGraph.tube]. */
class TubeGraph(private val context: Context, private val http: OkHttpClient, private val scope: CoroutineScope) {
    val db: TubeDatabase by lazy { TubeDatabase.build(context) }
    val library: TubeLibrary by lazy { TubeLibrary(db) }
    val settings: TubeSettings by lazy { TubeSettings(context) }
    val source: TubeSource by lazy {
        NewPipeHttp.init(http)
        TubeSource(http)
    }
    val feed: FeedLoader by lazy {
        FeedLoader(
            source,
            library,
            starterTopics = { context.resources.getStringArray(R.array.tube_starter_topics).toList() },
            language = { ContentLanguage.of(context).language },
            discoveryTopics = {
                listOf(
                    R.string.tube_q_music, R.string.tube_q_games, R.string.tube_q_news, R.string.tube_q_sports, R.string.tube_q_comedy,
                    R.string.tube_q_tech, R.string.tube_q_cooking, R.string.tube_q_science, R.string.tube_q_movies, R.string.tube_q_podcasts,
                ).map { context.getString(it) }
            },
        )
    }
    val shorts: com.villamediana.sound.tube.feed.ShortsLoader by lazy {
        com.villamediana.sound.tube.feed.ShortsLoader(
            source,
            library,
            starterTopics = { context.resources.getStringArray(R.array.tube_starter_topics).toList() },
            language = { ContentLanguage.of(context).language },
        )
    }
    /** The Shorts tab's player (sound, looping). */
    val shortsPlayer: com.villamediana.sound.tube.player.ClipPlayer by lazy {
        com.villamediana.sound.tube.player.ClipPlayer(context, scope, source, maxHeight = { 720 }, muted = false)
    }
    /** The home's moving thumbnail (no sound, light picture). */
    val previewPlayer: com.villamediana.sound.tube.player.ClipPlayer by lazy {
        com.villamediana.sound.tube.player.ClipPlayer(context, scope, source, maxHeight = { 360 }, muted = true)
    }
    val feedCache: FeedCache by lazy { FeedCache(File(context.filesDir, "feed.json"), language = { ContentLanguage.of(context).language }) }
    val player: TubePlayer by lazy { TubePlayer(context, scope, source, library, settings) }
    /** The profile, its vault (with the other phones and computers of the profile) and the computers linked. */
    val account: com.villamediana.sound.tube.account.TubeAccountHub by lazy {
        com.villamediana.sound.tube.account.TubeAccountHub(context, scope, http, db, library)
    }
}

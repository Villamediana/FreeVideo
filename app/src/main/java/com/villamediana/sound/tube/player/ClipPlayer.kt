package com.villamediana.sound.tube.player

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.villamediana.sound.playback.stream.ChunkedHttpDataSource
import com.villamediana.sound.playback.stream.StreamDataSources
import com.villamediana.sound.playback.stream.StreamUris
import com.villamediana.sound.playback.stream.StreamUrlCache
import com.villamediana.sound.playback.stream.resolveBlocking
import com.villamediana.sound.tube.online.StreamTag
import com.villamediana.sound.tube.online.TubeSource
import com.villamediana.sound.tube.online.TubeStream
import com.villamediana.sound.tube.online.VideoItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

/**
 * A small second player, apart from [TubePlayer] (which keeps the watch page, the mini player and the
 * notification): the moving thumbnail of the home ([muted]: only the picture is read, no sound) and
 * the Shorts (sound, looping). One video at a time; it shares the disk cache with the big player
 * (the cache keys name the exact file, so the two never mix bytes).
 */
@OptIn(UnstableApi::class)
class ClipPlayer(
    private val context: Context,
    scope: CoroutineScope,
    private val source: TubeSource,
    /** The tallest picture to ask for. */
    private val maxHeight: () -> Int,
    private val muted: Boolean,
) {
    data class State(
        val videoId: String? = null,
        /** The first picture is on screen. */
        val ready: Boolean = false,
        val playing: Boolean = false,
        val error: Boolean = false,
    )

    private val main = CoroutineScope(scope.coroutineContext + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val _player = MutableStateFlow<ExoPlayer?>(null)
    /** The ExoPlayer (for a surface to show it); null until something plays. */
    val player: StateFlow<ExoPlayer?> = _player.asStateFlow()

    private val streams = StreamUrlCache<String, TubeStream>(scope, urlOf = { it.videoUrl }) { id, previous ->
        source.stream(id, Battery.maxHeight(context, maxHeight()), fresh = previous != null, keep = previous)
    }

    private val resolver = ChunkedHttpDataSource.UriResolver { uri, refresh ->
        val (id, part) = StreamUris.videoPart(uri) ?: return@UriResolver uri
        val stream = resolveBlocking { streams.get(id, refresh) }
        val url = if (part == StreamUris.AUDIO_PART) stream.audioUrl ?: stream.videoUrl else stream.videoUrl
        val wanted = VideoCache.wanted(uri)
        if (wanted != null && StreamTag.of(url) != wanted) throw FileChangedException(id)
        Uri.parse(url)
    }

    private val progressive by lazy {
        ProgressiveMediaSource.Factory(StreamDataSources.factory(context, resolver, VideoCache.get(context), CHUNK))
            .setLoadErrorHandlingPolicy(TubeLoadErrorPolicy())
    }

    private var loadJob: Job? = null

    /** Plays [video] from [startMs] (looping when [loop]); the one before stops. */
    fun play(video: VideoItem, startMs: Long = 0, loop: Boolean = !muted) {
        if (_state.value.videoId == video.id && _player.value != null) {
            resume()
            return
        }
        loadJob?.cancel()
        val player = _player.value ?: build().also { _player.value = it }
        player.stop()
        player.clearMediaItems()
        _state.value = State(videoId = video.id)
        player.repeatMode = if (loop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        loadJob = main.launch {
            val stream = try {
                streams.get(video.id)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                if (_state.value.videoId == video.id) _state.value = _state.value.copy(error = true)
                return@launch
            }
            if (_state.value.videoId != video.id || stream.hlsUrl != null) return@launch
            player.setMediaSource(mediaSource(video, stream), startMs)
            player.prepare()
            player.playWhenReady = true
        }
    }

    /** Resolves [video]'s streams ahead (the next Short): starting it is then quick. */
    fun warm(id: String) {
        if (streams.peek(id) == null) streams.prefetch(id)
    }

    fun pause() {
        _player.value?.playWhenReady = false
    }

    fun resume() {
        _player.value?.let {
            if (it.playbackState == Player.STATE_ENDED) it.seekTo(0)
            it.playWhenReady = true
        }
    }

    fun toggle() {
        val p = _player.value ?: return
        if (p.playWhenReady) pause() else resume()
    }

    /** Stops and lets the picture go (the thumbnail shows again); the player stays for the next one. */
    fun stop() {
        loadJob?.cancel()
        _player.value?.let {
            it.stop()
            it.clearMediaItems()
        }
        _state.value = State()
    }

    /** Lets everything go (the screen left). */
    fun release() {
        loadJob?.cancel()
        _player.value?.release()
        _player.value = null
        _state.value = State()
    }

    fun position(): Long = _player.value?.currentPosition ?: 0

    fun duration(): Long = _player.value?.duration?.takeIf { it > 0 } ?: 0

    private fun build(): ExoPlayer = ExoPlayer.Builder(context)
        .setLoadControl(
            androidx.media3.exoplayer.DefaultLoadControl.Builder()
                .setBufferDurationsMs(8_000, 30_000, 500, 1_500)
                .build(),
        )
        .apply {
            if (!muted) {
                setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
                setHandleAudioBecomingNoisy(true)
            }
        }
        .build()
        .apply {
            if (muted) volume = 0f
            videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT
            addListener(object : Player.Listener {
                override fun onRenderedFirstFrame() {
                    _state.value = _state.value.copy(ready = true)
                }

                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    _state.value = _state.value.copy(playing = isPlaying)
                }

                override fun onPlayerError(error: PlaybackException) {
                    _state.value = _state.value.copy(error = true, playing = false)
                }
            })
        }

    private fun mediaSource(video: VideoItem, stream: TubeStream): MediaSource {
        val videoSource = progressive.createMediaSource(
            MediaItem.Builder()
                .setUri(VideoCache.uri(video.id, StreamUris.VIDEO_PART, stream))
                .setMediaId(video.id)
                .setCustomCacheKey(VideoCache.key(video.id, StreamUris.VIDEO_PART, stream))
                .setMimeType(stream.videoMimeType.ifBlank { null })
                .build(),
        )
        // Muted: the picture only (no sound downloaded). A muxed stream carries its own sound anyway.
        if (muted || stream.audioUrl == null) return videoSource
        val audioSource = progressive.createMediaSource(
            MediaItem.Builder()
                .setUri(VideoCache.uri(video.id, StreamUris.AUDIO_PART, stream))
                .setCustomCacheKey(VideoCache.key(video.id, StreamUris.AUDIO_PART, stream))
                .setMimeType(stream.audioMimeType?.ifBlank { null })
                .build(),
        )
        return MergingMediaSource(true, true, videoSource, audioSource)
    }

    private companion object {
        const val CHUNK = 1L * 1024 * 1024
    }
}

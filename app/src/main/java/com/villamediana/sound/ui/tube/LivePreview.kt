package com.villamediana.sound.ui.tube

import androidx.annotation.OptIn
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.compose.ContentFrame
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import com.villamediana.sound.SoundApplication
import com.villamediana.sound.tube.online.VideoItem
import kotlinx.coroutines.delay

/**
 * The card resting in the middle of the home plays its video, without sound, over its thumbnail
 * (only on Wi-Fi, see [previewAllowed]). The picture comes in softly once it is really moving, and
 * after [PREVIEW_MS] the thumbnail is back.
 */
@OptIn(UnstableApi::class)
@Composable
fun LivePreview(video: VideoItem, modifier: Modifier = Modifier) {
    val clip = SoundApplication.graph.tube.previewPlayer
    val state by clip.state.collectAsState()
    val player by clip.player.collectAsState()
    LaunchedEffect(video.id) {
        // A short rest first: a card the finger only passes by doesn't start anything.
        delay(START_DELAY_MS)
        clip.play(video, startMs = 0, loop = false)
        delay(PREVIEW_MS)
        if (clip.state.value.videoId == video.id) clip.stop()
    }
    DisposableEffect(video.id) {
        onDispose { if (clip.state.value.videoId == video.id) clip.stop() }
    }
    val mine = state.videoId == video.id && !state.error
    val alpha by animateFloatAsState(if (mine && state.ready) 1f else 0f, tween(if (mine && state.ready) 380 else 150), label = "preview")
    val p = player
    if (p != null && mine) {
        ContentFrame(
            player = p,
            modifier = modifier.fillMaxSize().graphicsLayer { this.alpha = alpha },
            surfaceType = SURFACE_TYPE_TEXTURE_VIEW,
            contentScale = ContentScale.Crop,
        )
    }
}

/** Moving thumbnails: on an unmetered network, outside the battery saver, when the setting allows. */
fun previewAllowed(context: android.content.Context, setting: Boolean): Boolean {
    if (!setting) return false
    val saving = runCatching { context.getSystemService(android.os.PowerManager::class.java)?.isPowerSaveMode == true }.getOrDefault(false)
    if (saving) return false
    val cm = context.getSystemService(android.net.ConnectivityManager::class.java) ?: return false
    val caps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) } ?: return false
    return caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
}

private const val START_DELAY_MS = 700L
private const val PREVIEW_MS = 30_000L

package com.villamediana.sound.ui.tube

import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.compose.ContentFrame
import androidx.media3.ui.compose.state.rememberPresentationState
import coil3.compose.AsyncImage
import com.villamediana.sound.R
import com.villamediana.sound.SoundApplication
import com.villamediana.sound.tube.feed.ShortsLoader
import com.villamediana.sound.tube.online.VideoItem
import com.villamediana.sound.ui.theme.Dimens
import com.villamediana.sound.ui.theme.LocalBottomInset
import com.villamediana.sound.ui.theme.sc
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

/** Shorts handed to the Shorts tab from elsewhere (the home's shelf): it starts at [start]. */
internal object ShortsInbox {
    var pending: Pair<List<VideoItem>, Int>? = null
}

/** The Shorts tab's line: endless, from [ShortsLoader]; Shorts handed over ([ShortsInbox]) go first. */
class ShortsViewModel : ViewModel() {
    private val tube = SoundApplication.graph.tube

    data class UiState(
        val items: List<VideoItem> = emptyList(),
        val loading: Boolean = true,
        val error: Boolean = false,
        /** Bumped when the line was replaced (the pager goes back to its top). */
        val generation: Int = 0,
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var session: ShortsLoader.Session = tube.shorts.newSession()
    private var loadingMore = false

    init {
        if (!takeInbox()) more()
    }

    /** Shorts handed over: they become the line (from the one tapped), the rest follows after them. */
    fun takeInbox(): Boolean {
        val (list, start) = ShortsInbox.pending ?: return false
        ShortsInbox.pending = null
        val first = list.drop(start) + list.take(start)
        val ids = first.map { it.id }.toSet()
        tube.shorts.offer(session, list)
        val s = _state.value
        _state.value = s.copy(items = first + s.items.filter { it.id !in ids }, loading = false, error = false, generation = s.generation + 1)
        if (_state.value.items.size < 6) more()
        return true
    }

    /** The pager is at [index]: more Shorts when the end is near. */
    fun reached(index: Int) {
        if (index >= _state.value.items.size - 4) more()
    }

    fun retry() {
        session = tube.shorts.newSession()
        _state.value = UiState(loading = true, generation = _state.value.generation + 1)
        more()
    }

    private fun more() {
        if (loadingMore) return
        loadingMore = true
        viewModelScope.launch {
            val next = try {
                tube.shorts.next(session)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                emptyList()
            }
            loadingMore = false
            val s = _state.value
            val known = s.items.map { it.id }.toSet()
            val fresh = next.filter { it.id !in known }
            _state.value = s.copy(items = s.items + fresh, loading = false, error = s.items.isEmpty() && fresh.isEmpty())
        }
    }
}

/**
 * Shorts: one vertical video per screen, slid up for the next. The video plays with sound and loops;
 * a tap pauses. The big player (and its bar) waits paused while this tab is open.
 */
@OptIn(UnstableApi::class)
@Composable
fun ShortsScreen(vm: ShortsViewModel = viewModel()) {
    val tube = SoundApplication.graph.tube
    val clip = tube.shortsPlayer
    val nav = LocalTubeNav.current
    val state by vm.state.collectAsState()
    val clipState by clip.state.collectAsState()
    val exo by clip.player.collectAsState()
    val pager = rememberPagerState { state.items.size }
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf<VideoMenuTarget?>(null) }
    var resumed by remember { mutableStateOf(true) }

    // Shorts handed over while the tab was already open (the home's shelf again).
    LifecycleResumeEffect(Unit) {
        resumed = true
        vm.takeInbox()
        onPauseOrDispose { resumed = false }
    }
    LaunchedEffect(state.generation) { if (pager.currentPage != 0) pager.scrollToPage(0) }
    // Light status bar icons over the black of the Shorts (whatever the theme).
    val view = androidx.compose.ui.platform.LocalView.current
    val activity = androidx.activity.compose.LocalActivity.current
    DisposableEffect(activity) {
        val bars = activity?.window?.let { androidx.core.view.WindowCompat.getInsetsController(it, view) }
        bars?.isAppearanceLightStatusBars = false
        onDispose { bars?.isAppearanceLightStatusBars = com.villamediana.sound.ui.theme.SoundColors.isLight }
    }
    // The big video waits while Shorts play.
    LaunchedEffect(Unit) { if (tube.player.state.value.playing) tube.player.pause() }

    // The settled page plays; the next one's streams are resolved ahead. Time watched goes to the history.
    val watch = remember { ShortWatch() }
    LaunchedEffect(pager, resumed) {
        snapshotFlow { pager.settledPage to state.items.getOrNull(pager.settledPage) }
            .distinctUntilChanged()
            .collect { (page, video) ->
                watch.leave()
                if (video == null) return@collect
                vm.reached(page)
                if (!resumed) {
                    clip.pause()
                    return@collect
                }
                clip.play(video)
                watch.start(video)
                state.items.getOrNull(page + 1)?.let { clip.warm(it.id) }
            }
    }
    DisposableEffect(Unit) {
        onDispose {
            watch.leave()
            clip.stop()
        }
    }

    val bottom = LocalBottomInset.current
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        when {
            state.items.isEmpty() && state.loading -> Box(Modifier.fillMaxSize().padding(bottom = bottom).shimmer())
            state.items.isEmpty() -> Box(Modifier.fillMaxSize().padding(bottom = bottom), contentAlignment = Alignment.Center) {
                TubeEmpty(
                    icon = Icons.Rounded.WifiOff,
                    title = stringResource(R.string.tube_feed_error_title),
                    body = stringResource(R.string.tube_feed_error_body),
                    action = { TubeButton(stringResource(R.string.tube_retry), onClick = vm::retry, icon = Icons.Rounded.Refresh) },
                )
            }
            else -> VerticalPager(
                state = pager,
                modifier = Modifier.fillMaxSize().padding(bottom = bottom - 12.dp),
                beyondViewportPageCount = 1,
                key = { state.items.getOrNull(it)?.id ?: it },
            ) { page ->
                val video = state.items.getOrNull(page) ?: return@VerticalPager
                val current = page == pager.settledPage && clipState.videoId == video.id
                ShortPage(
                    video = video,
                    player = if (current) exo else null,
                    ready = current && clipState.ready,
                    paused = current && clipState.ready && !clipState.playing,
                    onTap = { clip.toggle() },
                    onChannel = video.channelUrl?.let { url -> { nav.openChannel(url, video.channelName, video.channelAvatar) } },
                    onMore = { menu = VideoMenuTarget(video) },
                    onOpenFull = {
                        clip.pause()
                        nav.openVideo(video, startMs = clip.position())
                    },
                )
            }
        }
    }
    menu?.let { target ->
        VideoActionsSheet(target, onClose = { menu = null }, onDismissed = { _, _ -> scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } })
    }
}

/** What one Short was watched for: noted in the history (as the big player does) when it is left. */
private class ShortWatch {
    private var video: VideoItem? = null
    private var since = 0L

    fun start(v: VideoItem) {
        video = v
        since = android.os.SystemClock.elapsedRealtime()
    }

    fun leave() {
        val v = video ?: return
        video = null
        val played = android.os.SystemClock.elapsedRealtime() - since
        // A glance (under 3 s) leaves no trace.
        if (played < 3_000) return
        val clip = SoundApplication.graph.tube.shortsPlayer
        val duration = clip.duration().takeIf { it > 0 } ?: v.durationMs
        // Watched past its length (it loops): seen whole.
        val position = if (duration > 0 && played >= duration * 0.8) duration else clip.position()
        val graph = SoundApplication.graph
        graph.scope.launch {
            val prefs = runCatching { graph.tube.settings.current() }.getOrNull()
            if (prefs?.historyPaused == true) return@launch
            runCatching { graph.tube.library.recordWatch(v, position, duration, played.coerceAtMost(duration.coerceAtLeast(played)), newVisit = true) }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun ShortPage(
    video: VideoItem,
    player: androidx.media3.common.Player?,
    ready: Boolean,
    paused: Boolean,
    onTap: () -> Unit,
    onChannel: (() -> Unit)?,
    onMore: () -> Unit,
    onOpenFull: () -> Unit,
) {
    val context = LocalContext.current
    val library = SoundApplication.graph.tube.library
    val liked by remember(video.id) { library.isLiked(video.id) }.collectAsState(initial = false)
    val scope = rememberCoroutineScope()
    val res = resources()
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onTap),
    ) {
        AsyncImage(model = video.thumbnailUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        if (player != null) {
            val presentation = rememberPresentationState(player)
            val size = presentation.videoSizeDp
            val wide = size != null && size.width > size.height * 1.05f
            val alpha by animateFloatAsState(if (ready) 1f else 0f, tween(250), label = "short")
            ContentFrame(
                player = player,
                modifier = Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha },
                contentScale = if (wide) ContentScale.Fit else ContentScale.Crop,
            )
        }
        AnimatedVisibility(paused, Modifier.align(Alignment.Center), enter = fadeIn() + scaleIn(initialScale = 0.8f), exit = fadeOut() + scaleOut(targetScale = 1.2f)) {
            Box(Modifier.size(76.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.PlayArrow, null, tint = Color.White, modifier = Modifier.size(48.dp))
            }
        }
        // Words over the picture: a soft dark from the bottom.
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(260.dp)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.75f)))),
        )
        Row(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = Dimens.Gutter, end = 8.dp, bottom = 18.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Row(
                    Modifier.then(if (onChannel != null) Modifier.clip(RoundedCornerShape(20.dp)).clickable(onClick = onChannel) else Modifier).padding(end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ChannelAvatar(video.channelAvatar, video.channelName, 32.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(video.channelName, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(10.dp))
                Text(video.title, style = MaterialTheme.typography.bodyMedium, color = Color.White, maxLines = 3, overflow = TextOverflow.Ellipsis)
                TubeFormat.views(res, video)?.let {
                    Spacer(Modifier.height(4.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.75f))
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
                val pop = rememberPop(liked)
                ShortAction(if (liked) Icons.Rounded.ThumbUp else Icons.Outlined.ThumbUp, stringResource(R.string.tube_like), Modifier.graphicsLayer { scaleX = pop; scaleY = pop }) {
                    scope.launch { runCatching { library.toggleLike(video) } }
                }
                ShortAction(Icons.Rounded.Share, stringResource(R.string.tube_share)) { shareVideo(context, video) }
                ShortAction(androidx.compose.material.icons.Icons.Rounded.Fullscreen, stringResource(R.string.tube_open_video), onClick = onOpenFull)
                ShortAction(Icons.Rounded.MoreVert, stringResource(R.string.tube_more), onClick = onMore)
            }
        }
    }
}

@Composable
private fun ShortAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.28f))
            .clickable(onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, tint = Color.White, modifier = Modifier.size(26.dp))
    }
}

/** The home's Shorts shelf: tall cards side by side; a tap opens the Shorts tab at that one. */
@Composable
fun ShortsShelf(shorts: List<VideoItem>, onOpen: (Int) -> Unit, modifier: Modifier = Modifier) {
    val res = resources()
    Column(modifier) {
        TubeSectionHeader(title = stringResource(R.string.tube_tab_shorts), modifier = Modifier.padding(top = 0.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = Dimens.Gutter), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            itemsIndexed(shorts, key = { _, it -> "sh:" + it.id }) { i, v ->
                Box(
                    Modifier
                        .width(150.dp)
                        .aspectRatio(9f / 16f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(sc.Surface2)
                        .pressable(onClick = { onOpen(i) }, onPress = { SoundApplication.graph.tube.shortsPlayer.warm(v.id) }),
                ) {
                    AsyncImage(model = v.thumbnailUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    Box(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .fillMaxHeight(0.5f)
                            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f)))),
                    )
                    Column(Modifier.align(Alignment.BottomStart).padding(10.dp)) {
                        Text(v.title, style = MaterialTheme.typography.labelLarge, color = Color.White, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        TubeFormat.views(res, v)?.let {
                            Spacer(Modifier.height(3.dp))
                            Text(it, style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.8f), maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

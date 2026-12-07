package com.arflix.tv.ui.screens.youtube

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.ui.PlayerView
import com.arflix.tv.R
import com.arflix.tv.ui.components.TrailerPlaybackPool
import com.arflix.tv.ui.skin.resolveAccentColor
import com.arflix.tv.youtube.YoutubeProvider
import com.arflix.tv.youtube.YoutubePlayback
import com.arflix.tv.youtube.YoutubeStream
import com.arflix.tv.youtube.YoutubeVideo
import com.arflix.tv.youtube.shouldTryYoutubeFallback
import com.arflix.tv.youtube.YoutubeMediaRedirectInterceptor
import kotlinx.coroutines.CancellationException
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** Dedicated player: does not participate in movie/episode tracking or auto-next. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun YoutubeNativePlayerDialog(
    provider: YoutubeProvider,
    video: YoutubeVideo,
    touch: Boolean,
    onClose: () -> Unit,
    onWatchPage: () -> Unit,
    onExternalApp: () -> Unit,
    onPlaybackStarted: () -> Unit = {},
) {
    val accent = resolveAccentColor(fallback = Color.White)
    var attempt by remember(provider, video.id) { mutableIntStateOf(0) }
    var playback by remember(provider, video.id, attempt) { mutableStateOf<YoutubePlayback?>(null) }
    var loading by remember(provider, video.id, attempt) { mutableStateOf(!video.live) }
    var failed by remember(provider, video.id, attempt) { mutableStateOf(false) }
    var fallbackUsed by remember(provider, video.id, attempt) { mutableStateOf(false) }
    var errorCode by remember(provider, video.id, attempt) { mutableStateOf<String?>(null) }
    var forbidden by remember(provider, video.id, attempt) { mutableStateOf(false) }
    var positionMs by remember(provider, video.id) { mutableLongStateOf(0L) }
    var historyRecorded by remember(provider, video.id) { mutableStateOf(false) }
    val retryFocus = remember { FocusRequester() }
    val closeFocus = remember { FocusRequester() }
    val externalFocus = remember { FocusRequester() }
    LaunchedEffect(provider, video.id, attempt) {
        if (video.live) return@LaunchedEffect
        try { playback = provider.playback(video) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            // Do not log or display exception messages: media URLs can contain temporary tokens.
            android.util.Log.w("ArvioInvidious", "Video resolution failed (${e.javaClass.simpleName})")
            failed = true
        }
        finally { loading = false }
    }
    DisposableEffect(Unit) {
        val lease = TrailerPlaybackPool.fullPlayback()
        onDispose { lease.close() }
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        Column(Modifier.fillMaxSize().background(Color.Black).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(video.title, color = Color.White, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                // Keep a reachable close control even when loading or when the player fails.
                Box(Modifier.focusRequester(closeFocus)) { YoutubeButton(stringResource(R.string.invidious_player_close), accent, onClick = onClose) }
                YoutubeButton(stringResource(R.string.invidious_player_watch_page), accent, onClick = onWatchPage)
                Box(Modifier.focusRequester(externalFocus)) {
                    YoutubeButton(stringResource(R.string.youtube_open_app), accent, onClick = onExternalApp)
                }
                if (failed) Box(Modifier.focusRequester(retryFocus)) {
                    YoutubeButton(stringResource(R.string.youtube_retry), accent) { attempt++ }
                }
            }
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                val stream = playback?.let { if (fallbackUsed) it.fallback else it.primary }
                when {
                    video.live -> Text(stringResource(R.string.invidious_player_live_external), color = Color.LightGray)
                    loading -> CircularProgressIndicator(color = accent)
                    forbidden -> Text(stringResource(R.string.invidious_player_forbidden), color = Color.White)
                    failed -> Text(stringResource(R.string.invidious_player_failed) + (errorCode?.let { " ($it)" } ?: ""), color = Color.White)
                    stream != null -> key(stream, attempt) {
                        YoutubePlayerSurface(stream, positionMs, touch,
                            onStarted = { if (!historyRecorded) { historyRecorded = true; onPlaybackStarted() } },
                            onError = { code, status, at ->
                                positionMs = at
                                if (shouldTryYoutubeFallback(status, fallbackUsed, playback?.fallback != null)) fallbackUsed = true
                                else {
                                    forbidden = status == 403
                                    errorCode = code
                                    failed = true
                                }
                            })
                    }
                }
            }
            LaunchedEffect(failed, forbidden, video.live, touch) {
                if (!touch && (failed || video.live)) {
                    withFrameNanos { }
                    runCatching { if (forbidden) externalFocus.requestFocus() else if (failed) retryFocus.requestFocus() else closeFocus.requestFocus() }
                }
            }
            LaunchedEffect(touch) {
                if (!touch) { withFrameNanos { }; runCatching { closeFocus.requestFocus() } }
            }
        }
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun YoutubePlayerSurface(stream: YoutubeStream, startPositionMs: Long, touch: Boolean,
                                 onStarted: () -> Unit,
                                 onError: (String, Int?, Long) -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnError by rememberUpdatedState(onError)
    val currentOnStarted by rememberUpdatedState(onStarted)
    val player = remember(stream) {
        // Media responses can be large and long-lived. No JSON call timeout, no ARVIO auth,
        // cookies or unrestricted redirects. Only validated HTTPS CDN redirects are allowed.
        val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .addInterceptor(YoutubeMediaRedirectInterceptor())
            .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
        val factory = DefaultMediaSourceFactory(OkHttpDataSource.Factory(client))
        ExoPlayer.Builder(context).build().apply {
            setAudioAttributes(AudioAttributes.DEFAULT, true)
            val videoSource = factory.createMediaSource(MediaItem.fromUri(stream.videoUrl))
            val source = stream.audioUrl?.let { audio ->
                MergingMediaSource(videoSource, factory.createMediaSource(MediaItem.fromUri(audio)))
            } ?: videoSource
            setMediaSource(source, startPositionMs.coerceAtLeast(0L))
        }
    }
    DisposableEffect(player, lifecycleOwner) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { if (isPlaying) currentOnStarted() }
            override fun onPlayerError(error: PlaybackException) {
                val code = error.errorCodeName
                val status = generateSequence<Throwable>(error) { it.cause }.take(16)
                    .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
                    .firstOrNull()?.responseCode
                android.util.Log.w("ArvioInvidious", "Native playback failed ($code, HTTP ${status ?: "unknown"})")
                currentOnError(code, status, player.currentPosition.coerceAtLeast(0L))
            }
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) player.pause()
        }
        player.addListener(listener)
        lifecycleOwner.lifecycle.addObserver(observer)
        player.playWhenReady = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        player.prepare()
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            player.removeListener(listener)
            player.release()
        }
    }
    AndroidView(
        factory = { ctx ->
            PlayerView(ctx).apply {
                useController = true
                controllerAutoShow = true
                setShowNextButton(false)
                setShowPreviousButton(false)
                setShowFastForwardButton(true)
                setShowRewindButton(true)
                this.player = player
                if (!touch) { isFocusable = true; post { requestFocus(); showController() } }
            }
        },
        update = { it.player = player },
        onRelease = { it.player = null },
        modifier = Modifier.fillMaxSize(),
    )
}

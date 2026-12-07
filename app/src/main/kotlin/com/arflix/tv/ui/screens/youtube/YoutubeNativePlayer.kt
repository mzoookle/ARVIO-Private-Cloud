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
import com.arflix.tv.youtube.YoutubeDirectDataSourceFactory
import com.arflix.tv.youtube.YoutubeResume
import com.arflix.tv.youtube.YoutubeCheckpointTracker
import com.arflix.tv.youtube.YOUTUBE_CHECKPOINT_INTERVAL_MS
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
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
    initialPositionMs: Long = 0L,
    onCheckpoint: (YoutubeResume, Boolean) -> Unit = { _, _ -> },
) {
    val accent = resolveAccentColor(fallback = Color.White)
    var attempt by remember(provider, video.id) { mutableIntStateOf(0) }
    var playback by remember(provider, video.id, attempt) { mutableStateOf<YoutubePlayback?>(null) }
    var loading by remember(provider, video.id, attempt) { mutableStateOf(!video.live) }
    var failed by remember(provider, video.id, attempt) { mutableStateOf(false) }
    var fallbackUsed by remember(provider, video.id, attempt) { mutableStateOf(false) }
    var errorCode by remember(provider, video.id, attempt) { mutableStateOf<String?>(null) }
    var forbidden by remember(provider, video.id, attempt) { mutableStateOf(false) }
    var positionMs by remember(provider, video.id) { mutableLongStateOf(initialPositionMs) }
    val checkpoints = remember(provider, video.id) { YoutubeCheckpointTracker(video.durationSeconds?.toLong()?.times(1000L)) }
    var hasStarted by remember(provider, video.id) { mutableStateOf(false) }
    var quality by remember(provider, video.id) { mutableStateOf<Int?>(null) }
    var qualityOpen by remember(provider, video.id) { mutableStateOf(false) }
    var resumePlaying by remember(provider, video.id) { mutableStateOf(true) }
    // Non-observable handle: switching streams reads the actual position, not a sampled value.
    val activePlayer = remember(provider, video.id) { arrayOfNulls<Player>(1) }
    val qualityFocus = remember { FocusRequester() }
    var restoreQualityFocus by remember { mutableStateOf(false) }
    val retryFocus = remember { FocusRequester() }
    val closeFocus = remember { FocusRequester() }
    val externalFocus = remember { FocusRequester() }
    LaunchedEffect(provider, video.id, attempt) {
        if (video.live) return@LaunchedEffect
        try {
            val resolved = provider.playback(video)
            // A fresh API response can omit a previously selected quality.
            if (quality != null && resolved.atQuality(quality) == null) quality = null
            playback = resolved
        }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            // Do not log or display exception messages: media URLs can contain temporary tokens.
            android.util.Log.w("ArvioInvidious", "Video resolution failed (${e.javaClass.simpleName})")
            failed = true
        }
        finally { loading = false }
    }
    val selection = playback?.atQuality(quality)
    val stream = selection?.let { if (fallbackUsed) it.fallback else it.primary }
    val qualities = playback?.qualities.orEmpty()
    fun selectQuality(next: Int?) {
        if (next != quality || failed) {
            activePlayer[0]?.let {
                positionMs = it.currentPosition.coerceAtLeast(0L)
                resumePlaying = it.playWhenReady
            }
            quality = next
            fallbackUsed = false
            failed = false
            forbidden = false
            errorCode = null
        }
        restoreQualityFocus = true
        qualityOpen = false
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
                if (failed) Box(Modifier.focusRequester(retryFocus)) {
                    YoutubeButton(stringResource(R.string.youtube_retry), accent) { attempt++ }
                }
                if (qualities.isNotEmpty()) {
                    val qualityLabel = quality?.let { stringResource(R.string.invidious_quality_resolution, it) }
                        ?: stream?.height?.takeIf { it > 0 }?.let { stringResource(R.string.invidious_quality_auto_resolution, it) }
                        ?: stringResource(R.string.invidious_quality_auto)
                    Box(Modifier.focusRequester(qualityFocus)) {
                        YoutubeButton(stringResource(R.string.invidious_quality_label, qualityLabel), accent) { qualityOpen = !qualityOpen }
                    }
                }
                if (initialPositionMs > 0L && stream != null && !loading && !failed) {
                    YoutubeButton(stringResource(R.string.invidious_restart_video), accent) {
                        activePlayer[0]?.seekTo(0L)
                    }
                }
                YoutubeButton(stringResource(R.string.invidious_player_watch_page), accent, onClick = onWatchPage)
                Box(Modifier.focusRequester(externalFocus)) {
                    YoutubeButton(stringResource(R.string.youtube_open_app), accent, onClick = onExternalApp)
                }
            }
            if (qualityOpen && qualities.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    YoutubeButton((if (quality == null) "✓ " else "") + stringResource(R.string.invidious_quality_auto), accent) { selectQuality(null) }
                    qualities.forEach { height ->
                        YoutubeButton((if (quality == height) "✓ " else "") + stringResource(R.string.invidious_quality_resolution, height), accent) { selectQuality(height) }
                    }
                }
            }
            // The quality row is removed on selection. Return TV focus to the surviving button.
            LaunchedEffect(qualityOpen, restoreQualityFocus) {
                if (!qualityOpen && restoreQualityFocus) {
                    if (!touch && qualities.isNotEmpty()) {
                        withFrameNanos { }
                        runCatching { qualityFocus.requestFocus() }
                    }
                    restoreQualityFocus = false
                }
            }
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                when {
                    video.live -> Text(stringResource(R.string.invidious_player_live_external), color = Color.LightGray)
                    loading -> CircularProgressIndicator(color = accent)
                    forbidden -> Text(stringResource(R.string.invidious_player_forbidden), color = Color.White)
                    failed -> Text(stringResource(R.string.invidious_player_failed) + (errorCode?.let { " ($it)" } ?: ""), color = Color.White)
                    stream != null -> key(stream, attempt) {
                        YoutubePlayerSurface(stream, positionMs, resumePlaying, touch,
                            onPlayerChanged = { activePlayer[0] = it },
                            onStarted = { hasStarted = true },
                            alreadyStarted = hasStarted,
                            onProgress = { position, duration, ended, allowStart ->
                                checkpoints.sample(position, duration, ended, allowStart, onCheckpoint)
                            },
                            onError = { code, status, at ->
                                positionMs = at
                                if (shouldTryYoutubeFallback(status, fallbackUsed, selection?.fallback != null)) fallbackUsed = true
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
private fun YoutubePlayerSurface(stream: YoutubeStream, startPositionMs: Long, startPlaying: Boolean, touch: Boolean,
                                 onPlayerChanged: (Player?) -> Unit,
                                 onStarted: () -> Unit,
                                 alreadyStarted: Boolean,
                                 onProgress: (Long, Long, Boolean, Boolean) -> Unit,
                                 onError: (String, Int?, Long) -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnError by rememberUpdatedState(onError)
    val currentOnStarted by rememberUpdatedState(onStarted)
    val currentOnProgress by rememberUpdatedState(onProgress)
    val previouslyStarted by rememberUpdatedState(alreadyStarted)
    val currentOnPlayerChanged by rememberUpdatedState(onPlayerChanged)
    val player = remember(stream) {
        // Media responses can be large and long-lived. No JSON call timeout, no ARVIO auth,
        // cookies or unrestricted redirects. Only validated HTTPS CDN redirects are allowed.
        val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .addInterceptor(YoutubeMediaRedirectInterceptor())
            .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
        val factory = DefaultMediaSourceFactory(YoutubeDirectDataSourceFactory(OkHttpDataSource.Factory(client), stream))
        android.util.Log.w("ArvioInvidious", "Native source: ${stream.height}p; separateAudio=${stream.audioUrl != null}")
        ExoPlayer.Builder(context).build().apply {
            setAudioAttributes(AudioAttributes.DEFAULT, true)
            val videoSource = factory.createMediaSource(MediaItem.fromUri(stream.videoUrl))
            val source = stream.audioUrl?.let { audio ->
                MergingMediaSource(videoSource, factory.createMediaSource(MediaItem.fromUri(audio)))
            } ?: videoSource
            setMediaSource(source, startPositionMs.coerceAtLeast(0L))
        }
    }
    // A fresh player can report position zero while preparing. Do not overwrite a saved
    // position until this surface is ready and the user actually started playback.
    var playedOnSurface by remember(player) { mutableStateOf(false) }
    fun checkpoint(allowStart: Boolean = false) {
        if (!playedOnSurface && !(previouslyStarted && player.playbackState == Player.STATE_READY)) return
        currentOnProgress(player.currentPosition.coerceAtLeast(0L), player.duration,
            player.playbackState == Player.STATE_ENDED, allowStart)
    }
    DisposableEffect(player, lifecycleOwner) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                logYoutubeState(player, "isPlaying=$isPlaying")
                if (isPlaying) {
                    playedOnSurface = true
                    currentOnStarted()
                    checkpoint(allowStart = true)
                } else checkpoint()
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                logYoutubeState(player, "state changed")
                if (playbackState == Player.STATE_ENDED) checkpoint()
            }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                logYoutubeState(player, "playWhenReady=$playWhenReady reason=$reason")
            }
            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) checkpoint()
            }
            override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
                logYoutubeState(player, "suppression=$playbackSuppressionReason")
            }
            override fun onPlayerError(error: PlaybackException) {
                val code = error.errorCodeName
                val status = generateSequence<Throwable>(error) { it.cause }.take(16)
                    .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
                    .firstOrNull()?.responseCode
                android.util.Log.w("ArvioInvidious", "Native playback failed ($code, HTTP ${status ?: "unknown"})")
                checkpoint()
                currentOnError(code, status, player.currentPosition.coerceAtLeast(0L))
            }
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                logYoutubeState(player, "lifecycle=$event")
                checkpoint()
                player.pause()
            }
        }
        player.addListener(listener)
        lifecycleOwner.lifecycle.addObserver(observer)
        currentOnPlayerChanged(player)
        player.playWhenReady = startPlaying && lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        player.prepare()
        onDispose {
            checkpoint()
            lifecycleOwner.lifecycle.removeObserver(observer)
            player.removeListener(listener)
            currentOnPlayerChanged(null)
            player.release()
        }
    }
    LaunchedEffect(player) {
        while (true) {
            delay(YOUTUBE_CHECKPOINT_INTERVAL_MS)
            if (player.isPlaying) checkpoint()
        }
    }
    // Capture the initial playback window even when no state-change callback is fired.
    LaunchedEffect(player) {
        repeat(6) { delay(5_000); logYoutubeState(player, "sample") }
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

/** No signed URLs, query strings, credentials or exception messages in diagnostic output. */
private fun logYoutubeState(player: Player, event: String) {
    val state = when (player.playbackState) {
        Player.STATE_IDLE -> "IDLE"
        Player.STATE_BUFFERING -> "BUFFERING"
        Player.STATE_READY -> "READY"
        Player.STATE_ENDED -> "ENDED"
        else -> "UNKNOWN"
    }
    android.util.Log.w("ArvioInvidious", "$event state=$state positionMs=${player.currentPosition} " +
        "bufferedMs=${player.bufferedPosition} durationMs=${player.duration} " +
        "playWhenReady=${player.playWhenReady} suppression=${player.playbackSuppressionReason}")
}

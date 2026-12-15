package com.arflix.tv.ui.screens.youtube

import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.LinearLayout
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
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
import com.arflix.tv.youtube.youtubeDeviceCapabilities
import com.arflix.tv.youtube.YoutubeSponsorBlock
import com.arflix.tv.youtube.YoutubeSponsorSegment
import com.arflix.tv.youtube.YoutubeSponsorSkipTracker
import com.arflix.tv.youtube.sponsorWindows
import com.arflix.tv.youtube.sponsorMarkers
import com.arflix.tv.youtube.YoutubeSponsorWindow
import com.arflix.tv.youtube.YoutubeSponsorSkip
import com.arflix.tv.youtube.YoutubeResume
import com.arflix.tv.youtube.YoutubeCheckpointTracker
import com.arflix.tv.youtube.YOUTUBE_CHECKPOINT_INTERVAL_MS
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
    profileId: String,
    touch: Boolean,
    onClose: () -> Unit,
    onWatchPage: () -> Unit,
    onExternalApp: () -> Unit,
    initialPositionMs: Long = 0L,
    sponsorOrigin: String = "",
    sponsorCategories: Set<String> = com.arflix.tv.youtube.defaultYoutubeSponsorCategories,
    allowComments: Boolean = false,
    onCheckpoint: (YoutubeResume, Boolean) -> Unit = { _, _ -> },
) {
    val accent = resolveAccentColor(fallback = Color.White)
    val context = LocalContext.current
    val captionState = rememberDirectfinYoutubeCaptions(provider, video)
    // Presentation preferences are device-local and independent for each profile.
    val playerPreferences = remember(context, profileId) { youtubePlaybackPreferences(context, profileId) }
    var startFullscreen by remember(playerPreferences) {
        mutableStateOf(playerPreferences.getBoolean("start_fullscreen", false))
    }
    var fullscreen by remember(provider, video.id) { mutableStateOf(startFullscreen) }
    var commentsOpen by remember(provider, video.id) { mutableStateOf(playerPreferences.getBoolean("show_comments", true)) }
    var commentsFocusRequest by remember(provider, video.id) { mutableIntStateOf(0) }
    var playerFocusRequest by remember(provider, video.id) { mutableIntStateOf(0) }
    var attempt by remember(provider, video.id) { mutableIntStateOf(0) }
    var playback by remember(provider, video.id, attempt) { mutableStateOf<YoutubePlayback?>(null) }
    var loading by remember(provider, video.id, attempt) { mutableStateOf(true) }
    var failed by remember(provider, video.id, attempt) { mutableStateOf(false) }
    var fallbackUsed by remember(provider, video.id, attempt) { mutableStateOf(false) }
    var errorCode by remember(provider, video.id, attempt) { mutableStateOf<String?>(null) }
    var forbidden by remember(provider, video.id, attempt) { mutableStateOf(false) }
    var positionMs by remember(provider, video.id) { mutableLongStateOf(initialPositionMs) }
    var sponsorSegments by remember(provider, video.id, sponsorOrigin, sponsorCategories) { mutableStateOf(emptyList<YoutubeSponsorSegment>()) }
    val sponsorTracker = remember(provider, video.id, sponsorOrigin, sponsorCategories) { YoutubeSponsorSkipTracker() }
    var sponsorAuto by remember(provider, video.id, sponsorOrigin, sponsorCategories) { mutableStateOf(true) }
    // Independent of stream preparation; never delay video startup or retry on quality changes.
    LaunchedEffect(provider, video.id, sponsorOrigin, sponsorCategories) {
        if (sponsorCategories.isEmpty() || video.live) return@LaunchedEffect
        val directfinSponsor = (provider as? com.arflix.tv.youtube.InvidiousYoutubeProvider)?.directfinSponsorBlock
        if (directfinSponsor == null && sponsorOrigin.isBlank()) return@LaunchedEffect
        try {
            sponsorSegments = if (directfinSponsor != null) directfinSponsor.segments(video.id, sponsorCategories)
                else YoutubeSponsorBlock(sponsorOrigin).segments(video.id, sponsorCategories)
        }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            // Exception messages can contain URLs, response data or credentials. Log only types.
            val causes = generateSequence<Throwable>(e) { it.cause }.take(6)
                .joinToString(" -> ") { it.javaClass.simpleName }
            android.util.Log.w("ArvioInvidious", "SponsorBlock lookup unavailable ($causes); playing normally")
        }
    }
    val checkpoints = remember(provider, video.id) { YoutubeCheckpointTracker(video.durationSeconds?.toLong()?.times(1000L)) }
    var hasStarted by remember(provider, video.id) { mutableStateOf(false) }
    var quality by remember(provider, video.id) {
        mutableStateOf(readYoutubeDefaultQuality(playerPreferences))
    }
    var defaultQualityApplied by remember(provider, video.id) { mutableStateOf(false) }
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
        try {
            val capabilities = withContext(Dispatchers.Default) { youtubeDeviceCapabilities(context) }
            val resolved = withContext(Dispatchers.Default) { provider.playback(video, capabilities) }
            // Apply the device's preferred resolution once, never overwrite a session choice on retry.
            if (!defaultQualityApplied) {
                quality = chooseYoutubeDefaultQuality(quality, resolved.qualities)
                defaultQualityApplied = true
            } else if (quality?.let { it !in resolved.qualities } == true) quality = null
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
    // Keep the ordinary controls available on loading/error screens, including live failures.
    val hasPlayableSurface = stream != null && !loading && !failed
    val immersive = fullscreen && hasPlayableSurface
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
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false,
            decorFitsSystemWindows = false),
    ) {
        YoutubeImmersiveWindow(immersive)
        // Only change layout/chrome, never the key of the player or its AndroidView.
        Column(
            Modifier.fillMaxSize().background(Color.Black).then(
                if (immersive) Modifier else Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(12.dp)
            ),
            verticalArrangement = Arrangement.spacedBy(if (immersive) 0.dp else 8.dp),
        ) {
            if (!hasPlayableSurface) {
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
                    if (initialPositionMs > 0L && stream != null && !stream.isLive && !loading && !failed) {
                        YoutubeButton(stringResource(R.string.invidious_restart_video), accent) {
                            activePlayer[0]?.seekTo(0L)
                        }
                    }
                    YoutubeButton(stringResource(if (startFullscreen) R.string.invidious_fullscreen_auto_on else R.string.invidious_fullscreen_auto_off), accent) {
                        startFullscreen = !startFullscreen
                        playerPreferences.edit().putBoolean("start_fullscreen", startFullscreen).apply()
                    }
                    YoutubeButton(stringResource(R.string.invidious_player_watch_page), accent, onClick = onWatchPage)
                    Box(Modifier.focusRequester(externalFocus)) {
                        YoutubeButton(stringResource(R.string.youtube_open_app), accent, onClick = onExternalApp)
                    }
                }
                if (stream != null && !failed && !loading) {
                    val format = if (stream.isLive) stringResource(R.string.invidious_live_auto)
                        else stream.videoCodec.substringBefore('.').uppercase() + " / " + stream.audioCodec.substringBefore('.').uppercase() +
                            (if (stream.hdr) " · HDR" else "")
                    Text(format, color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                }
                if (qualityOpen && qualities.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        YoutubeButton((if (quality == null) "✓ " else "") + stringResource(R.string.invidious_quality_auto), accent) { selectQuality(null) }
                        qualities.forEach { height ->
                            YoutubeButton((if (quality == height) "✓ " else "") + stringResource(R.string.invidious_quality_resolution, height), accent) { selectQuality(height) }
                        }
                    }
                }
            }
            // The quality row is removed on selection. Return TV focus to the surviving button.
            LaunchedEffect(qualityOpen, restoreQualityFocus) {
                if (!qualityOpen && restoreQualityFocus) {
                    if (!touch && !hasPlayableSurface && qualities.isNotEmpty()) {
                        withFrameNanos { }
                        runCatching { qualityFocus.requestFocus() }
                    }
                    restoreQualityFocus = false
                }
            }
            // Keep the player in a stable composition slot when the panel is shown or resized.
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                val showComments = allowComments && commentsOpen && !immersive && hasPlayableSurface && !video.live && stream?.isLive != true
                val wide = maxWidth >= 840.dp && maxHeight >= 300.dp
                val sideWidth = if (showComments && wide) (maxWidth * 0.32f).coerceIn(280.dp, 420.dp) else 0.dp
                val bottomHeight = if (showComments && !wide) maxHeight * 0.45f else 0.dp
                Box(Modifier.fillMaxSize().padding(end = sideWidth, bottom = bottomHeight), contentAlignment = Alignment.Center) {
                when {
                    loading -> CircularProgressIndicator(color = accent)
                    forbidden -> Text(stringResource(R.string.invidious_player_forbidden), color = Color.White)
                    failed -> Text(stringResource(if (video.live) R.string.invidious_live_unavailable else R.string.invidious_player_failed) +
                        (errorCode?.let { " ($it)" } ?: ""), color = Color.White)
                    stream != null -> key(stream, attempt) {
                        YoutubePlayerSurface(stream, positionMs, resumePlaying, touch,
                            onPlayerChanged = { activePlayer[0] = it },
                            onStarted = { hasStarted = true },
                            alreadyStarted = hasStarted,
                            sponsorSegments = sponsorSegments,
                            sponsorTracker = sponsorTracker,
                            sponsorAuto = sponsorAuto,
                            onSponsorAutoChanged = { sponsorAuto = it },
                            accent = accent,
                            fullscreen = immersive,
                            videoTitle = video.title,
                            playerFocusRequest = playerFocusRequest,
                            captionState = captionState,
                            options = { dismiss ->
                                if (!stream.isLive) DirectfinYoutubeCaptionOptions(captionState, accent)
                                if (allowComments && !video.live && !stream.isLive) {
                                    YoutubeButton(stringResource(R.string.invidious_comments_show), accent) {
                                        commentsOpen = true
                                        fullscreen = false
                                        commentsFocusRequest++
                                        dismiss()
                                    }
                                    if (showComments) YoutubeButton(stringResource(R.string.invidious_comments_hide), accent) {
                                        commentsOpen = false
                                        dismiss()
                                    }
                                }
                                if (qualities.isNotEmpty()) {
                                    val qualityLabel = quality?.let { stringResource(R.string.invidious_quality_resolution, it) }
                                        ?: stream.height.takeIf { it > 0 }?.let { stringResource(R.string.invidious_quality_auto_resolution, it) }
                                        ?: stringResource(R.string.invidious_quality_auto)
                                    Text(stringResource(R.string.invidious_quality_label, qualityLabel), color = Color.White)
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        YoutubeButton((if (quality == null) "✓ " else "") + stringResource(R.string.invidious_quality_auto), accent) { dismiss(); selectQuality(null) }
                                        qualities.forEach { height ->
                                            YoutubeButton((if (quality == height) "✓ " else "") + stringResource(R.string.invidious_quality_resolution, height), accent) { dismiss(); selectQuality(height) }
                                        }
                                    }
                                }
                                if (!stream.isLive) YoutubeButton(stringResource(R.string.invidious_restart_video), accent) {
                                    activePlayer[0]?.seekTo(0L)
                                    dismiss()
                                }
                                YoutubeButton(stringResource(if (startFullscreen) R.string.invidious_fullscreen_auto_on else R.string.invidious_fullscreen_auto_off), accent) {
                                    startFullscreen = !startFullscreen
                                    playerPreferences.edit().putBoolean("start_fullscreen", startFullscreen).apply()
                                }
                            },
                            externalOptions = {
                                YoutubeButton(stringResource(R.string.invidious_player_close), accent, onClick = onClose)
                                YoutubeButton(stringResource(R.string.invidious_player_watch_page), accent, onClick = onWatchPage)
                                YoutubeButton(stringResource(R.string.youtube_open_app), accent, onClick = onExternalApp)
                            },
                            onFullscreenChanged = { requested ->
                                fullscreen = requested
                                if (requested) qualityOpen = false
                            },
                            onProgress = { position, duration, ended, allowStart ->
                                if (!stream.isLive) checkpoints.sample(position, duration, ended, allowStart, onCheckpoint)
                            },
                            onError = { code, status, at ->
                                positionMs = if (stream.isLive) 0L else at
                                if (shouldTryYoutubeFallback(status, fallbackUsed, selection?.fallback != null)) fallbackUsed = true
                                else {
                                    forbidden = status == 403
                                    errorCode = code
                                    fullscreen = false
                                    failed = true
                                }
                            })
                    }
                }
                }
                if (showComments) YoutubeCommentsPanel(
                    provider = provider, video = video, accent = accent, touch = touch,
                    focusRequest = commentsFocusRequest,
                    onReturn = { playerFocusRequest++ },
                    onHide = { commentsOpen = false; playerFocusRequest++ },
                    modifier = if (wide) Modifier.align(Alignment.CenterEnd).width(sideWidth).fillMaxHeight()
                    else Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(bottomHeight),
                )
            }
            LaunchedEffect(failed, forbidden, video.live, touch) {
                if (!touch && failed) {
                    withFrameNanos { }
                    runCatching { if (forbidden || video.live || stream?.isLive == true) externalFocus.requestFocus() else retryFocus.requestFocus() }
                }
            }
            LaunchedEffect(touch, hasPlayableSurface, failed) {
                if (!touch && !hasPlayableSurface && !failed) {
                    withFrameNanos { }
                    runCatching { closeFocus.requestFocus() }
                }
            }
        }
    }
}

/** Hide system bars on the dialog window only; restore its previous visibility on exit. */
@Composable
private fun YoutubeImmersiveWindow(fullscreen: Boolean) {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window
    DisposableEffect(window, fullscreen) {
        if (window == null || !fullscreen) {
            onDispose { }
        } else {
            val decor = window.decorView
            val insets = ViewCompat.getRootWindowInsets(decor)
            val status = WindowInsetsCompat.Type.statusBars()
            val navigation = WindowInsetsCompat.Type.navigationBars()
            val visibleStatus = insets?.isVisible(status) ?: true
            val visibleNavigation = insets?.isVisible(navigation) ?: true
            val controller = WindowCompat.getInsetsController(window, decor)
            val previousBehavior = controller.systemBarsBehavior
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(status or navigation)
            onDispose {
                controller.systemBarsBehavior = previousBehavior
                if (visibleStatus) controller.show(status) else controller.hide(status)
                if (visibleNavigation) controller.show(navigation) else controller.hide(navigation)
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
                                 sponsorSegments: List<YoutubeSponsorSegment>,
                                 sponsorTracker: YoutubeSponsorSkipTracker,
                                 sponsorAuto: Boolean,
                                 onSponsorAutoChanged: (Boolean) -> Unit,
                                 accent: Color,
                                 fullscreen: Boolean,
                                 videoTitle: String,
                                 playerFocusRequest: Int,
                                 captionState: DirectfinYoutubeCaptionState?,
                                 options: @Composable (() -> Unit) -> Unit,
                                 externalOptions: @Composable () -> Unit,
                                 onFullscreenChanged: (Boolean) -> Unit,
                                 onProgress: (Long, Long, Boolean, Boolean) -> Unit,
                                 onError: (String, Int?, Long) -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnError by rememberUpdatedState(onError)
    val currentOnStarted by rememberUpdatedState(onStarted)
    val currentOnProgress by rememberUpdatedState(onProgress)
    val previouslyStarted by rememberUpdatedState(alreadyStarted)
    val currentOnPlayerChanged by rememberUpdatedState(onPlayerChanged)
    val currentOnFullscreenChanged by rememberUpdatedState(onFullscreenChanged)
    val player = remember(stream) {
        // Media responses can be large and long-lived. No JSON call timeout, no ARVIO auth,
        // cookies or unrestricted redirects. Only validated HTTPS CDN redirects are allowed.
        val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .addInterceptor(YoutubeMediaRedirectInterceptor(stream.isLive, stream.proxyOrigin))
            .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
        val httpFactory = OkHttpDataSource.Factory(client)
        val factory = DefaultMediaSourceFactory(if (stream.isLive || stream.proxyOrigin != null) httpFactory else YoutubeDirectDataSourceFactory(httpFactory, stream))
        android.util.Log.d("ArvioInvidious", "Native source: ${stream.height}p; codec=${stream.videoCodec.substringBefore('.')}; hdr=${stream.hdr}; live=${stream.isLive}; separateAudio=${stream.audioUrl != null}")
        ExoPlayer.Builder(context).build().apply {
            setAudioAttributes(AudioAttributes.DEFAULT, true)
            val mediaItem = if (stream.isLive) MediaItem.Builder().setUri(stream.videoUrl)
                .setMimeType(MimeTypes.APPLICATION_M3U8).build() else MediaItem.fromUri(stream.videoUrl)
            val videoSource = factory.createMediaSource(mediaItem)
            val source = stream.audioUrl?.let { audio ->
                MergingMediaSource(videoSource, factory.createMediaSource(MediaItem.fromUri(audio)))
            } ?: videoSource
            if (stream.isLive) setMediaSource(source) else setMediaSource(source, startPositionMs.coerceAtLeast(0L))
        }
    }
    // A fresh player can report position zero while preparing. Do not overwrite a saved
    // position until this surface is ready and the user actually started playback.
    var playedOnSurface by remember(player) { mutableStateOf(false) }
    val nativeView = remember(player) { arrayOfNulls<PlayerView>(1) }
    var lastPlayerFocusRequest by remember(player) { mutableIntStateOf(playerFocusRequest) }
    LaunchedEffect(playerFocusRequest) {
        if (!touch && playerFocusRequest != lastPlayerFocusRequest) {
            lastPlayerFocusRequest = playerFocusRequest
            withFrameNanos { }
            nativeView[0]?.requestFocus()
        }
    }
    fun checkpoint(allowStart: Boolean = false) {
        if (!playedOnSurface && !(previouslyStarted && player.playbackState == Player.STATE_READY)) return
        currentOnProgress(player.currentPosition.coerceAtLeast(0L), player.duration,
            player.playbackState == Player.STATE_ENDED, allowStart)
    }
    DisposableEffect(player, lifecycleOwner) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    if (!playedOnSurface) {
                        // Start without the controller; restore normal automatic pause/end controls
                        // only after playback begins, without stealing focus on TV.
                        nativeView[0]?.let { view ->
                            view.controllerAutoShow = true
                            view.hideController()
                        }
                    }
                    playedOnSurface = true
                    currentOnStarted()
                    checkpoint(allowStart = true)
                } else checkpoint()
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) checkpoint()
            }
            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) checkpoint()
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
    // UI and seeking run on the player's application thread. Only the duration-dependent
    // validated windows are displayed; the tracker survives quality/fallback changes.
    var sponsorDuration by remember(player, sponsorSegments) { mutableLongStateOf(0L) }
    var activeSponsor by remember(player, sponsorSegments) { mutableStateOf<YoutubeSponsorWindow?>(null) }
    var lastSponsorSkip by remember(player, sponsorTracker) { mutableStateOf(sponsorTracker.lastSkip) }
    var sponsorCanSeek by remember(player) { mutableStateOf(false) }
    val markers = remember(sponsorSegments, sponsorDuration) { sponsorMarkers(sponsorSegments, sponsorDuration) }
    val windows = remember(sponsorSegments, sponsorDuration) { sponsorWindows(sponsorSegments, sponsorDuration) }
    val currentSponsorAuto by rememberUpdatedState(sponsorAuto)
    val sponsorFocus = remember { FocusRequester() }
    fun seekSponsor(automatic: Boolean, available: List<YoutubeSponsorWindow>) {
        if (stream.isLive || !player.isCurrentMediaItemSeekable || player.duration <= 0L ||
            player.playbackState != Player.STATE_READY || !player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)) return
        val skip = sponsorTracker.skip(player.currentPosition, available, automatic) ?: return
        lastSponsorSkip = skip
        activeSponsor = null
        player.seekTo(skip.window.endMs.coerceAtMost(player.duration))
    }
    LaunchedEffect(player, sponsorSegments, sponsorTracker) {
        if (stream.isLive || sponsorSegments.isEmpty()) return@LaunchedEffect
        var duration = Long.MIN_VALUE
        var available = emptyList<YoutubeSponsorWindow>()
        while (true) {
            val canSeek = player.duration > 0L && player.isCurrentMediaItemSeekable &&
                player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)
            sponsorCanSeek = canSeek && (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_ENDED)
            val nextDuration = if (canSeek) player.duration else 0L
            if (duration != nextDuration) {
                duration = nextDuration
                sponsorDuration = duration
                available = sponsorWindows(sponsorSegments, duration)
            }
            activeSponsor = if (sponsorCanSeek && player.playbackState == Player.STATE_READY)
                sponsorTracker.activeWindow(player.currentPosition, available) else null
            if (currentSponsorAuto && player.isPlaying) seekSponsor(true, available)
            delay(200L)
        }
    }
    var optionsOpen by remember(player) { mutableStateOf(false) }
    var restoreOptionsFocus by remember(player) { mutableStateOf(false) }
    val nativeOptions = remember(player) { arrayOfNulls<View>(1) }
    val menuFocus = remember { FocusRequester() }
    // Render through the PlayerView subtitle surface, not a new media source.
    val captionSubtitle = captionState?.subtitle
    LaunchedEffect(player, captionState, captionSubtitle) {
        if (captionState == null) return@LaunchedEffect
        try {
            if (captionSubtitle == null) {
                nativeView[0]?.subtitleView?.setCues(emptyList())
                return@LaunchedEffect
            }
            while (true) {
                val cues = if (player.playbackState == Player.STATE_READY && !stream.isLive)
                    captionSubtitle.getCues(player.currentPosition.coerceAtLeast(0L) * 1000L) else emptyList()
                nativeView[0]?.subtitleView?.setCues(cues)
                delay(150L)
            }
        } finally { nativeView[0]?.subtitleView?.setCues(emptyList()) }
    }
    fun dismissOptions() {
        optionsOpen = false
        restoreOptionsFocus = true
    }
    LaunchedEffect(optionsOpen, restoreOptionsFocus) {
        if (!optionsOpen && restoreOptionsFocus) {
            withFrameNanos { }
            nativeView[0]?.showController()
            if (!touch) nativeOptions[0]?.post { nativeOptions[0]?.requestFocus() }
            restoreOptionsFocus = false
        }
    }
    val skippedMarkers = remember(markers, windows, lastSponsorSkip) {
        markers.filter { marker -> windows.any { window ->
            marker.startMs >= window.startMs && marker.endMs <= window.endMs && sponsorTracker.wasSkipped(window)
        } }.toSet()
    }
    var showSkipNotice by remember(player) { mutableStateOf(false) }
    LaunchedEffect(lastSponsorSkip) {
        showSkipNotice = lastSponsorSkip != null
        if (showSkipNotice) { delay(3_000); showSkipNotice = false }
    }
    Box(Modifier.fillMaxSize()) {
        AndroidView(
            factory = { ctx ->
                (LayoutInflater.from(ctx).inflate(R.layout.arvio_youtube_player, null, false) as PlayerView).apply {
                    nativeView[0] = this
                    useController = true
                    controllerAutoShow = playedOnSurface || player.isPlaying
                    setShowNextButton(false)
                    setShowPreviousButton(false)
                    setShowFastForwardButton(true)
                    setShowRewindButton(true)
                    setFullscreenButtonClickListener { requested -> currentOnFullscreenChanged(requested) }
                    // Add to Media3's own controller so the button follows its show/hide animation.
                    // Keep the stock gear (audio, speed etc.) unchanged.
                    findViewById<LinearLayout>(androidx.media3.ui.R.id.exo_top_controls)?.let { top ->
                        val size = (48 * ctx.resources.displayMetrics.density).toInt()
                        val pad = (12 * ctx.resources.displayMetrics.density).toInt()
                        val button = ImageButton(ctx).apply {
                            id = View.generateViewId()
                            contentDescription = ctx.getString(R.string.invidious_player_options)
                            setImageResource(R.drawable.arvio_youtube_options)
                            setPadding(pad, pad, pad, pad)
                            setBackgroundResource(R.drawable.arvio_youtube_options_background)
                            isFocusable = true
                            isClickable = true
                            setOnClickListener { optionsOpen = true }
                        }
                        top.addView(button, LinearLayout.LayoutParams(size, size))
                        nativeOptions[0] = button
                    }
                    this.player = player
                    hideController()
                    if (!touch) {
                        // Focus the player itself while controls are hidden. Media3 reveals
                        // its controls on D-pad input; don't preselect the gear at startup.
                        descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
                        isFocusable = true
                        post { requestFocus() }
                    }
                }
            },
            update = {
                it.player = player
                it.setFullscreenButtonState(fullscreen)
                it.findViewById<YoutubeSponsorTimeBar>(androidx.media3.ui.R.id.exo_progress)
                    ?.setSponsorSegments(markers, skippedMarkers)
            },
            onRelease = { it.player = null; nativeOptions[0] = null; nativeView[0] = null },
            modifier = Modifier.fillMaxSize(),
        )
        if (showSkipNotice && !optionsOpen) lastSponsorSkip?.let { skip ->
            val seconds = ((skip.window.endMs - skip.fromMs + 999L) / 1000L).coerceAtLeast(1L)
            Text(stringResource(R.string.invidious_sb_skipped, seconds), color = Color.White,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 56.dp, start = 12.dp, end = 12.dp)
                    .background(Color.Black.copy(alpha = 0.8f)).padding(8.dp))
        }
    }
    if (optionsOpen) {
        Dialog(onDismissRequest = ::dismissOptions, properties = DialogProperties(dismissOnClickOutside = true)) {
            Column(Modifier.fillMaxWidth().heightIn(max = 480.dp).background(Color(0xFF181818))
                .verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.invidious_player_options), color = Color.White, style = MaterialTheme.typography.titleLarge)
                Text(videoTitle, color = Color.LightGray, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val format = if (stream.isLive) stringResource(R.string.invidious_live_auto)
                    else stream.videoCodec.substringBefore('.').uppercase() + " / " + stream.audioCodec.substringBefore('.').uppercase() +
                        (if (stream.hdr) " · HDR" else "")
                Text(format, color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                Box(Modifier.focusRequester(menuFocus)) {
                    YoutubeButton(stringResource(R.string.invidious_player_options_done), accent, onClick = ::dismissOptions)
                }
                options(::dismissOptions)
                if (markers.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        markers.map { it.category }.distinct().forEach { category ->
                            val label = when (category) {
                                "selfpromo" -> R.string.invidious_sb_selfpromo
                                "interaction" -> R.string.invidious_sb_interaction
                                "intro" -> R.string.invidious_sb_intro
                                "outro" -> R.string.invidious_sb_outro
                                "preview" -> R.string.invidious_sb_preview
                                "filler" -> R.string.invidious_sb_filler
                                "music_offtopic" -> R.string.invidious_sb_music
                                else -> R.string.invidious_sb_sponsor
                            }
                            Text(stringResource(label), color = Color(sponsorCategoryMarkerColor(category)), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    YoutubeSponsorControls(markers.size, sponsorAuto, onSponsorAutoChanged,
                        activeSponsor, lastSponsorSkip, sponsorCanSeek, sponsorFocus, accent,
                        onManualSkip = {
                            if (!touch) runCatching { sponsorFocus.requestFocus() }
                            seekSponsor(false, sponsorWindows(sponsorSegments, player.duration))
                        },
                        onUndo = {
                            if (!touch) runCatching { sponsorFocus.requestFocus() }
                            if (!stream.isLive && sponsorCanSeek && player.isCurrentMediaItemSeekable &&
                                (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_ENDED) &&
                                player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)) {
                                sponsorTracker.undo(player.duration)?.let { player.seekTo(it) }
                                lastSponsorSkip = sponsorTracker.lastSkip
                            }
                        })
                }
                externalOptions()
            }
            LaunchedEffect(Unit) {
                if (!touch) { withFrameNanos { }; runCatching { menuFocus.requestFocus() } }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun YoutubeSponsorControls(
    segmentCount: Int, auto: Boolean, onAutoChanged: (Boolean) -> Unit,
    active: YoutubeSponsorWindow?, lastSkip: YoutubeSponsorSkip?, canSeek: Boolean,
    autoFocus: FocusRequester, accent: Color, onManualSkip: () -> Unit, onUndo: () -> Unit,
) {
    // This content now lives in the in-player options dialog, including in fullscreen.
    val status = if (lastSkip != null) {
        val seconds = ((lastSkip.window.endMs - lastSkip.fromMs + 999L) / 1000L).coerceAtLeast(1L)
        stringResource(R.string.invidious_sb_skipped, seconds)
    } else if (active != null) stringResource(R.string.invidious_sb_segment_available)
    else stringResource(R.string.invidious_sb_segments_available, segmentCount)
    Text(status, color = Color.LightGray, style = MaterialTheme.typography.bodySmall,
        maxLines = 1, overflow = TextOverflow.Ellipsis)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.focusRequester(autoFocus)) {
            YoutubeButton(stringResource(if (auto) R.string.invidious_sb_auto_on else R.string.invidious_sb_auto_off), accent) { onAutoChanged(!auto) }
        }
        YoutubeButton(stringResource(R.string.invidious_sb_manual_skip), accent, enabled = canSeek && active != null, onClick = onManualSkip)
        YoutubeButton(stringResource(R.string.invidious_sb_undo), accent, enabled = canSeek && lastSkip != null, onClick = onUndo)
    }
}

package com.arflix.tv.ui.screens.youtube

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.media3.extractor.text.Subtitle
import androidx.media3.extractor.text.webvtt.WebvttParser
import com.arflix.tv.R
import com.arflix.tv.youtube.DirectfinYoutubeCaption
import com.arflix.tv.youtube.InvidiousYoutubeProvider
import com.arflix.tv.youtube.YoutubeProvider
import com.arflix.tv.youtube.YoutubeVideo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/** In-memory selection belongs to the video/provider, not the current quality or stream. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class DirectfinYoutubeCaptionState {
    var tracks by mutableStateOf<List<DirectfinYoutubeCaption>?>(null)
    var selected by mutableStateOf<DirectfinYoutubeCaption?>(null)
        private set
    var subtitle by mutableStateOf<Subtitle?>(null)
    var listFailed by mutableStateOf(false)
    var trackFailed by mutableStateOf(false)
    var listAttempt by mutableIntStateOf(0)
    var trackAttempt by mutableIntStateOf(0)

    fun select(track: DirectfinYoutubeCaption?) {
        if (selected == track && !trackFailed) return
        subtitle = null
        trackFailed = false
        selected = track
        trackAttempt++
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
internal fun rememberDirectfinYoutubeCaptions(provider: YoutubeProvider, video: YoutubeVideo): DirectfinYoutubeCaptionState? {
    val client = (provider as? InvidiousYoutubeProvider)?.directfinCaptions ?: return null
    if (video.live) return null
    val state = remember(provider, video.id) { DirectfinYoutubeCaptionState() }
    LaunchedEffect(client, video.id, state.listAttempt) {
        state.listFailed = false
        try { state.tracks = client.tracks(video.id) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { state.listFailed = true }
    }
    LaunchedEffect(client, video.id, state.selected, state.trackAttempt) {
        val track = state.selected ?: return@LaunchedEffect
        val attempt = state.trackAttempt
        state.subtitle = null
        state.trackFailed = false
        try {
            val bytes = client.vtt(video.id, track)
            val parsed = withContext(Dispatchers.Default) {
                // Parse the entire bounded VTT before touching the renderer. Subtitle is
                // Media3's legacy timed-cue lookup API, supported by the pinned dependency.
                WebvttParser().parseToLegacySubtitle(bytes, 0, bytes.size).also {
                    if (it.eventTimeCount == 0) throw IOException("No subtitle cues")
                }
            }
            if (state.selected == track && state.trackAttempt == attempt) state.subtitle = parsed
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) {
            if (state.selected == track && state.trackAttempt == attempt) state.trackFailed = true
        }
    }
    return state
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DirectfinYoutubeCaptionOptions(state: DirectfinYoutubeCaptionState?, accent: Color) {
    if (state == null) return
    Text(stringResource(R.string.directfin_captions_title), color = Color.White)
    when {
        state.listFailed -> {
            Text(stringResource(R.string.directfin_captions_failed), color = Color.LightGray)
            YoutubeButton(stringResource(R.string.youtube_retry), accent) { state.listAttempt++ }
        }
        state.tracks == null -> Text(stringResource(R.string.directfin_captions_loading), color = Color.LightGray)
        state.tracks!!.isEmpty() -> Text(stringResource(R.string.directfin_captions_empty), color = Color.LightGray)
        else -> {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                YoutubeButton((if (state.selected == null) "✓ " else "") + stringResource(R.string.directfin_captions_off), accent) { state.select(null) }
                state.tracks.orEmpty().forEach { track ->
                    YoutubeButton((if (state.selected == track) "✓ " else "") + track.label, accent) { state.select(track) }
                }
            }
            if (state.trackFailed) {
                Text(stringResource(R.string.directfin_captions_failed), color = Color.LightGray)
                YoutubeButton(stringResource(R.string.youtube_retry), accent) { state.trackFailed = false; state.trackAttempt++ }
            } else if (state.selected != null && state.subtitle == null) {
                Text(stringResource(R.string.directfin_captions_loading), color = Color.LightGray)
            }
        }
    }
}

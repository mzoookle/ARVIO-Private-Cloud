package com.arflix.tv.ui.screens.youtube

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.arflix.tv.R
import com.arflix.tv.ui.skin.resolveAccentColor
import com.arflix.tv.youtube.DirectfinYoutubeHistory
import com.arflix.tv.youtube.YoutubeResume
import com.arflix.tv.youtube.YoutubeVideo
import com.arflix.tv.youtube.resumeStartMs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

private data class ResumeGateState(val position: Long, val canWrite: Boolean)

/** Never fetch account progress for inherited children or standalone providers. */
@Composable
internal fun YoutubeResumeGate(
    history: DirectfinYoutubeHistory?,
    video: YoutubeVideo,
    localPosition: Long,
    onClose: () -> Unit,
    onLocalCheckpoint: (YoutubeResume, Boolean) -> Unit,
    content: @Composable (Long, (YoutubeResume, Boolean) -> Unit) -> Unit,
) = key(history, video.id) {
    if (history == null) {
        content(localPosition, onLocalCheckpoint)
    } else if (video.live) {
        // Existing native tracker excludes live playback from resume history.
        content(0L) { _, _ -> }
    } else {
        val app = LocalContext.current.applicationContext
        val notifyFailure: () -> Unit = {
            Toast.makeText(app, R.string.directfin_progress_failed, Toast.LENGTH_SHORT).show()
        }
        val state by produceState<ResumeGateState?>(null, history, video.id) {
            value = try {
                val result = withTimeoutOrNull(5000L) {
                    video.copy(resume = history.readProgress(video.id)).resumeStartMs()
                }
                if (result == null) {
                    notifyFailure(); ResumeGateState(0L, false)
                } else ResumeGateState(result, true)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { notifyFailure(); ResumeGateState(0L, false) }
        }
        val loaded = state
        if (loaded == null) {
            Dialog(onDismissRequest = onClose) {
                Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator()
                    Text(stringResource(R.string.directfin_progress_loading))
                    YoutubeButton(stringResource(R.string.invidious_player_close),
                        resolveAccentColor(fallback = Color.White), onClick = onClose)
                }
            }
        } else if (!loaded.canWrite) {
            // Do not overwrite an unknown remote position after a failed read.
            content(0L) { _, _ -> }
        } else {
            val session = remember(history, video.id) { history.playbackSession(video.id, notifyFailure) }
            content(loaded.position) { resume, first -> session.checkpoint(resume, first) }
        }
    }
}

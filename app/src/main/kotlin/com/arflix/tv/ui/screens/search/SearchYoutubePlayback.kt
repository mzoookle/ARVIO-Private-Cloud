package com.arflix.tv.ui.screens.search

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.arflix.tv.R
import com.arflix.tv.ui.screens.youtube.YoutubeNativePlayerDialog
import com.arflix.tv.ui.screens.youtube.YoutubeButton
import com.arflix.tv.ui.skin.resolveAccentColor
import com.arflix.tv.youtube.YoutubeLibrary
import com.arflix.tv.youtube.YoutubeLibraryStore
import com.arflix.tv.youtube.YoutubeProvider
import com.arflix.tv.youtube.YoutubeVideo
import com.arflix.tv.youtube.defaultYoutubeSponsorCategories
import com.arflix.tv.youtube.resumeStartMs
import com.arflix.tv.youtube.youtubeExternalUrl
import com.arflix.tv.youtube.profileYoutubeSponsorOrigin
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect

/** Opens the same native player and profile history used by the dedicated YouTube tab. */
@Composable
internal fun SearchYoutubePlayback(
    provider: YoutubeProvider,
    video: YoutubeVideo,
    profileId: String,
    touch: Boolean,
    allowComments: Boolean,
    onClose: () -> Unit,
) = key(provider, video.id, profileId) {
    val context = LocalContext.current
    val remoteHistory = (provider as? com.arflix.tv.youtube.InvidiousYoutubeProvider)?.accountHistory
        ?.takeIf { allowComments && it.profileId == profileId }
    val store = remember(context.applicationContext, profileId) { YoutubeLibraryStore(context, profileId) }
    val library by produceState<YoutubeLibrary?>(initialValue = null, key1 = store) {
        store.library.catch {
            android.util.Log.w("ArvioInvidious", "Could not load YouTube playback history")
            emit(YoutubeLibrary())
        }.collect { value = it }
    }
    val sponsorOrigin by remember(context.applicationContext, profileId, allowComments) {
        profileYoutubeSponsorOrigin(context, profileId.takeIf { allowComments }).catch { emit("") }
    }.collectAsState(initial = "")
    fun openExternal(url: String, chooser: Boolean) {
        onClose()
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            context.startActivity(if (chooser) Intent.createChooser(intent, context.getString(R.string.youtube_choose_app)) else intent)
        } catch (_: Exception) {
            Toast.makeText(context, R.string.youtube_open_failed, Toast.LENGTH_SHORT).show()
        }
    }
    val loaded = library
    if (loaded == null) {
        Dialog(onDismissRequest = onClose) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CircularProgressIndicator()
                Text(video.title)
                YoutubeButton(stringResource(R.string.invidious_player_close), resolveAccentColor(fallback = androidx.compose.ui.graphics.Color.White), onClick = onClose)
            }
        }
    } else {
        // Directfin currently stores IDs, not positions; never resume from another backend's library.
        val initialPosition = remember(video.id) { if (remoteHistory != null) 0L else loaded.history.firstOrNull { it.id == video.id }?.resumeStartMs() ?: 0L }
        YoutubeNativePlayerDialog(
            provider = provider,
            video = video,
            profileId = profileId,
            touch = touch,
            onClose = onClose,
            onWatchPage = { openExternal(provider.watchUrl(video), false) },
            onExternalApp = { openExternal(youtubeExternalUrl(video), true) },
            initialPositionMs = initialPosition,
            sponsorOrigin = sponsorOrigin,
            allowComments = allowComments,
            sponsorCategories = loaded.sponsorCategories ?: defaultYoutubeSponsorCategories,
            onCheckpoint = { resume, first ->
                if (remoteHistory == null) store.recordPlayback(video, resume, first)
                else if (first) remoteHistory.recordStarted(video.id) {
                    Toast.makeText(context.applicationContext, R.string.directfin_history_write_failed, Toast.LENGTH_SHORT).show()
                }
            },
        )
    }
}

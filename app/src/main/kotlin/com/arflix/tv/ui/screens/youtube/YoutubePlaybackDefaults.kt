package com.arflix.tv.ui.screens.youtube

import com.arflix.tv.youtube.YoutubeSettingsSync
import kotlinx.coroutines.launch
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.arflix.tv.R
import com.arflix.tv.youtube.youtubeSponsorCategories
import com.arflix.tv.youtube.canonicalSponsorCategories

private val defaultHeights = listOf(2160, 1440, 1080, 720, 480, 360, 240, 144)
internal fun youtubePlaybackPreferences(context: Context, profileId: String): SharedPreferences {
    require(profileId.isNotBlank())
    val app = context.applicationContext
    // Encode the identifier rather than interpolating an arbitrary profile ID into a filename.
    val suffix = android.util.Base64.encodeToString(profileId.toByteArray(Charsets.UTF_8),
        android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
    val scoped = app.getSharedPreferences("arvio_youtube_player_profile_$suffix", Context.MODE_PRIVATE)
    if (!scoped.getBoolean("profile_migrated_v1", false)) {
        val legacy = app.getSharedPreferences("arvio_youtube_player", Context.MODE_PRIVATE)
        scoped.edit().putBoolean("start_fullscreen", legacy.getBoolean("start_fullscreen", false))
            .putBoolean("show_comments", legacy.getBoolean("show_comments", true))
            .putInt("default_quality_height", legacy.getInt("default_quality_height", 0))
            .putBoolean("profile_migrated_v1", true).apply()
    }
    return scoped
}

internal fun readYoutubeDefaultQuality(prefs: SharedPreferences): Int? =
    prefs.getInt("default_quality_height", 0).takeIf { it in defaultHeights }

/** Prefer the requested height, or the best available lower resolution; otherwise Auto. */
internal fun chooseYoutubeDefaultQuality(preferred: Int?, available: Iterable<Int>): Int? =
    preferred?.let { height -> available.filter { it > 0 && it <= height }.maxOrNull() }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun YoutubePlaybackDefaultsDialog(touch: Boolean, accent: Color, profileId: String, allowComments: Boolean = true,
                                           sponsorCategories: Set<String>? = null,
                                           onSponsorCategoriesSave: (Set<String>) -> Unit = {},
                                           onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember(context, profileId) { youtubePlaybackPreferences(context, profileId) }
    var fullscreen by remember { mutableStateOf(prefs.getBoolean("start_fullscreen", false)) }
    var comments by remember { mutableStateOf(prefs.getBoolean("show_comments", true)) }
    var quality by remember { mutableStateOf(readYoutubeDefaultQuality(prefs)) }
    var selectedCategories by remember(sponsorCategories) { mutableStateOf(sponsorCategories.orEmpty()) }
    val firstFocus = remember { FocusRequester() }
    YoutubeAlertDialog(accent = accent, onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings)) },
        text = {
            Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.invidious_playback_defaults))
                Text(stringResource(R.string.invidious_playback_defaults_hint))
                Box(Modifier.focusRequester(firstFocus)) {
                    YoutubeButton(stringResource(if (fullscreen) R.string.invidious_fullscreen_auto_on else R.string.invidious_fullscreen_auto_off), accent) { fullscreen = !fullscreen }
                }
                if (allowComments) {
                    YoutubeButton(stringResource(if (comments) R.string.invidious_comments_default_on else R.string.invidious_comments_default_off), accent) { comments = !comments }
                }
                Text(stringResource(R.string.invidious_default_quality))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    (listOf<Int?>(null) + defaultHeights).forEach { height ->
                        val label = height?.let { stringResource(R.string.invidious_quality_resolution, it) } ?: stringResource(R.string.invidious_quality_auto)
                        YoutubeButton((if (quality == height) "✓ " else "") + label, accent) { quality = height }
                    }
                }
                if (sponsorCategories != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.invidious_sponsorblock_categories))
                    Text(stringResource(R.string.invidious_sponsorblock_categories_hint))
                    val labels = listOf(R.string.invidious_sb_sponsor, R.string.invidious_sb_selfpromo,
                        R.string.invidious_sb_interaction, R.string.invidious_sb_intro, R.string.invidious_sb_outro,
                        R.string.invidious_sb_preview, R.string.invidious_sb_filler, R.string.invidious_sb_music)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        youtubeSponsorCategories.forEachIndexed { index, category ->
                            YoutubeButton((if (category in selectedCategories) "✓ " else "○ ") + stringResource(labels[index]), accent) {
                                selectedCategories = if (category in selectedCategories) selectedCategories - category else selectedCategories + category
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { YoutubeButton(stringResource(R.string.youtube_save), accent) {
            scope.launch {
                YoutubeSettingsSync.savePlayback(context, profileId, fullscreen, quality, allowComments && comments)
                val editor = prefs.edit().putBoolean("start_fullscreen", fullscreen)
                    .putInt("default_quality_height", quality ?: 0)
                // Restricted profiles must not change the shared comments preference.
                if (allowComments) editor.putBoolean("show_comments", comments)
                editor.apply()
                if (sponsorCategories != null && selectedCategories != sponsorCategories)
                    onSponsorCategoriesSave(canonicalSponsorCategories(selectedCategories))
                onDismiss()
            }
        } },
        dismissButton = { YoutubeButton(stringResource(R.string.youtube_cancel), accent, onClick = onDismiss) })
    LaunchedEffect(touch) { if (!touch) { withFrameNanos { }; runCatching { firstFocus.requestFocus() } } }
}

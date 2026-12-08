package com.arflix.tv.ui.screens.youtube

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.arflix.tv.R
import com.arflix.tv.youtube.YoutubeComment
import com.arflix.tv.youtube.YoutubeProvider
import com.arflix.tv.youtube.YoutubeVideo
import kotlinx.coroutines.CancellationException

/** Independent request lifecycle; a comments failure must never stop playback. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun YoutubeCommentsPanel(provider: YoutubeProvider, video: YoutubeVideo, accent: Color,
    touch: Boolean, focusRequest: Int, onReturn: () -> Unit, onHide: () -> Unit, modifier: Modifier = Modifier) {
    var newest by remember(provider, video.id) { mutableStateOf(false) }
    var comments by remember(provider, video.id, newest) { mutableStateOf(emptyList<YoutubeComment>()) }
    var continuation by remember(provider, video.id, newest) { mutableStateOf<String?>(null) }
    var requested by remember(provider, video.id, newest) { mutableStateOf<String?>(null) }
    var count by remember(provider, video.id, newest) { mutableStateOf<Long?>(null) }
    var attempt by remember(provider, video.id, newest) { mutableIntStateOf(0) }
    var loading by remember(provider, video.id, newest) { mutableStateOf(true) }
    var error by remember(provider, video.id, newest) { mutableStateOf(false) }
    val seen = remember(provider, video.id, newest) { mutableSetOf<String>() }
    val list = rememberLazyListState()
    val returnFocus = remember { FocusRequester() }
    LaunchedEffect(focusRequest) {
        if (!touch && focusRequest > 0) {
            // The header can be offscreen after scrolling. Compose it before requesting focus.
            list.scrollToItem(0)
            // Give the options dialog time to restore its native focus first.
            kotlinx.coroutines.delay(150)
            runCatching { returnFocus.requestFocus() }
        }
    }
    LaunchedEffect(provider, video.id, newest) { list.scrollToItem(0) }
    LaunchedEffect(provider, video.id, newest, attempt) {
        loading = true
        error = false
        try {
            val page = provider.comments(video, newest, requested)
            requested?.let { seen.add(it) }
            val merged = (comments + page.comments).distinctBy { it.id }.take(500)
            comments = merged
            if (page.count != null) count = page.count
            continuation = page.continuation?.takeIf { it !in seen && merged.size < 500 }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { error = true }
        finally { loading = false }
    }
    LazyColumn(modifier.background(Color(0xFF181818)).padding(horizontal = 12.dp), state = list,
        contentPadding = PaddingValues(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item(key = "header") {
            Text(count?.let { stringResource(R.string.invidious_comments_count, it) }
                ?: stringResource(R.string.invidious_comments_title), color = Color.White, style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.focusRequester(returnFocus)) { YoutubeButton(stringResource(R.string.invidious_comments_return), accent, onClick = onReturn) }
                YoutubeButton(stringResource(R.string.invidious_comments_hide), accent, onClick = onHide)
                YoutubeButton((if (!newest) "✓ " else "") + stringResource(R.string.invidious_comments_top), accent) { newest = false }
                YoutubeButton((if (newest) "✓ " else "") + stringResource(R.string.invidious_comments_new), accent) { newest = true }
            }
        }
        items(comments, key = { "comment:${it.id}" }) { comment ->
            var focused by remember { mutableStateOf(false) }
            Column(Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }
                .then(if (touch) Modifier else Modifier.focusable())
                .border(if (focused) 2.dp else 0.dp, if (focused) accent else Color.Transparent).padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (comment.pinned) Text(stringResource(R.string.invidious_comments_pinned), color = accent, style = MaterialTheme.typography.labelSmall)
                Text(comment.author.ifBlank { stringResource(R.string.invidious_comments_unknown_author) }, color = Color.White, style = MaterialTheme.typography.titleSmall)
                if (comment.publishedText.isNotBlank()) Text(comment.publishedText, color = Color.LightGray, style = MaterialTheme.typography.labelSmall)
                Text(comment.content, color = Color.White, style = MaterialTheme.typography.bodyMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    comment.likes?.let { Text(stringResource(R.string.invidious_comments_likes, it), color = Color.LightGray, style = MaterialTheme.typography.bodySmall) }
                    comment.replies?.let { Text(stringResource(R.string.invidious_comments_replies, it), color = Color.LightGray, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
        item(key = "status") {
            when {
                loading -> Text(stringResource(R.string.invidious_comments_loading), color = Color.LightGray)
                error -> {
                    Text(stringResource(R.string.invidious_comments_failed), color = Color.LightGray)
                    YoutubeButton(stringResource(R.string.youtube_retry), accent) { loading = true; attempt++ }
                }
                comments.isEmpty() -> Text(stringResource(R.string.invidious_comments_empty), color = Color.LightGray)
            }
            if (!loading && !error && continuation != null) YoutubeButton(stringResource(R.string.invidious_comments_more), accent) {
                requested = continuation; loading = true; attempt++
            }
        }
    }
}

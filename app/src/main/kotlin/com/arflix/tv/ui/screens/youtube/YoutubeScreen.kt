package com.arflix.tv.ui.screens.youtube

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.arflix.tv.R
import com.arflix.tv.data.model.Profile
import com.arflix.tv.ui.components.*
import com.arflix.tv.ui.skin.resolveAccentColor
import com.arflix.tv.ui.screens.search.VoiceSearch
import com.arflix.tv.ui.screens.search.rememberVoiceSearch
import com.arflix.tv.youtube.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect

private enum class YoutubeSection { SEARCH, FEED, SUBSCRIPTIONS, HISTORY, PLAYLISTS, CHANNEL, PLAYLIST }

@Composable
fun YoutubeScreen(touch: Boolean, currentProfile: Profile, onNavigate: (SidebarItem?) -> Unit, onBack: () -> Unit) {
    // Never reuse another profile's connection during a navigation transition.
    val selection = YoutubeNavigation.selection
    if (!currentProfile.canOpenYoutube || selection == null || selection.profileId != currentProfile.id ||
        selection.loading || selection.baseUrl.isBlank() ||
        currentProfile.isKidsProfile != selection.inherited) return
    key(currentProfile.id, selection) {
        YoutubeProfileScreen(touch, currentProfile, selection, onNavigate, onBack)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun YoutubeProfileScreen(touch: Boolean, currentProfile: Profile, selection: YoutubeDeviceSelection,
                                 onNavigate: (SidebarItem?) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val base = selection.baseUrl
    val sponsorOrigin by remember(context.applicationContext, selection.ownerProfileId) {
        profileYoutubeSponsorOrigin(context, selection.ownerProfileId)
    }.collectAsState(initial = "")
    // The SponsorBlock policy belongs to the same parent as the inherited connection.
    val inheritedSponsorCategories = if (currentProfile.isKidsProfile) {
        val categories by remember(context.applicationContext, selection.ownerProfileId) {
            youtubeSponsorCategoriesForOwner(context, selection.ownerProfileId)
        }.collectAsState(initial = emptySet())
        categories
    } else emptySet()
    var playbackSettingsOpen by remember { mutableStateOf(false) }
    val store = remember(context.applicationContext, currentProfile.id) { YoutubeLibraryStore(context, currentProfile.id) }
    val scope = rememberCoroutineScope()
    var library by remember { mutableStateOf<YoutubeLibrary?>(null) }
    var libraryError by remember { mutableStateOf(false) }
    var section by remember { mutableStateOf(YoutubeSection.SEARCH) }
    var channelBackSection by remember { mutableStateOf(YoutubeSection.SUBSCRIPTIONS) }
    var channel by remember { mutableStateOf<YoutubeChannel?>(null) }
    var playlistId by remember { mutableStateOf<String?>(null) }
    var detailVideo by remember { mutableStateOf<YoutubeVideo?>(null) }
    var creatingPlaylist by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<String?>(null) }
    var channelVideos by remember { mutableStateOf(emptyList<YoutubeVideo>()) }
    var continuation by remember { mutableStateOf<String?>(null) }
    var channelRequest by remember { mutableIntStateOf(0) }
    var channelLoading by remember { mutableStateOf(false) }
    var channelError by remember { mutableStateOf(false) }
    LaunchedEffect(store) {
        try { store.library.collect { library = it } }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { libraryError = true }
    }
    fun mutate(transform: (YoutubeLibrary) -> YoutubeLibrary) {
        scope.launch {
            try { store.update(transform); libraryError = false }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { libraryError = true }
        }
    }
    fun showChannel(value: YoutubeChannel) {
        if (section != YoutubeSection.CHANNEL) channelBackSection = section
        channel = value; channelVideos = emptyList(); continuation = null; channelError = false
        channelRequest++; section = YoutubeSection.CHANNEL
    }
    val provider = remember(base, selection) {
        if (selection.directfinSelected) selection.directfin?.let {
            InvidiousYoutubeProvider(it, accountProfileId = currentProfile.id.takeIf {
                !currentProfile.isKidsProfile && selection.canUseDirectfinAccount
            })
        } else normalizeYoutubeOrigin(base)?.let(::InvidiousYoutubeProvider)
    }
    val remoteHistory = provider?.accountHistory
    var remoteVideos by remember(remoteHistory) { mutableStateOf(emptyList<YoutubeVideo>()) }
    var remoteHistoryLoading by remember(remoteHistory) { mutableStateOf(false) }
    var remoteHistoryError by remember(remoteHistory) { mutableStateOf(false) }
    var remoteHistoryWriteError by remember(remoteHistory) { mutableStateOf(false) }
    var remoteHistoryBusy by remember(remoteHistory) { mutableStateOf(false) }
    var remoteHistoryRequest by remember(remoteHistory) { mutableIntStateOf(0) }
    var remoteHistoryLimit by remember(remoteHistory) { mutableIntStateOf(25) }
    var remoteHistoryMore by remember(remoteHistory) { mutableStateOf(false) }
    fun mutateRemoteHistory(videoId: String?) {
        val history = remoteHistory ?: return
        if (remoteHistoryBusy || remoteHistoryLoading) return
        remoteHistoryBusy = true
        remoteHistoryWriteError = false
        scope.launch {
            try {
                if (videoId == null) history.clearYoutube() else history.remove(videoId)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { remoteHistoryWriteError = true }
            finally { remoteHistoryBusy = false; remoteHistoryRequest++ }
        }
    }
    // Only adult own-account providers have accountHistory. Never fall back to local data on an account error.
    val remoteAccount = remoteHistory
    var remoteWatchLater by remember(remoteAccount) { mutableStateOf<List<YoutubeVideo>?>(null) }
    var watchLaterLoading by remember(remoteAccount) { mutableStateOf(false) }
    var watchLaterBusy by remember(remoteAccount) { mutableStateOf(false) }
    var watchLaterError by remember(remoteAccount) { mutableStateOf(false) }
    var watchLaterWriteError by remember(remoteAccount) { mutableStateOf(false) }
    var watchLaterRequest by remember(remoteAccount) { mutableIntStateOf(0) }
    val canChangeWatchLater = remoteWatchLater != null && !watchLaterLoading && !watchLaterBusy && !watchLaterError
    fun setRemoteWatchLater(id: String, saved: Boolean) {
        val account = remoteAccount ?: return
        if (!canChangeWatchLater || watchLaterBusy || !youtubeVideoId.matches(id) || directfinLocalVideo(id)) return
        watchLaterBusy = true; watchLaterWriteError = false
        scope.launch {
            try { account.setWatchLater(id, saved) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { watchLaterWriteError = true }
            finally { remoteWatchLater = null; watchLaterBusy = false; watchLaterRequest++ }
        }
    }
    LaunchedEffect(remoteAccount, section, playlistId, detailVideo, watchLaterRequest, watchLaterBusy) {
        val account = remoteAccount ?: return@LaunchedEffect
        if (watchLaterBusy || (detailVideo == null && (section != YoutubeSection.PLAYLIST || playlistId != null))) return@LaunchedEffect
        watchLaterLoading = true; watchLaterError = false; remoteWatchLater = null
        try { remoteWatchLater = account.watchLater() }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { watchLaterError = true }
        finally { watchLaterLoading = false }
    }
    var remotePlaylists by remember(remoteAccount) { mutableStateOf(emptyList<DirectfinYoutubePlaylist>()) }
    var remotePlaylistId by remember(remoteAccount) { mutableStateOf<String?>(null) }
    var remotePlaylistRename by remember(remoteAccount) { mutableStateOf<String?>(null) }
    var remotePlaylistCreate by remember(remoteAccount) { mutableStateOf(false) }
    var remotePlaylistDelete by remember(remoteAccount) { mutableStateOf<String?>(null) }
    var playlistReady by remember(remoteAccount) { mutableStateOf(false) }
    var playlistLoading by remember(remoteAccount) { mutableStateOf(false) }
    var playlistBusy by remember(remoteAccount) { mutableStateOf(false) }
    var playlistError by remember(remoteAccount) { mutableStateOf(false) }
    var playlistWriteError by remember(remoteAccount) { mutableStateOf(false) }
    var playlistRequest by remember(remoteAccount) { mutableIntStateOf(0) }
    val canChangePlaylists = playlistReady && !playlistLoading && !playlistBusy && !playlistError
    fun mutatePlaylist(change: suspend (DirectfinYoutubeHistory) -> Unit) {
        val account = remoteAccount ?: return
        if (!canChangePlaylists) return
        playlistBusy = true; playlistWriteError = false
        scope.launch {
            try { change(account) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { playlistWriteError = true }
            finally { playlistReady = false; playlistBusy = false; playlistRequest++ }
        }
    }
    LaunchedEffect(remoteAccount, section, detailVideo, playlistRequest, playlistBusy) {
        val account = remoteAccount ?: return@LaunchedEffect
        if (playlistBusy || (section != YoutubeSection.PLAYLISTS && detailVideo == null)) return@LaunchedEffect
        playlistLoading = true; playlistError = false; playlistReady = false
        try {
            val rows = account.playlists()
            remotePlaylists = rows
            if (remotePlaylistId != null && rows.none { it.id == remotePlaylistId }) remotePlaylistId = null
            playlistReady = true
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { remotePlaylists = emptyList(); playlistError = true }
        finally { playlistLoading = false }
    }
    var remoteSubscriptions by remember(remoteAccount) { mutableStateOf(emptyList<YoutubeChannel>()) }
    var subscriptionsReady by remember(remoteAccount) { mutableStateOf(false) }
    var subscriptionsLoading by remember(remoteAccount) { mutableStateOf(false) }
    var subscriptionsError by remember(remoteAccount) { mutableStateOf(false) }
    var subscriptionWriteError by remember(remoteAccount) { mutableStateOf(false) }
    var subscriptionBusy by remember(remoteAccount) { mutableStateOf(false) }
    var subscriptionRequest by remember(remoteAccount) { mutableIntStateOf(0) }
    val subscriptions = if (remoteAccount != null) remoteSubscriptions else library?.subscriptions.orEmpty()
    val canChangeSubscriptions = if (remoteAccount != null)
        subscriptionsReady && !subscriptionsLoading && !subscriptionsError && !subscriptionBusy else library != null
    fun setSubscription(entry: YoutubeChannel, subscribed: Boolean) {
        if (!canChangeSubscriptions || !youtubeChannelId.matches(entry.id)) return
        if (remoteAccount == null) {
            mutate { current -> if (current.subscriptions.any { it.id == entry.id } != subscribed) current.toggleSubscription(entry) else current }
            return
        }
        if (directfinLocalChannel(entry.id)) return
        subscriptionBusy = true; subscriptionWriteError = false
        scope.launch {
            try { remoteAccount.setSubscribed(entry.id, subscribed) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { subscriptionWriteError = true }
            finally {
                subscriptionsReady = false
                subscriptionBusy = false
                subscriptionRequest++
            }
        }
    }
    LaunchedEffect(remoteAccount, section, detailVideo, subscriptionRequest, subscriptionBusy) {
        val account = remoteAccount ?: return@LaunchedEffect
        if (subscriptionBusy || (detailVideo == null && section !in setOf(YoutubeSection.FEED, YoutubeSection.SUBSCRIPTIONS, YoutubeSection.CHANNEL))) return@LaunchedEffect
        subscriptionsLoading = true; subscriptionsError = false
        try {
            remoteSubscriptions = account.subscriptions()
            subscriptionsReady = true
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { subscriptionsError = true; subscriptionsReady = false; remoteSubscriptions = emptyList() }
        finally { subscriptionsLoading = false }
    }
    var feed by remember(provider, subscriptions) { mutableStateOf(YoutubeFeed()) }
    var feedLoading by remember(provider, subscriptions) { mutableStateOf(false) }
    var feedLoaded by remember(provider, subscriptions) { mutableStateOf(false) }
    var feedLoadedAt by remember(provider, subscriptions) { mutableLongStateOf(0L) }
    var feedRequest by remember(provider) { mutableIntStateOf(0) }
    var remoteFeedPartial by remember(provider, subscriptions) { mutableStateOf(false) }
    var remoteFeedError by remember(provider, subscriptions) { mutableStateOf(false) }
    LaunchedEffect(provider, subscriptions, section, feedRequest, subscriptionsReady, subscriptionBusy, subscriptionsLoading) {
        if (section != YoutubeSection.FEED || provider == null) return@LaunchedEffect
        if (remoteAccount != null && (!subscriptionsReady || subscriptionBusy || subscriptionsLoading)) return@LaunchedEffect
        if (remoteAccount == null && feedLoaded && android.os.SystemClock.elapsedRealtime() - feedLoadedAt < 90_000L) return@LaunchedEffect
        feedLoading = true; remoteFeedError = false
        try {
            if (remoteAccount != null) {
                val result = remoteAccount.subscriptionFeed()
                val allowed = subscriptions.map { it.id }.toSet()
                feed = YoutubeFeed(result.videos.filter { it.authorId in allowed })
                remoteFeedPartial = result.partial
            } else loadYoutubeFeed(subscriptions, { provider.channelVideos(it) }) { feed = it }
            feedLoadedAt = android.os.SystemClock.elapsedRealtime()
            feedLoaded = true
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { remoteFeedError = true; feed = YoutubeFeed(); remoteFeedPartial = false; feedLoaded = false }
        finally { feedLoading = false }
    }
    LaunchedEffect(provider, section, channel, channelRequest) {
        val active = channel ?: return@LaunchedEffect
        if (section != YoutubeSection.CHANNEL || provider == null) return@LaunchedEffect
        channelLoading = true; channelError = false
        try {
            val token = continuation
            val result = provider.channelVideos(active.id, token)
            channelVideos = (channelVideos + result.videos).distinctBy { it.id }.take(500)
            continuation = result.continuation?.takeUnless { it == token || channelVideos.size >= 500 }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { channelError = true }
        finally { channelLoading = false }
    }
    val accent = resolveAccentColor(fallback = Color.White)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var query by rememberSaveable(currentProfile.id, base) { mutableStateOf("") }
    var submitted by rememberSaveable(currentProfile.id, base) { mutableStateOf("") }
    var page by rememberSaveable(currentProfile.id, base) { mutableIntStateOf(1) }
    var attempt by remember { mutableIntStateOf(0) }
    var playbackError by remember { mutableStateOf(false) }
    var selectedVideo by remember(currentProfile.id, base) { mutableStateOf<YoutubeVideo?>(null) }
    var videos by remember(base, currentProfile.id, submitted, page) { mutableStateOf(emptyList<YoutubeVideo>()) }
    var loading by remember(base, currentProfile.id, submitted, page) { mutableStateOf(submitted.isNotBlank()) }
    var error by remember(base, currentProfile.id, submitted, page) { mutableStateOf<String?>(null) }
    val hasProfile = true
    var topIndex by remember { mutableIntStateOf(topBarSelectedIndex(SidebarItem.YOUTUBE, hasProfile).coerceAtLeast(0)) }
    var topFocused by remember { mutableStateOf(false) }
    val topFocus = remember { FocusRequester() }
    val firstFocus = remember { FocusRequester() }
    val failed = stringResource(R.string.invidious_search_failed)
    val openFailed = stringResource(R.string.youtube_open_failed)
    val submit = {
        if (query.trim().isNotEmpty()) {
            provider?.clearMetadataCache()
            section = YoutubeSection.SEARCH; submitted = query.trim().take(200); page = 1; attempt++; playbackError = false
        }
    }
    val voiceSearch = rememberVoiceSearch(
        onPartial = { query = it.take(200) },
        onResult = { spoken -> query = spoken.take(200); submit() },
    )
    val submitTyped = { voiceSearch.cancel(); submit() }
    LaunchedEffect(selectedVideo, detailVideo) {
        if (selectedVideo != null || detailVideo != null) voiceSearch.cancel()
    }
    fun open(url: String, chooser: Boolean) {
        voiceSearch.cancel()
        playbackError = false
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            context.startActivity(if (chooser) Intent.createChooser(intent, context.getString(R.string.youtube_choose_app)) else intent)
        } catch (_: Exception) { playbackError = true }
    }
    LaunchedEffect(provider, submitted, page, attempt, currentProfile.id) {
        if (provider == null || submitted.isBlank()) { loading = false; return@LaunchedEffect }
        loading = true; error = null; videos = emptyList()
        try { videos = provider.search(submitted, page) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { error = failed }
        finally { loading = false }
    }
    LaunchedEffect(remoteHistory, section, selectedVideo, remoteHistoryRequest, remoteHistoryLimit, remoteHistoryBusy) {
        val history = remoteHistory ?: return@LaunchedEffect
        if (section != YoutubeSection.HISTORY || selectedVideo != null || remoteHistoryBusy || provider == null) return@LaunchedEffect
        remoteHistoryLoading = true; remoteHistoryError = false
        try {
            val ids = history.ids()
            remoteHistoryMore = ids.size > remoteHistoryLimit
            remoteVideos = history.hydrate(provider, ids.take(remoteHistoryLimit))
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { remoteHistoryError = true; remoteVideos = emptyList(); remoteHistoryMore = false }
        finally { remoteHistoryLoading = false }
    }
    val listMode = section in setOf(YoutubeSection.HISTORY, YoutubeSection.SUBSCRIPTIONS,
        YoutubeSection.PLAYLISTS, YoutubeSection.PLAYLIST)
    val gridState = rememberLazyGridState()
    LaunchedEffect(section) { gridState.scrollToItem(0) }
    ReconcileTopBarFocus(topIndex, hasProfile) { topIndex = it }
    BackHandler {
        if (voiceSearch.cancelIfListening()) return@BackHandler
        section = when (section) {
            YoutubeSection.SEARCH -> { onBack(); YoutubeSection.SEARCH }
            YoutubeSection.CHANNEL -> channelBackSection
            YoutubeSection.PLAYLIST -> YoutubeSection.PLAYLISTS
            else -> YoutubeSection.SEARCH
        }
    }
    LaunchedEffect(touch, currentProfile.id) { if (!touch) { withFrameNanos { }; runCatching { firstFocus.requestFocus() } } }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (!touch) Box(Modifier.fillMaxWidth().height(AppTopBarContentTopInset).focusRequester(topFocus)
            .onFocusChanged { topFocused = it.isFocused }
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) false else when (event.key) {
                    Key.DirectionLeft -> { topIndex = (topIndex + if (rtl) 1 else -1).coerceIn(0, topBarMaxIndex(hasProfile)); true }
                    Key.DirectionRight -> { topIndex = (topIndex + if (rtl) -1 else 1).coerceIn(0, topBarMaxIndex(hasProfile)); true }
                    Key.DirectionDown -> { runCatching { firstFocus.requestFocus() }; true }
                    Key.Enter, Key.NumPadEnter, Key.DirectionCenter -> { val item = topBarFocusedItem(topIndex, hasProfile); if (item == SidebarItem.YOUTUBE) firstFocus.requestFocus() else onNavigate(item); true }
                    else -> false
                }
            }.focusable()) { AppTopBar(SidebarItem.YOUTUBE, topFocused, topIndex, profile = currentProfile) }
        LazyVerticalGrid(
            state = gridState,
            columns = if (listMode) GridCells.Fixed(1) else GridCells.Adaptive(if (touch) 150.dp else 230.dp),
            modifier = Modifier.fillMaxSize().padding(top = if (touch) 12.dp else AppTopBarContentTopInset),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = LocalBottomBarInset.current + 24.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    YoutubeField(query, { query = it.take(200) }, stringResource(R.string.youtube_search), accent,
                        Modifier.focusRequester(firstFocus), ImeAction.Search, touch,
                        voiceSearch = voiceSearch, submit = submitTyped)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        YoutubePill(stringResource(R.string.invidious_section_search), accent, selected = section == YoutubeSection.SEARCH) {
                            // One Search button for navigation and remote-friendly submission.
                            if (query.isNotBlank() && (section == YoutubeSection.SEARCH || query.trim() != submitted)) {
                                submitTyped()
                            } else {
                                section = YoutubeSection.SEARCH
                            }
                        }
                        YoutubePill(stringResource(R.string.invidious_subscription_feed), accent, selected = section == YoutubeSection.FEED, enabled = library != null) { section = YoutubeSection.FEED }
                        YoutubePill(stringResource(R.string.invidious_subscriptions), accent, selected = section == YoutubeSection.SUBSCRIPTIONS || section == YoutubeSection.CHANNEL, enabled = library != null) { section = YoutubeSection.SUBSCRIPTIONS }
                        YoutubePill(stringResource(R.string.invidious_history), accent, selected = section == YoutubeSection.HISTORY, enabled = library != null) { section = YoutubeSection.HISTORY }
                        YoutubePill(stringResource(R.string.invidious_playlists), accent, selected = section == YoutubeSection.PLAYLISTS || section == YoutubeSection.PLAYLIST, enabled = library != null) { section = YoutubeSection.PLAYLISTS }
                        YoutubeSettingsGear { playbackSettingsOpen = true }
                    }
                    if (libraryError) Text(stringResource(R.string.invidious_library_error), color = MaterialTheme.colorScheme.error)
                    if (section == YoutubeSection.SEARCH) when {
                        loading -> CircularProgressIndicator(color = accent, modifier = Modifier.size(28.dp))
                        error != null -> { Text(error.orEmpty(), color = Color.LightGray); YoutubeButton(stringResource(R.string.youtube_retry), accent) { provider?.clearMetadataCache(); attempt++ } }
                        submitted.isBlank() -> Text(stringResource(R.string.youtube_start), color = Color.LightGray)
                        videos.isEmpty() -> Text(stringResource(R.string.youtube_no_results), color = Color.LightGray)
                    }
                    if (playbackError) Text(openFailed, color = Color.LightGray)
                }
            }
            val local = library
            val displayedHistory = if (remoteHistory != null) remoteVideos else local?.history.orEmpty()
            val historyById = if (remoteHistory != null) emptyMap() else local?.history.orEmpty().associateBy { it.id }
            if (remoteAccount != null && section in setOf(YoutubeSection.FEED, YoutubeSection.SUBSCRIPTIONS, YoutubeSection.CHANNEL)) item(span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.directfin_subscriptions_source), color = Color.LightGray)
                    if (subscriptionsLoading || subscriptionBusy) CircularProgressIndicator(color = accent, modifier = Modifier.size(28.dp))
                    if (subscriptionsError) Text(stringResource(R.string.directfin_subscriptions_failed), color = MaterialTheme.colorScheme.error)
                    if (subscriptionWriteError) Text(stringResource(R.string.directfin_subscription_write_failed), color = MaterialTheme.colorScheme.error)
                    YoutubeButton(stringResource(R.string.invidious_feed_refresh), accent, enabled = !subscriptionsLoading && !subscriptionBusy && !feedLoading) {
                        feedLoaded = false; subscriptionWriteError = false; subscriptionRequest++; feedRequest++
                    }
                }
            }
            if (section == YoutubeSection.FEED) item(span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.invidious_subscription_feed), color = Color.White, style = MaterialTheme.typography.titleLarge)
                    if (remoteAccount != null) {
                        if (feedLoading) CircularProgressIndicator(color = accent, modifier = Modifier.size(28.dp))
                        if (remoteFeedError) Text(stringResource(R.string.directfin_feed_failed), color = MaterialTheme.colorScheme.error)
                        if (remoteFeedPartial) Text(stringResource(R.string.directfin_feed_partial), color = Color.LightGray)
                        if (subscriptionsReady && !subscriptionsLoading && !subscriptionsError && !subscriptionBusy) {
                            if (subscriptions.isEmpty()) Text(stringResource(R.string.invidious_subscriptions_empty), color = Color.LightGray)
                            else if (feedLoaded && feed.videos.isEmpty() && !remoteFeedPartial) Text(stringResource(R.string.youtube_no_results), color = Color.LightGray)
                        }
                    } else if (subscriptions.isEmpty()) Text(stringResource(R.string.invidious_subscriptions_empty), color = Color.LightGray)
                    else {
                        YoutubeButton(stringResource(R.string.invidious_feed_refresh), accent, enabled = !feedLoading && provider != null) {
                            provider?.clearMetadataCache(); feedLoaded = false; feedRequest++
                        }
                        if (feedLoading) {
                            CircularProgressIndicator(color = accent, modifier = Modifier.size(28.dp))
                            Text(stringResource(R.string.invidious_feed_progress, feed.completed, subscriptions.size), color = Color.LightGray)
                        }
                        if (feed.failed > 0) Text(stringResource(R.string.invidious_feed_partial, feed.failed), color = Color.LightGray)
                        if (feedLoaded && feed.videos.isEmpty() && feed.failed == 0) Text(stringResource(R.string.youtube_no_results), color = Color.LightGray)
                    }
                }
            }
            if (section == YoutubeSection.SUBSCRIPTIONS && (local != null || remoteAccount != null)) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(stringResource(R.string.invidious_subscriptions), color = Color.White, style = MaterialTheme.typography.titleLarge)
                    if (subscriptions.isEmpty() && (remoteAccount == null || (subscriptionsReady && !subscriptionsLoading && !subscriptionsError && !subscriptionBusy))) Text(stringResource(R.string.invidious_subscriptions_empty), color = Color.LightGray)
                }
                items(subscriptions, key = { "channel-${it.id}" }) { entry ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        YoutubeListLabel(entry.name.ifBlank { entry.id }, Modifier.weight(1f)) { showChannel(entry) }
                        YoutubeButton(stringResource(R.string.invidious_unsubscribe), accent, enabled = canChangeSubscriptions) { setSubscription(entry, false) }
                    }
                }
            }
            if (section == YoutubeSection.PLAYLISTS && remoteAccount != null) {
                val active = remotePlaylists.firstOrNull { it.id == remotePlaylistId }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.directfin_playlists_source), color = Color.LightGray)
                        if (playlistLoading || playlistBusy) CircularProgressIndicator(color = accent, modifier = Modifier.size(28.dp))
                        if (playlistError || playlistWriteError) Text(stringResource(R.string.directfin_playlists_failed), color = MaterialTheme.colorScheme.error)
                        if (active != null) Text(active.title, color = Color.White, style = MaterialTheme.typography.titleLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            YoutubeButton(stringResource(R.string.invidious_feed_refresh), accent, enabled = !playlistLoading && !playlistBusy) {
                                playlistWriteError = false; playlistRequest++
                            }
                            if (active == null) {
                                YoutubeButton(stringResource(R.string.invidious_watch_later), accent) { playlistId = null; section = YoutubeSection.PLAYLIST }
                                YoutubeButton(stringResource(R.string.invidious_new_playlist), accent, enabled = canChangePlaylists && remotePlaylists.size < 32) { remotePlaylistCreate = true }
                            } else {
                                YoutubeButton(stringResource(R.string.directfin_all_playlists), accent) { remotePlaylistId = null }
                                YoutubeButton(stringResource(R.string.directfin_rename_playlist), accent, enabled = canChangePlaylists) { remotePlaylistRename = active.id }
                                YoutubeButton(stringResource(R.string.invidious_delete_playlist), accent,
                                    enabled = canChangePlaylists && !active.hasHiddenEntries) { remotePlaylistDelete = active.id }
                            }
                        }
                        if (active != null) {
                            Text(stringResource(R.string.directfin_remote_playlist_guard), color = Color.LightGray)
                            if (playlistReady && active.entries.isEmpty()) Text(stringResource(R.string.invidious_playlist_empty), color = Color.LightGray)
                        }
                    }
                }
                if (playlistReady && !playlistError && !playlistLoading && !playlistBusy) {
                    if (active == null) items(remotePlaylists, key = { "df-playlist-${it.id}" }) { row ->
                        YoutubeListLabel("${row.title} (${row.entries.size})", Modifier.fillMaxWidth()) { remotePlaylistId = row.id }
                    }
                    else items(active.entries, key = { "df-entry-${it.id}" }) { entry ->
                        val expected = active.entries.map { it.id }
                        val up = moveDirectfinPlaylistEntry(expected, entry.id, -1)
                        val down = moveDirectfinPlaylistEntry(expected, entry.id, 1)
                        val actions = listOf(
                            YoutubeRowAction(stringResource(R.string.invidious_details)) { detailVideo = entry.video },
                            YoutubeRowAction(stringResource(R.string.invidious_remove), canChangePlaylists) {
                                mutatePlaylist { it.removePlaylistEntry(active.id, entry.id) }
                            },
                            YoutubeRowAction(stringResource(R.string.directfin_playlist_move_up),
                                canChangePlaylists && !active.hasHiddenEntries && up != null) {
                                up?.let { order -> mutatePlaylist { it.reorderRemotePlaylist(active.id, expected, order) } }
                            },
                            YoutubeRowAction(stringResource(R.string.directfin_playlist_move_down),
                                canChangePlaylists && !active.hasHiddenEntries && down != null) {
                                down?.let { order -> mutatePlaylist { it.reorderRemotePlaylist(active.id, expected, order) } }
                            }
                        )
                        YoutubeVideoActionsLayout(true, accent, actions) { cardModifier, horizontalSummary ->
                            var focused by remember { mutableStateOf(false) }
                            Column(cardModifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }
                                .clip(RoundedCornerShape(8.dp)).border(if (focused) 3.dp else 1.dp, if (focused) accent else Color.DarkGray, RoundedCornerShape(8.dp))
                                .clickable { selectedVideo = entry.video }.padding(5.dp)) {
                                YoutubeVideoSummary(horizontalSummary, touch, artwork = { artworkModifier ->
                                    selection.directfin?.let { connection ->
                                        DirectfinYoutubeThumbnail(connection, entry.video.id, artworkModifier)
                                    }
                                }, metadata = {
                                    Text(entry.video.title, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text(entry.video.author, color = Color.LightGray, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                })
                            }
                        }
                    }
                }
            }
            if (section == YoutubeSection.PLAYLISTS && remoteAccount == null && local != null) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        YoutubeButton(stringResource(R.string.invidious_watch_later), accent) { playlistId = null; section = YoutubeSection.PLAYLIST }
                        YoutubeButton(stringResource(R.string.invidious_new_playlist), accent, enabled = local.playlists.size < 20) { creatingPlaylist = true }
                    }
                }
                items(local.playlists, key = { "playlist-${it.id}" }) { playlist ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        YoutubeListLabel("${playlist.name} (${playlist.videos.size})", Modifier.weight(1f)) { playlistId = playlist.id; section = YoutubeSection.PLAYLIST }
                        YoutubeButton(stringResource(R.string.invidious_delete_playlist), accent) { confirmDelete = playlist.id }
                    }
                }
            }
            if (section == YoutubeSection.CHANNEL) item(span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(channel?.name.orEmpty(), color = Color.White, style = MaterialTheme.typography.titleLarge)
                    channel?.let { entry ->
                        val subscribed = subscriptions.any { it.id == entry.id }
                        YoutubeButton(stringResource(if (subscribed) R.string.invidious_unsubscribe else R.string.invidious_subscribe), accent,
                            enabled = canChangeSubscriptions && (remoteAccount != null || subscribed || subscriptions.size < 200)) { setSubscription(entry, !subscribed) }
                    }
                    if (channelLoading) CircularProgressIndicator(color = accent, modifier = Modifier.size(28.dp))
                    if (channelError) {
                        Text(stringResource(R.string.invidious_channel_failed), color = Color.LightGray)
                        YoutubeButton(stringResource(R.string.youtube_retry), accent) { provider?.clearMetadataCache(); channelRequest++ }
                    }
                    if (!channelLoading && !channelError && channelVideos.isEmpty()) Text(stringResource(R.string.youtube_no_results), color = Color.LightGray)
                }
            }
            if (section == YoutubeSection.HISTORY && local != null) item(span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.invidious_history), color = Color.White, style = MaterialTheme.typography.titleLarge)
                    if (remoteHistory != null) {
                        Text(stringResource(R.string.directfin_history_source), color = Color.LightGray)
                        if (remoteHistoryLoading || remoteHistoryBusy) CircularProgressIndicator(color = accent, modifier = Modifier.size(28.dp))
                        if (remoteHistoryError) Text(stringResource(R.string.directfin_history_load_failed), color = MaterialTheme.colorScheme.error)
                        if (remoteHistoryWriteError) Text(stringResource(R.string.directfin_history_write_failed), color = MaterialTheme.colorScheme.error)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            YoutubeButton(stringResource(R.string.directfin_history_refresh), accent,
                                enabled = !remoteHistoryLoading && !remoteHistoryBusy) { remoteHistoryRequest++ }
                            if (!remoteHistoryLoading && !remoteHistoryBusy && !remoteHistoryError) {
                                if (displayedHistory.isNotEmpty()) YoutubeButton(stringResource(R.string.invidious_clear_history), accent) { confirmClear = true }
                                if (remoteHistoryMore) YoutubeButton(stringResource(R.string.invidious_load_more), accent) { remoteHistoryLimit += 25 }
                            }
                        }
                        if (!remoteHistoryLoading && !remoteHistoryBusy && !remoteHistoryError && displayedHistory.isEmpty())
                            Text(stringResource(R.string.invidious_history_empty), color = Color.LightGray)
                    } else if (displayedHistory.isEmpty()) Text(stringResource(R.string.invidious_history_empty), color = Color.LightGray)
                    else YoutubeButton(stringResource(R.string.invidious_clear_history), accent) { confirmClear = true }
                }
            }
            val activePlaylist = local?.playlists?.firstOrNull { it.id == playlistId }
            if (section == YoutubeSection.PLAYLIST && remoteAccount != null && playlistId == null) item(span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.invidious_watch_later), color = Color.White, style = MaterialTheme.typography.titleLarge)
                    Text(stringResource(R.string.directfin_watch_later_source), color = Color.LightGray)
                    if (watchLaterLoading || watchLaterBusy) CircularProgressIndicator(color = accent, modifier = Modifier.size(28.dp))
                    if (watchLaterError || watchLaterWriteError) Text(stringResource(R.string.directfin_watch_later_failed), color = MaterialTheme.colorScheme.error)
                    YoutubeButton(stringResource(R.string.invidious_feed_refresh), accent, enabled = !watchLaterLoading && !watchLaterBusy) {
                        watchLaterWriteError = false; watchLaterRequest++
                    }
                    if (canChangeWatchLater && remoteWatchLater?.isEmpty() == true) Text(stringResource(R.string.invidious_playlist_empty), color = Color.LightGray)
                }
            }
            if (section == YoutubeSection.PLAYLIST && remoteAccount == null && local != null) item(span = { GridItemSpan(maxLineSpan) }) {
                Text(if (playlistId == null) stringResource(R.string.invidious_watch_later) else activePlaylist?.name.orEmpty(), color = Color.White, style = MaterialTheme.typography.titleLarge)
                if ((if (playlistId == null) local.watchLater else activePlaylist?.videos.orEmpty()).isEmpty()) Text(stringResource(R.string.invidious_playlist_empty), color = Color.LightGray)
            }
            val visibleVideos = when (section) {
                YoutubeSection.SEARCH -> if (!loading && error == null) videos else emptyList()
                YoutubeSection.FEED -> if (remoteAccount != null && (!subscriptionsReady || subscriptionsLoading || subscriptionBusy || subscriptionsError)) emptyList() else feed.videos
                YoutubeSection.CHANNEL -> channelVideos
                YoutubeSection.HISTORY -> displayedHistory
                YoutubeSection.PLAYLIST -> if (remoteAccount != null) {
                    if (playlistId == null && canChangeWatchLater) remoteWatchLater.orEmpty() else emptyList()
                } else if (playlistId == null) local?.watchLater.orEmpty() else activePlaylist?.videos.orEmpty()
                else -> emptyList()
            }
            if (provider != null) {
                items(visibleVideos, key = { "video-${it.id}" }) { video ->
                    val detailsAction = YoutubeRowAction(stringResource(R.string.invidious_details)) { detailVideo = video }
                    val removeAction = when (section) {
                        YoutubeSection.HISTORY -> YoutubeRowAction(stringResource(R.string.invidious_remove),
                            !remoteHistoryBusy && !remoteHistoryLoading && !remoteHistoryError) {
                            if (remoteHistory != null) mutateRemoteHistory(video.id) else mutate { it.removeHistory(video.id) }
                        }
                        YoutubeSection.PLAYLIST -> YoutubeRowAction(stringResource(R.string.invidious_remove),
                            remoteAccount == null || canChangeWatchLater) {
                            val id = playlistId
                            if (remoteAccount != null) {
                                if (id == null) setRemoteWatchLater(video.id, false)
                            } else mutate { if (id == null) it.removeLater(video.id) else it.removeFromPlaylist(id, video.id) }
                        }
                        else -> null
                    }
                    YoutubeVideoActionsLayout(listMode, accent, listOfNotNull(detailsAction, removeAction)) { cardModifier, horizontalSummary ->
                        var focused by remember { mutableStateOf(false) }
                        Column(cardModifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }
                            .clip(RoundedCornerShape(8.dp)).border(if (focused) 3.dp else 1.dp, if (focused) accent else Color.DarkGray, RoundedCornerShape(8.dp))
                            .clickable { selectedVideo = video }.padding(5.dp)) {
                            YoutubeVideoSummary(horizontalSummary, touch, artwork = { artworkModifier ->
                                val connection = selection?.directfin
                                if (connection != null) DirectfinYoutubeThumbnail(connection, video.id, artworkModifier)
                                else AsyncImage(model = provider.thumbnail(video), contentDescription = null, modifier = artworkModifier, contentScale = ContentScale.Crop)
                            }, metadata = {
                                Text(video.title, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(video.author, color = Color.LightGray, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val duration = video.durationSeconds
                                if (video.live) Text(stringResource(R.string.youtube_live), color = accent)
                                else if (duration != null) Text("${duration / 60}:${(duration % 60).toString().padStart(2, '0')}", color = Color.LightGray)
                                val saved = historyById[video.id]
                                val resumeMs = saved?.resumeStartMs() ?: 0L
                                if (resumeMs > 0L) {
                                    val seconds = resumeMs / 1000L
                                    val label = if (seconds >= 3600L) "%d:%02d:%02d".format(seconds / 3600L, seconds / 60L % 60L, seconds % 60L)
                                        else "%d:%02d".format(seconds / 60L, seconds % 60L)
                                    Text(stringResource(R.string.invidious_resume_at, label), color = accent)
                                }
                            })
                        }
                    }
                }
                if (section == YoutubeSection.SEARCH && submitted.isNotBlank() && !loading && error == null && (page > 1 || videos.isNotEmpty())) item(span = { GridItemSpan(maxLineSpan) }) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        YoutubeButton(stringResource(R.string.youtube_previous), accent, enabled = page > 1) { page-- }
                        Text(stringResource(R.string.youtube_page, page), color = Color.White, modifier = Modifier.align(Alignment.CenterVertically))
                        YoutubeButton(stringResource(R.string.youtube_next), accent, enabled = videos.isNotEmpty() && page < 100) { page++ }
                    }
                }
                if (section == YoutubeSection.CHANNEL && continuation != null && !channelLoading && !channelError) item(span = { GridItemSpan(maxLineSpan) }) {
                    YoutubeButton(stringResource(R.string.invidious_load_more), accent) { channelRequest++ }
                }
            }
        }
    }
    detailVideo?.let { video ->
        if (provider != null) YoutubeDetailsDialog(provider, video, library, accent, touch,
            onClose = { detailVideo = null }, onPlay = { detailVideo = null; selectedVideo = it },
            onExternalApp = { item -> detailVideo = null; open(youtubeExternalUrl(item), true) },
            onChannel = { detailVideo = null; showChannel(it) }, onChange = ::mutate,
            subscriptions = subscriptions, subscriptionEnabled = canChangeSubscriptions,
            remoteSubscriptions = remoteAccount != null, subscriptionError = subscriptionsError || subscriptionWriteError,
            onSubscriptionRetry = { subscriptionWriteError = false; subscriptionRequest++ }, onSubscription = ::setSubscription,
            remotePlaylists = if (remoteAccount != null) remotePlaylists else null,
            remotePlaylistEnabled = canChangePlaylists, remotePlaylistError = playlistError || playlistWriteError,
            onPlaylistRetry = { playlistWriteError = false; playlistRequest++ },
            onPlaylistAdd = { id, videoId -> mutatePlaylist { it.addPlaylistVideo(id, videoId) } },
            remoteWatchLater = remoteWatchLater.orEmpty(), remoteWatchLaterEnabled = canChangeWatchLater,
            remoteWatchLaterLoading = watchLaterLoading || watchLaterBusy,
            remoteWatchLaterError = watchLaterError || watchLaterWriteError,
            onWatchLaterRetry = { watchLaterWriteError = false; watchLaterRequest++ },
            onWatchLaterChange = ::setRemoteWatchLater)
    }
    remotePlaylistDelete?.let { id ->
        val row = remotePlaylists.firstOrNull { it.id == id }
        if (remoteAccount != null && row != null) YoutubeAlertDialog(accent = accent,
            onDismissRequest = { remotePlaylistDelete = null },
            title = { Text(stringResource(R.string.invidious_delete_playlist)) },
            text = { Text(stringResource(R.string.directfin_playlist_delete_confirm, row.title)) },
            confirmButton = { YoutubeButton(stringResource(R.string.invidious_confirm), accent,
                enabled = canChangePlaylists && !row.hasHiddenEntries) {
                remotePlaylistDelete = null; mutatePlaylist { it.deleteRemotePlaylist(id) }
            } },
            dismissButton = { YoutubeButton(stringResource(R.string.youtube_cancel), accent) { remotePlaylistDelete = null } })
    }
    if (remotePlaylistCreate && remoteAccount != null) YoutubeCreatePlaylistDialog(touch, accent, remotePlaylists.map { it.title },
        onClose = { remotePlaylistCreate = false }, onCreate = { title ->
            remotePlaylistCreate = false; mutatePlaylist { it.createPlaylist(title) }
        })
    remotePlaylistRename?.let { id ->
        if (remoteAccount != null) YoutubeCreatePlaylistDialog(touch, accent, remotePlaylists.filterNot { it.id == id }.map { it.title },
            onClose = { remotePlaylistRename = null }, onCreate = { title ->
                remotePlaylistRename = null; mutatePlaylist { it.renamePlaylist(id, title) }
            })
    }
    if (creatingPlaylist) YoutubeCreatePlaylistDialog(touch, accent, library?.playlists.orEmpty().map { it.name },
        onClose = { creatingPlaylist = false }, onCreate = { name -> mutate { it.createPlaylist(name) }; creatingPlaylist = false })
    if (confirmClear) YoutubeAlertDialog(accent = accent, onDismissRequest = { confirmClear = false },
        title = { Text(stringResource(R.string.invidious_clear_history)) },
        confirmButton = { YoutubeButton(stringResource(R.string.invidious_confirm), accent) {
            if (remoteHistory != null) mutateRemoteHistory(null) else mutate { it.copy(history = emptyList()) }
            confirmClear = false
        } },
        dismissButton = { YoutubeButton(stringResource(R.string.youtube_cancel), accent) { confirmClear = false } })
    confirmDelete?.let { id -> YoutubeAlertDialog(accent = accent, onDismissRequest = { confirmDelete = null },
        title = { Text(stringResource(R.string.invidious_delete_playlist)) },
        confirmButton = { YoutubeButton(stringResource(R.string.invidious_confirm), accent) { mutate { it.deletePlaylist(id) }; confirmDelete = null } },
        dismissButton = { YoutubeButton(stringResource(R.string.youtube_cancel), accent) { confirmDelete = null } }) }
    if (playbackSettingsOpen) {
        val editableCategories = if (!currentProfile.isKidsProfile && library != null &&
            (selection.directfinSelected || sponsorOrigin.isNotBlank()))
            library?.sponsorCategories ?: defaultYoutubeSponsorCategories else null
        YoutubePlaybackDefaultsDialog(touch, accent, profileId = currentProfile.id,
            allowComments = !currentProfile.isKidsProfile,
            sponsorCategories = editableCategories,
            onSponsorCategoriesSave = { categories -> mutate { it.copy(sponsorCategories = categories) } },
            onDismiss = { playbackSettingsOpen = false })
    }
    selectedVideo?.let { video ->
        if (provider != null && currentProfile.canOpenYoutube && (library != null || libraryError)) {
            val localPosition = remember(video.id) { if (remoteHistory != null) 0L else library?.history?.firstOrNull { it.id == video.id }?.resumeStartMs() ?: 0L }
            YoutubeResumeGate(remoteHistory, video, localPosition,
                onClose = { selectedVideo = null }, onLocalCheckpoint = { resume, first -> store.recordPlayback(video, resume, first) }) { initialPosition, checkpoint ->
            YoutubeNativePlayerDialog(
                provider = provider,
                video = video,
                profileId = currentProfile.id,
                touch = touch,
                onClose = { selectedVideo = null },
                onWatchPage = { selectedVideo = null; open(provider.watchUrl(video), false) },
                onExternalApp = { selectedVideo = null; open(youtubeExternalUrl(video), true) },
                initialPositionMs = initialPosition,
                sponsorOrigin = sponsorOrigin,
                allowComments = !currentProfile.isKidsProfile,
                sponsorCategories = if (currentProfile.isKidsProfile) inheritedSponsorCategories
                    else library?.sponsorCategories ?: defaultYoutubeSponsorCategories,
                onCheckpoint = checkpoint,
            )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun YoutubeSponsorSetupDialog(touch: Boolean, onDismiss: () -> Unit) {
    val profileId = YoutubeNavigation.selection?.profileId ?: return
    if (KidsNavigation.isKidsProfile) return
    key(profileId) { ProfileYoutubeSponsorSetupDialog(touch, profileId, onDismiss) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProfileYoutubeSponsorSetupDialog(touch: Boolean, profileId: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val accent = resolveAccentColor(fallback = Color.White)
    val origin by remember(context.applicationContext, profileId) {
        profileYoutubeSponsorOrigin(context, profileId)
    }.collectAsState(initial = "")
    var input by rememberSaveable { mutableStateOf("") }
    var edited by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val normalized = normalizeSponsorOrigin(input)
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(origin) { if (!edited && !saving) input = origin }
    fun save(value: String) {
        if (saving) return
        saving = true; error = false; keyboard?.hide()
        scope.launch {
            try {
                if (YoutubeNavigation.selection?.profileId != profileId || KidsNavigation.isKidsProfile) return@launch
                saveProfileYoutubeSponsorOrigin(context, profileId, value)
                if (YoutubeNavigation.selection?.profileId == profileId && !KidsNavigation.isKidsProfile) onDismiss()
            }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = true }
            finally { saving = false }
        }
    }
    YoutubeAlertDialog(accent = accent, onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(stringResource(R.string.invidious_sponsorblock_settings)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.invidious_sponsorblock_hint))
                YoutubeField(input, { if (!saving) { edited = true; input = it.take(512); error = false } }, stringResource(R.string.invidious_sponsorblock_url),
                    accent, Modifier.focusRequester(focus), ImeAction.Done, touch) { normalized?.let(::save) }
                if (input.isNotBlank() && normalized == null) Text(stringResource(R.string.invidious_sponsorblock_invalid), color = MaterialTheme.colorScheme.error)
                if (error) Text(stringResource(R.string.youtube_save_failed), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { YoutubeButton(stringResource(R.string.youtube_save), accent, enabled = !saving && normalized != null) { normalized?.let(::save) } },
        dismissButton = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (origin.isNotBlank()) YoutubeButton(stringResource(R.string.invidious_sponsorblock_disable), accent, enabled = !saving) { save("") }
                YoutubeButton(stringResource(R.string.youtube_cancel), accent, enabled = !saving, onClick = onDismiss)
            }
        })
    LaunchedEffect(touch) { if (!touch) { withFrameNanos { }; runCatching { focus.requestFocus() } } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun YoutubeSponsorCategoriesDialog(initial: Set<String>, touch: Boolean, accent: Color,
                                          onDismiss: () -> Unit, onSave: (Set<String>) -> Unit) {
    var selected by remember { mutableStateOf(initial) }
    val focus = remember { FocusRequester() }
    val labels = listOf(R.string.invidious_sb_sponsor, R.string.invidious_sb_selfpromo, R.string.invidious_sb_interaction,
        R.string.invidious_sb_intro, R.string.invidious_sb_outro, R.string.invidious_sb_preview, R.string.invidious_sb_filler, R.string.invidious_sb_music)
    YoutubeAlertDialog(accent = accent, onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.invidious_sponsorblock_categories)) },
        text = {
            Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.invidious_sponsorblock_categories_hint))
                youtubeSponsorCategories.forEachIndexed { index, category ->
                    Box(if (index == 0) Modifier.focusRequester(focus) else Modifier) {
                        YoutubeButton((if (category in selected) "✓ " else "○ ") + stringResource(labels[index]), accent) {
                            selected = if (category in selected) selected - category else selected + category
                        }
                    }
                }
            }
        },
        confirmButton = { YoutubeButton(stringResource(R.string.invidious_sb_save_categories), accent) { onSave(canonicalSponsorCategories(selected)) } },
        dismissButton = { YoutubeButton(stringResource(R.string.youtube_cancel), accent, onClick = onDismiss) })
    LaunchedEffect(touch) { if (!touch) { withFrameNanos { }; runCatching { focus.requestFocus() } } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun YoutubeDetailsDialog(provider: YoutubeProvider, video: YoutubeVideo, library: YoutubeLibrary?, accent: Color, touch: Boolean,
                                 onClose: () -> Unit, onPlay: (YoutubeVideo) -> Unit, onChannel: (YoutubeChannel) -> Unit,
                                 onExternalApp: (YoutubeVideo) -> Unit,
                                 onChange: ((YoutubeLibrary) -> YoutubeLibrary) -> Unit,
                                 subscriptions: List<YoutubeChannel>, subscriptionEnabled: Boolean,
                                 remoteSubscriptions: Boolean, subscriptionError: Boolean, onSubscriptionRetry: () -> Unit,
                                 onSubscription: (YoutubeChannel, Boolean) -> Unit,
                                 remotePlaylists: List<DirectfinYoutubePlaylist>?, remotePlaylistEnabled: Boolean,
                                 remotePlaylistError: Boolean, onPlaylistRetry: () -> Unit,
                                 onPlaylistAdd: (String, String) -> Unit,
                                 remoteWatchLater: List<YoutubeVideo>, remoteWatchLaterEnabled: Boolean,
                                 remoteWatchLaterLoading: Boolean, remoteWatchLaterError: Boolean,
                                 onWatchLaterRetry: () -> Unit, onWatchLaterChange: (String, Boolean) -> Unit) {
    var details by remember(provider, video.id) { mutableStateOf<YoutubeDetails?>(null) }
    var loading by remember(provider, video.id) { mutableStateOf(true) }
    var failed by remember(provider, video.id) { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    val focus = remember { FocusRequester() }
    val descriptionFocus = remember(provider, video.id) { FocusRequester() }
    LaunchedEffect(provider, video.id, attempt) {
        loading = true; failed = false
        try { details = provider.details(video) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
        finally { loading = false }
    }
    val item = details?.video ?: video
    val channel = item.authorId?.let { YoutubeChannel(it, item.author) }
    val description = details?.description?.takeIf { it.isNotBlank() }
    val descriptionUp = if (!touch && description != null)
        Modifier.focusProperties { up = descriptionFocus } else Modifier
    YoutubeAlertDialog(accent = accent, onDismissRequest = onClose, title = { Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(item.author)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    YoutubeButton(stringResource(R.string.youtube_open_app), accent) { onExternalApp(item) }
                    if (channel != null) {
                        YoutubeButton(stringResource(R.string.invidious_view_channel), accent) { onChannel(channel) }
                        val subscribed = subscriptions.any { it.id == channel.id }
                        YoutubeButton(stringResource(if (subscribed) R.string.invidious_unsubscribe else R.string.invidious_subscribe), accent,
                            enabled = subscriptionEnabled && (remoteSubscriptions || subscribed || subscriptions.size < 200)) { onSubscription(channel, !subscribed) }
                        if (remoteSubscriptions && subscriptionError) {
                            Text(stringResource(R.string.directfin_subscription_write_failed))
                            YoutubeButton(stringResource(R.string.youtube_retry), accent, onClick = onSubscriptionRetry)
                        }
                    }
                    if (remotePlaylists != null) {
                        val saved = remoteWatchLater.any { it.id == item.id }
                        YoutubeButton(stringResource(if (saved) R.string.invidious_remove_later else R.string.invidious_add_later), accent,
                            enabled = remoteWatchLaterEnabled && (saved || remoteWatchLater.size < 500) && !directfinLocalVideo(item.id)) {
                            onWatchLaterChange(item.id, !saved)
                        }
                        if (remoteWatchLaterLoading) CircularProgressIndicator(color = accent, modifier = Modifier.size(24.dp))
                        if (remoteWatchLaterError) {
                            Text(stringResource(R.string.directfin_watch_later_failed))
                            YoutubeButton(stringResource(R.string.youtube_retry), accent, enabled = !remoteWatchLaterLoading, onClick = onWatchLaterRetry)
                        }
                    } else {
                        val saved = library?.watchLater?.any { it.id == item.id } == true
                        YoutubeButton(stringResource(if (saved) R.string.invidious_remove_later else R.string.invidious_add_later), accent,
                            enabled = library != null && (saved || library.watchLater.size < 100)) { onChange { it.toggleLater(item) } }
                    }
                }
                if (remotePlaylists != null) {
                    Text(stringResource(R.string.directfin_playlists_source))
                    if (remotePlaylistError) {
                        Text(stringResource(R.string.directfin_playlists_failed))
                        YoutubeButton(stringResource(R.string.youtube_retry), accent, onClick = onPlaylistRetry)
                    }
                    if (remotePlaylistEnabled) remotePlaylists.forEach { playlist ->
                        val saved = playlist.entries.any { it.video.id == item.id }
                        YoutubeButton(stringResource(if (saved) R.string.directfin_playlist_already_added else R.string.invidious_add_to_playlist, playlist.title), accent,
                            enabled = !saved && !directfinLocalVideo(item.id) && playlist.entries.size < 500) { onPlaylistAdd(playlist.id, item.id) }
                    }
                } else library?.playlists?.forEach { playlist ->
                    val saved = playlist.videos.any { it.id == item.id }
                    YoutubeButton(stringResource(if (saved) R.string.invidious_remove_from_playlist else R.string.invidious_add_to_playlist, playlist.name), accent,
                        enabled = saved || playlist.videos.size < 100) { onChange { it.togglePlaylist(playlist.id, item) } }
                }
                if (loading) CircularProgressIndicator(color = accent, modifier = Modifier.size(24.dp))
                if (failed) {
                    Text(stringResource(R.string.invidious_details_failed))
                    YoutubeButton(stringResource(R.string.youtube_retry), accent) { provider.clearMetadataCache(); attempt++ }
                }
                description?.let { text ->
                    if (touch) Text(text)
                    else key(provider, video.id) {
                        YoutubeTvDescription(text, accent, descriptionFocus, focus)
                    }
                }
            }
        }, confirmButton = {
            YoutubePill(stringResource(R.string.invidious_play), accent,
                modifier = descriptionUp.focusRequester(focus)) { onPlay(item) }
        }, dismissButton = {
            YoutubePill(stringResource(R.string.youtube_cancel), accent,
                modifier = descriptionUp, onClick = onClose)
        })
    LaunchedEffect(touch) { if (!touch) { withFrameNanos { }; runCatching { focus.requestFocus() } } }
}

/** A bounded, independently scrollable description is a D-pad focus target on TV.
 *  At either end, leave the arrow unconsumed so normal focus navigation can resume. */
@Composable
private fun YoutubeTvDescription(description: String, accent: Color,
                                 descriptionFocus: FocusRequester, playFocus: FocusRequester) {
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val step = with(LocalDensity.current) { 72.dp.toPx() }
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(8.dp)
    Box(Modifier.fillMaxWidth()
        .heightIn(max = 200.dp)
        .focusRequester(descriptionFocus)
        .focusProperties { down = playFocus }
        .onFocusChanged { focused = it.isFocused }
        .onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) false
            else {
                val delta = when (event.key) {
                    Key.DirectionDown -> if (scroll.canScrollForward) step else 0f
                    Key.DirectionUp -> if (scroll.canScrollBackward) -step else 0f
                    else -> 0f
                }
                if (delta == 0f) false
                else {
                    // Immediate steps also support repeated key events when held down.
                    scope.launch { scroll.scrollBy(delta) }
                    true
                }
            }
        }
        .border(2.dp, if (focused) accent else Color.Transparent, shape)
        .focusable()
        .padding(8.dp)) {
        Text(description, modifier = Modifier.fillMaxWidth().verticalScroll(scroll))
    }
}

@Composable
private fun YoutubeCreatePlaylistDialog(touch: Boolean, accent: Color, existingNames: List<String>, onClose: () -> Unit, onCreate: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    val valid = name.trim().isNotBlank() && existingNames.none { it.equals(name.trim(), true) }
    val focus = remember { FocusRequester() }
    YoutubeAlertDialog(accent = accent, onDismissRequest = onClose, title = { Text(stringResource(R.string.invidious_new_playlist)) },
        text = { YoutubeField(name, { name = it.take(80) }, stringResource(R.string.invidious_playlist_name), accent, Modifier.focusRequester(focus), ImeAction.Done, touch) { if (valid) onCreate(name.trim()) } },
        confirmButton = { YoutubeButton(stringResource(R.string.invidious_confirm), accent, enabled = valid) { onCreate(name.trim()) } },
        dismissButton = { YoutubeButton(stringResource(R.string.youtube_cancel), accent, onClick = onClose) })
    LaunchedEffect(touch) { if (!touch) { withFrameNanos { }; runCatching { focus.requestFocus() } } }
}

/** Adult-only instance setup, hosted by AppNavigation, not by the optional YouTube tab. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun YoutubeSetupDialog(touch: Boolean, onDismiss: () -> Unit, profileId: String? = YoutubeNavigation.selection?.profileId) {
    val selection = YoutubeNavigation.selection ?: return
    if (profileId == null || selection.profileId != profileId || selection.loading || KidsNavigation.isKidsProfile) return
    key(profileId) { YoutubeConnectionDialog(touch, profileId, selection, onDismiss) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun YoutubeConnectionDialog(touch: Boolean, profileId: String, selection: YoutubeDeviceSelection, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val accent = resolveAccentColor(fallback = Color.White)
    var directfinMode by remember { mutableStateOf(selection.directfinSelected) }
    var input by remember { mutableStateOf(selection.invidiousOrigin) }
    var directfinUrl by remember { mutableStateOf(selection.directfin?.origin.orEmpty()) }
    // Never use rememberSaveable, clipboard, URLs, or cloud state for the reusable key.
    var apiKey by remember { mutableStateOf("") }
    var edited by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var connected by remember { mutableStateOf(false) }
    val invalidUrl = stringResource(R.string.youtube_invalid_url)
    val saveFailed = stringResource(R.string.youtube_connection_save_failed)
    val invalidDirectfin = stringResource(R.string.youtube_directfin_invalid)
    val failed = stringResource(R.string.youtube_directfin_connection_failed)
    val denied = stringResource(R.string.youtube_directfin_denied)
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(selection) {
        if (!edited && !saving) {
            directfinMode = selection.directfinSelected
            input = selection.invidiousOrigin
            directfinUrl = selection.directfin?.origin.orEmpty()
        }
    }
    fun active() = YoutubeNavigation.selection?.profileId == profileId && !KidsNavigation.isKidsProfile
    fun changed() { edited = true; error = null; connected = false }
    fun saveStandalone(value: String) {
        if (saving || !active()) return
        val normalized = if (value.isBlank()) "" else normalizeYoutubeOrigin(value)
        if (normalized == null) { error = invalidUrl; return }
        saving = true; error = null; keyboard?.hide()
        scope.launch {
            try {
                saveProfileStandaloneYoutube(context, profileId, normalized)
                if (active()) onDismiss()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = saveFailed }
            finally { saving = false }
        }
    }
    fun connect(save: Boolean) {
        if (saving || !active()) return
        val origin = normalizeYoutubeOrigin(directfinUrl)
        val typedKey = apiKey.trim()
        val candidate = if (origin == null) null else if (typedKey.isEmpty()) {
            selection.directfin?.takeIf { it.origin == origin }
        } else runCatching { DirectfinYoutubeConnection(origin, typedKey) }.getOrNull()
        if (candidate == null) { error = invalidDirectfin; return }
        saving = true; connected = false; error = null; keyboard?.hide()
        scope.launch {
            try {
                candidate.testConnection()
                if (!active()) return@launch
                if (save) {
                    if (typedKey.isNotEmpty()) saveDirectfinDeviceConnection(context, profileId, candidate.origin, typedKey)
                    else verifySavedDirectfinDeviceConnection(context, profileId, candidate)
                    apiKey = ""
                    onDismiss()
                } else connected = true
            } catch (e: CancellationException) { throw e }
            catch (e: DirectfinConnectionHttpException) { error = if (e.status == 401 || e.status == 403) denied else failed }
            catch (_: Exception) { error = if (save) saveFailed else failed }
            finally { saving = false }
        }
    }
    YoutubeAlertDialog(
        accent = accent,
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(stringResource(R.string.youtube_settings)) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.youtube_backend))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    YoutubeButton(if (!directfinMode) "✓ Invidious" else "Invidious", accent, enabled = !saving) { changed(); directfinMode = false; apiKey = "" }
                    YoutubeButton(if (directfinMode) "✓ Directfin" else "Directfin", accent, enabled = !saving) { changed(); directfinMode = true }
                }
                if (directfinMode) {
                    Text(stringResource(R.string.youtube_directfin_hint))
                    YoutubeField(directfinUrl, { if (!saving) { changed(); directfinUrl = it; apiKey = "" } }, stringResource(R.string.youtube_directfin_url),
                        accent, Modifier.focusRequester(firstFocus), ImeAction.Next, touch) { }
                    YoutubeField(apiKey, { if (!saving) { changed(); apiKey = it.take(256) } }, stringResource(R.string.youtube_directfin_key),
                        accent, Modifier, ImeAction.Done, touch, secret = true) { connect(false) }
                    if (selection.directfin != null && selection.directfin.origin == normalizeYoutubeOrigin(directfinUrl)) Text(stringResource(R.string.youtube_directfin_key_saved))
                    YoutubeButton(stringResource(R.string.youtube_directfin_test), accent, enabled = !saving) { connect(false) }
                } else {
                    Text(stringResource(R.string.youtube_setup_hint))
                    YoutubeField(input, { if (!saving) { changed(); input = it } }, stringResource(R.string.youtube_instance_url),
                        accent, Modifier.focusRequester(firstFocus), ImeAction.Done, touch) { if (input.isNotBlank()) saveStandalone(input) }
                }
                if (saving) CircularProgressIndicator(color = accent, modifier = Modifier.size(24.dp))
                if (connected) Text(stringResource(R.string.youtube_directfin_connected), color = accent)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                LaunchedEffect(touch, directfinMode) {
                    if (!touch) { withFrameNanos { }; runCatching { firstFocus.requestFocus() } }
                }
            }
        },
        confirmButton = {
            YoutubeButton(stringResource(R.string.youtube_save), accent, enabled = !saving && (if (directfinMode) directfinUrl.isNotBlank() else input.isNotBlank())) {
                if (directfinMode) connect(true) else saveStandalone(input)
            }
        },
        dismissButton = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (selection.directfinSelected || selection.invidiousOrigin.isNotBlank()) YoutubeButton(stringResource(R.string.youtube_disable), accent, enabled = !saving) { saveStandalone("") }
                YoutubeButton(stringResource(R.string.youtube_cancel), accent, enabled = !saving, onClick = onDismiss)
            }
        }
    )
}

/** Bridge the TV Material3 palette for all standard Material3 YouTube dialogs. */
@Composable
internal fun YoutubeAlertDialog(
    accent: Color,
    onDismissRequest: () -> Unit,
    title: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: @Composable () -> Unit,
    text: (@Composable () -> Unit)? = null,
) {
    val palette = com.arflix.tv.ui.theme.LocalArvioColors.current
    MaterialTheme(colorScheme = darkColorScheme(
        primary = accent,
        onPrimary = Color.Black,
        surface = palette.backgroundElevated,
        onSurface = palette.textPrimary,
        onSurfaceVariant = palette.textSecondary,
        outline = Color(0xFF888888),
        error = Color(0xFFFF8A80)
    )) {
        AlertDialog(
            onDismissRequest = onDismissRequest,
            containerColor = palette.backgroundElevated,
            titleContentColor = palette.textPrimary,
            textContentColor = palette.textSecondary,
            title = title,
            text = text,
            confirmButton = confirmButton,
            dismissButton = dismissButton,
        )
    }
}

@Composable
private fun YoutubeField(value: String, change: (String) -> Unit, label: String, accent: Color, modifier: Modifier, ime: ImeAction, touch: Boolean, voiceSearch: VoiceSearch? = null, secret: Boolean = false, submit: () -> Unit) {
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val micFocus = remember { FocusRequester() }
    var micFocused by remember { mutableStateOf(false) }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val towardMic = if (rtl) Key.DirectionLeft else Key.DirectionRight
    OutlinedTextField(value = value, onValueChange = change,
        label = { Text(if (voiceSearch?.isListening == true) stringResource(R.string.search_voice_listening) else label) }, singleLine = true,
        modifier = modifier.fillMaxWidth().onPreviewKeyEvent { event ->
            // Let the microphone handle its own Enter/Center click rather than opening the IME.
            if (touch || micFocused) return@onPreviewKeyEvent false
            if (voiceSearch?.isAvailable == true && !keyboardVisible && event.key == towardMic) {
                if (event.type == KeyEventType.KeyDown) micFocus.requestFocus()
                return@onPreviewKeyEvent true
            }
            when (event.key) {
                Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> { if (event.type == KeyEventType.KeyDown) keyboard?.show(); true }
                Key.DirectionUp -> { if (event.type == KeyEventType.KeyDown) focus.moveFocus(FocusDirection.Up); true }
                Key.DirectionDown -> { if (event.type == KeyEventType.KeyDown) focus.moveFocus(FocusDirection.Down); true }
                else -> false
            }
        },
        trailingIcon = if (voiceSearch?.isAvailable == true) {
            {
                IconButton(onClick = { keyboard?.hide(); voiceSearch.toggle() },
                    modifier = Modifier.focusRequester(micFocus).onFocusChanged { micFocused = it.isFocused }
                        .testTag("youtube-search-voice")) {
                    Box(Modifier.size(34.dp).clip(CircleShape)
                        .background(when {
                            voiceSearch.isListening -> Color(0xFFEC4899)
                            micFocused -> accent
                            else -> Color.White.copy(alpha = 0.08f)
                        }), contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Mic, contentDescription = stringResource(R.string.search_voice),
                            tint = if (micFocused && !voiceSearch.isListening) Color.Black else Color.White,
                            modifier = Modifier.size(18.dp))
                    }
                }
            }
        } else null,
        visualTransformation = if (secret) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = KeyboardOptions(imeAction = ime, keyboardType = if (secret) androidx.compose.ui.text.input.KeyboardType.Password else androidx.compose.ui.text.input.KeyboardType.Text),
        keyboardActions = KeyboardActions(onDone = { submit() }, onSearch = { submit() }),
        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = accent, cursorColor = accent, focusedLabelColor = accent, focusedTextColor = Color.White, unfocusedTextColor = Color.White))
}

@Composable
internal fun YoutubeButton(label: String, accent: Color, enabled: Boolean = true, onClick: () -> Unit) {
    YoutubePill(label, accent, enabled = enabled, onClick = onClick)
}

/** Match the Music tab's pill shape, muted outline and white TV focus treatment. */
@Composable
private fun YoutubePill(label: String, accent: Color, enabled: Boolean = true,
                        selected: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(24.dp)
    val fill = when {
        focused && enabled -> Color.White
        selected && enabled -> Color.White.copy(alpha = 0.26f)
        else -> Color.Transparent
    }
    val content = when {
        focused && enabled -> Color.Black
        selected && enabled -> Color.White
        else -> Color.White.copy(alpha = 0.72f)
    }
    OutlinedButton(onClick = onClick, enabled = enabled,
        modifier = modifier.onFocusChanged { focused = it.isFocused }, shape = shape,
        border = androidx.compose.foundation.BorderStroke(1.dp,
            if (focused || selected) Color.Transparent else Color.White.copy(alpha = if (enabled) 0.18f else 0.08f)),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 9.dp),
        colors = ButtonDefaults.outlinedButtonColors(containerColor = fill, contentColor = content,
            disabledContentColor = Color.White.copy(alpha = 0.3f))) {
        Text(label, maxLines = 2, overflow = TextOverflow.Ellipsis,
            fontWeight = if (selected || focused) androidx.compose.ui.text.font.FontWeight.Bold
            else androidx.compose.ui.text.font.FontWeight.SemiBold)
    }
}

@Composable
private fun YoutubeSettingsGear(onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp)
        .onFocusChanged { focused = it.isFocused }
        .clip(CircleShape).background(if (focused) Color.White else Color.White.copy(alpha = 0.12f))) {
        Icon(Icons.Default.Settings, contentDescription = stringResource(R.string.settings),
            tint = if (focused) Color.Black else Color.White, modifier = Modifier.size(24.dp))
    }
}

@Composable
private fun YoutubeListLabel(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Text(label, modifier = modifier.heightIn(min = 48.dp)
        .onFocusChanged { focused = it.isFocused }
        .clip(RoundedCornerShape(8.dp))
        .background(if (focused) Color.White else Color.Transparent)
        .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
        color = if (focused) Color.Black else Color.White,
        style = MaterialTheme.typography.bodyLarge, maxLines = 3, overflow = TextOverflow.Ellipsis)
}

private data class YoutubeRowAction(
    val label: String,
    val enabled: Boolean = true,
    val onClick: () -> Unit,
)

/** Keep each collection item's actions beside its card and explicitly route D-pad focus
 *  between enabled controls in the same item, rather than relying on grid geometry. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun YoutubeVideoActionsLayout(
    listMode: Boolean,
    accent: Color,
    actions: List<YoutubeRowAction>,
    card: @Composable (Modifier, Boolean) -> Unit,
) {
    if (!listMode) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            card(Modifier, false)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                actions.forEach { action ->
                    YoutubeButton(action.label, accent, enabled = action.enabled, onClick = action.onClick)
                }
            }
        }
        return
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val compact = maxWidth < 560.dp
        val columns = if (compact) 1 else 2
        val actionsWidth = if (compact) minOf(maxWidth * 0.42f, 160.dp)
            else minOf(maxWidth * 0.38f, 380.dp)
        val horizontalSummary = maxWidth - actionsWidth - 12.dp >= 330.dp
        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        val cardFocus = remember { FocusRequester() }
        val actionFocus = remember(actions.size) { List(actions.size) { FocusRequester() } }
        val enabledIndices = actions.indices.filter { actions[it].enabled }
        val cardModifier = Modifier.focusRequester(cardFocus).focusProperties {
            enabledIndices.firstOrNull()?.let { index ->
                if (rtl) left = actionFocus[index] else right = actionFocus[index]
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                card(cardModifier, horizontalSummary)
            }
            Column(Modifier.width(actionsWidth), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                actions.indices.chunked(columns).forEach { rowIndices ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        rowIndices.forEach { index ->
                            val action = actions[index]
                            val previous = rowIndices.lastOrNull { it < index && actions[it].enabled }
                            val next = rowIndices.firstOrNull { it > index && actions[it].enabled }
                            val row = index / columns
                            val column = index % columns
                            // Skip disabled actions and keep the nearest column when moving vertically.
                            val above = enabledIndices.filter { it / columns < row }
                                .maxOfOrNull { it / columns }?.let { targetRow ->
                                    enabledIndices.filter { it / columns == targetRow }
                                        .minByOrNull { kotlin.math.abs(it % columns - column) }
                                }
                            val below = enabledIndices.filter { it / columns > row }
                                .minOfOrNull { it / columns }?.let { targetRow ->
                                    enabledIndices.filter { it / columns == targetRow }
                                        .minByOrNull { kotlin.math.abs(it % columns - column) }
                                }
                            val towardCard = previous?.let { actionFocus[it] } ?: cardFocus
                            val modifier = Modifier.weight(1f).focusRequester(actionFocus[index]).focusProperties {
                                if (rtl) {
                                    right = towardCard
                                    next?.let { left = actionFocus[it] }
                                } else {
                                    left = towardCard
                                    next?.let { right = actionFocus[it] }
                                }
                                above?.let { up = actionFocus[it] }
                                below?.let { down = actionFocus[it] }
                            }
                            YoutubePill(action.label, accent, enabled = action.enabled,
                                modifier = modifier, onClick = action.onClick)
                        }
                        // Keep the last single button aligned with the first column on wide screens.
                        if (columns == 2 && rowIndices.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

/** Library cards retain the same authenticated artwork and metadata as grid cards. */
@Composable
private fun YoutubeVideoSummary(listMode: Boolean, touch: Boolean,
                                artwork: @Composable (Modifier) -> Unit,
                                metadata: @Composable () -> Unit) {
    if (listMode) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            artwork(Modifier.width(if (touch) 112.dp else 184.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp)))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) { metadata() }
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            artwork(Modifier.fillMaxWidth().aspectRatio(16f / 9f))
            metadata()
        }
    }
}

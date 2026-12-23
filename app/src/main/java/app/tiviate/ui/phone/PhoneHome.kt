package app.tiviate.ui.phone

import androidx.compose.foundation.layout.isImeVisible
import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import app.tiviate.data.AppSettings
import app.tiviate.ui.LocalGraph
import app.tiviate.ui.components.FocusSurface
import app.tiviate.ui.components.ProgressLine
import app.tiviate.ui.components.Spinner
import app.tiviate.ui.components.formatTime
import app.tiviate.ui.components.minutesLeft
import app.tiviate.ui.components.progressOf
import app.tiviate.ui.components.rememberNow
import app.tiviate.ui.guide.FollowCustomGroup
import app.tiviate.ui.guide.groupEntries
import app.tiviate.ui.organise.ChannelSheet
import app.tiviate.ui.organise.SheetTarget
import app.tiviate.ui.player.ChannelRow
import app.tiviate.ui.player.PlayerViewModel
import app.tiviate.ui.player.Toast
import app.tiviate.ui.player.VideoSlot
import app.tiviate.ui.t
import app.tiviate.ui.tf
import app.tiviate.ui.theme.Tokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * The phone's Live screen (also tablets held upright): the video on top, what's on, the groups as chips
 * and the channel list below. Turning the phone sideways, or the fullscreen button, plays fullscreen.
 */
@Composable
fun PhoneHome() {
    val graph = LocalGraph.current
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val vm: PlayerViewModel = viewModel(factory = PlayerViewModel.factory(graph))
    val playback by graph.player.engine.state.collectAsStateWithLifecycle()
    val current by vm.current.collectAsStateWithLifecycle()
    val category by vm.category.collectAsStateWithLifecycle()
    val playlist by vm.playlist.collectAsStateWithLifecycle()
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val groups by vm.groups.collectAsStateWithLifecycle()
    val favorites by vm.favoriteKeys.collectAsStateWithLifecycle()
    val customGroups by vm.customGroups.collectAsStateWithLifecycle()
    val toast by vm.toast.collectAsStateWithLifecycle()
    val settings by graph.settings.screenSettings.collectAsStateWithLifecycle(AppSettings())
    val showCatchup = app.tiviate.ui.guide.rememberShowCatchup(playlist?.id, settings.showCatchupGroup)
    FollowCustomGroup(category, customGroups) { vm.selectCategory(it) }
    val channels = vm.channels.collectAsLazyPagingItems()
    val now = rememberNow()
    var sheet by remember { mutableStateOf<SheetTarget?>(null) }
    // The playlist and group load; the last channel plays if "Open last channel fullscreen on start" (GitHub issue #8)
    // or "Play the last channel when Tiviate opens" (discussion #42) says so, else a tap plays.
    LifecycleStartEffect(Unit) {
        vm.ensurePlaying(autoplay = null)
        onStopOrDispose { }
    }
    // The video is in view here: Home can switch to picture-in-picture, as from fullscreen (GitHub issue #8).
    androidx.compose.runtime.DisposableEffect(Unit) {
        graph.player.fullscreenVisible = true
        onDispose { graph.player.fullscreenVisible = false }
    }
    fun fullscreen() { (context as? Activity)?.let { Rotation.fullscreen(it, on = true) } }

    Column(Modifier.fillMaxSize().testTag("phone_home")) {
        // ---- Video ----
        var controls by remember { mutableStateOf(false) }
        // Each touch restarts the 3.5 s; no double-tap, so a single tap answers at once.
        var touchedAt by remember { mutableStateOf(0L) }
        LaunchedEffect(controls, touchedAt) { if (controls) { delay(3_500); controls = false } }
        fun touched() { touchedAt = android.os.SystemClock.uptimeMillis() }
        Box(
            Modifier.fillMaxWidth().aspectRatio(16f / 9f).testTag("phone_video")
                .pointerInput(Unit) { detectTapGestures(onTap = { controls = !controls; touched() }) },
            contentAlignment = Alignment.Center,
        ) {
            val key = current?.let { "${it.playlistId}:${it.stableKey}" }
            VideoSlot(settings.displayModeFor(key), settings.zoomPercent, Modifier.fillMaxSize())
            when {
                playback.channelKey == null -> FocusSurface(
                    onClick = { vm.ensurePlaying(autoplay = true) }, container = Color.Transparent, shape = Tokens.PillShape, scale = 1f,
                    modifier = Modifier.testTag("phone_play_last"),
                ) { Icon(Icons.Rounded.PlayCircle, contentDescription = t("Play"), tint = Tokens.Text, modifier = Modifier.size(64.dp)) }
                playback.issue != null -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val shieldReason = playback.issueDetail?.takeIf { it.startsWith("Galileo Shield: ") }?.removePrefix("Galileo Shield: ")
                    Text(t(if (shieldReason != null) "Galileo Shield stopped playback" else playback.issue!!.title), style = TextStyle(color = Tokens.Text, fontSize = Tokens.BodySize))
                    if (shieldReason != null) Text(t(shieldReason), style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize), modifier = Modifier.padding(horizontal = 12.dp))
                    app.tiviate.ui.components.ActionButton(t("Try again"), { graph.player.retry() })
                }
                playback.isBuffering -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Spinner(40.dp)
                    playback.notice?.let { Text(t(it), style = TextStyle(color = Tokens.Text, fontSize = Tokens.CaptionSize), modifier = Modifier.padding(horizontal = 12.dp)) }
                }
            }
            if (controls && playback.channelKey != null) {
                Row(
                    Modifier.fillMaxSize().background(Tokens.Scrim),
                    horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically,
                ) {
                    RoundButton(Icons.Rounded.SkipPrevious, t("Previous channel")) { touched(); vm.zap(forward = false) }
                    RoundButton(if (playback.isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause, if (playback.isPaused) t("Play") else t("Pause")) { touched(); vm.togglePause() }
                    RoundButton(Icons.Rounded.SkipNext, t("Next channel")) { touched(); vm.zap(forward = true) }
                    // GitHub #87: a frozen stream starts again without zapping away and back.
                    RoundButton(Icons.Rounded.Refresh, t("Reload")) { touched(); graph.player.retry() }
                    RoundButton(Icons.Rounded.Tune, t("Options")) {
                        // The full player options (audio, subtitles, display, zoom, sleep…) as on TV, in fullscreen.
                        vm.open(app.tiviate.ui.player.Overlay.Options)
                        fullscreen()
                    }
                    RoundButton(Icons.Rounded.Fullscreen, t("Fullscreen")) { fullscreen() }
                }
                // Films and rewindable live channels: the seek bar along the bottom of the video. From the archive, its
                // Live button plays the channel live again (Sofiane: Go to Live on the progress bar).
                val archived by graph.player.catchup.collectAsStateWithLifecycle()
                app.tiviate.ui.player.SeekBar(
                    graph.player.engine, Modifier.align(Alignment.BottomCenter).padding(horizontal = 8.dp), onUse = ::touched,
                    span = archived?.let { it.startMs to it.stopMs },
                    onLive = { current?.let { graph.player.tune(it, playlist?.userAgent) } },
                )
            }
        }

        // ---- What's on ----
        NowStrip(vm, now, source = if (settings.showPlaylistAndGroup) playlist?.name else null, descriptions = settings.guideDescriptions)

        // ---- Below the video: the channels, this channel's programmes or the guide (the video keeps playing) ----
        val view = PhoneHomeView.current
        // The playlist above the three views, for all of them (it was a chip among the groups, on Channels only).
        var pickingPlaylist by remember { mutableStateOf(false) }
        if (pickingPlaylist) PlaylistPicker(playlists, playlist?.id, { vm.switchPlaylist(it.id) }) { pickingPlaylist = false }

        // Channel search in place (the search icon at the end of the row): results replace the list, the video plays on.
        var searching by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
        var query by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
        fun closeSearch() { searching = false; query = "" }
        androidx.activity.compose.BackHandler(enabled = searching) { closeSearch() }
        val switcher: (@Composable () -> Unit)? = if (playlists.count { it.enabled } > 1) ({ PlaylistSwitcher(playlist?.name ?: t("Playlists")) { pickingPlaylist = true } }) else null
        if (searching) ChannelSearchBar(query, { query = it }, ::closeSearch) else ViewChips(view, guide = settings.guideScreen, leading = switcher) { searching = true }
        if (searching) {
            val q = query.trim()
            val found by androidx.compose.runtime.produceState(emptyList<app.tiviate.data.db.ChannelEntity>(), q, playlist?.id) {
                kotlinx.coroutines.delay(200) // not a query per key
                value = playlist?.id?.takeIf { q.isNotEmpty() }?.let { graph.channels.searchChannels(it, q, settings.searchFavoritesFirst) }.orEmpty()
            }
            LaunchedEffect(found) { vm.loadNowNext(found.mapNotNull { it.epgRef }) }
            Box(Modifier.weight(1f).fillMaxWidth().background(Tokens.Background)) {
                if (q.isNotEmpty() && found.isEmpty()) Text(
                    tf("Nothing found for “%s”", q), modifier = Modifier.align(Alignment.TopCenter).padding(24.dp).testTag("phone_channel_search_none"),
                    style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.BodySize),
                )
                LazyColumn(Modifier.fillMaxSize().testTag("phone_channel_search_results"), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
                    items(found.size, key = { found[it].id }) { i ->
                        val ch = found[i]
                        ChannelRow(
                            channel = ch, isPlaying = ch.stableKey == current?.stableKey, isFavorite = ch.stableKey in favorites,
                            info = ch.epgRef?.let { vm.nowNext[it] }, now = now, showNumber = settings.showChannelNumbers,
                            modifier = Modifier.testTag("phone_channel_found_$i"),
                            onClick = { if (ch.stableKey == current?.stableKey && playback.channelKey != null) fullscreen() else vm.tune(ch) },
                            onLongClick = { sheet = SheetTarget(ch.playlistId, ch, category) },
                            onLogoClick = { closeSearch(); PhoneHomeView.showProgrammes(ch) },
                        )
                    }
                }
            }
        } else if (view == PhoneView.GUIDE) {
            PhoneGuide(Modifier.weight(1f).fillMaxWidth(), embedded = true)
        } else if (view == PhoneView.PROGRAMMES) {
            ThisChannel(vm, PhoneHomeView.programmesOf ?: current, current, playlist, settings, now, Modifier.weight(1f).fillMaxWidth())
        } else {
        GroupChips(
            all = remember(groups, playlists, playlist?.id, customGroups, settings.showAllChannels, settings.showFavoritesGroup, settings.showRecentGroup, settings.favoritesOnly, showCatchup, settings.allPlaylistsChannels) {
                groupEntries(groups, playlists, playlist?.id, customGroups, settings.showAllChannels, settings.showFavoritesGroup, settings.showRecentGroup, settings.favoritesOnly, showCatchup, allPlaylistsChannels = settings.allPlaylistsChannels)
            },
            selected = category,
            onPick = { vm.selectCategory(it) },
            onSwitch = { vm.switchPlaylist(it.id) },
            sections = settings.playlistSections, playlists = playlists, activeId = playlist?.id,
            playlistsElsewhere = true,
        )
        val listState = rememberLazyListState()
        LaunchedEffect(listState, channels) {
            snapshotFlow { listState.layoutInfo.visibleItemsInfo.map { it.index } }
                .distinctUntilChanged()
                .debounce(120) // not a query per row while flinging
                .collect { indices -> vm.loadNowNext(indices.filter { it < channels.itemCount }.mapNotNull { channels.peek(it)?.epgRef }) }
        }
        LaunchedEffect(category) { listState.scrollToItem(0) }
        // Open on the playing channel: the list state is new whenever this view re-enters
        // the composition (e.g. after switching between the channels and the guide below
        // the video), and without this the playing channel must be found by scrolling.
        var openedOnPlaying by remember { mutableStateOf(false) }
        // Keyed on the count too: the list loads after the first composition (review of PR #62).
        LaunchedEffect(channels.itemCount > 0, current) {
            val ch = current ?: return@LaunchedEffect
            if (openedOnPlaying || channels.itemCount == 0) return@LaunchedEffect
            val pos = vm.positionOf(category, ch)
            // Hop to main: the Room query resumes on a db thread, and scrolling forces a remeasure
            // that must run there (Compose test: SnapshotStateObserver multithreaded access).
            if (pos > 0) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { listState.scrollToItem((pos - 2).coerceAtLeast(0)) }
            // Marked even at pos 0: otherwise later zaps would keep dragging the list to each new channel.
            openedOnPlaying = true
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().background(Tokens.Background)) {
            // Tablets held upright have room for what's on next beside each channel.
            val wide = maxWidth >= 600.dp
            if (channels.itemCount == 0) {
                Text(t("No channels here yet"), modifier = Modifier.align(Alignment.Center), style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.BodySize))
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().testTag("phone_channel_list"),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            ) {
                items(count = channels.itemCount, key = channels.itemKey { it.id }, contentType = { "channel" }) { index ->
                    val ch = channels[index]
                    val info = ch?.epgRef?.let { vm.nowNext[it] }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ChannelRow(
                            channel = ch,
                            isPlaying = ch != null && ch.stableKey == current?.stableKey,
                            isFavorite = ch != null && ch.stableKey in favorites,
                            info = info,
                            now = now,
                            showNumber = settings.showChannelNumbers,
                            modifier = Modifier.weight(1f).testTag("phone_channel_$index"),
                            onClick = {
                                ch ?: return@ChannelRow
                                // Tapping the channel already playing goes fullscreen.
                                if (ch.stableKey == current?.stableKey && playback.channelKey != null) fullscreen() else vm.tune(ch)
                            },
                            onLongClick = { ch?.let { sheet = SheetTarget(it.playlistId, it, category) } },
                            onLogoClick = { ch?.let { PhoneHomeView.showProgrammes(it) } },
                        )
                        if (wide) {
                            Text(
                                info?.next?.let { tf("Next  %s  %s", formatTime(it.startMs), it.title) } ?: "",
                                modifier = Modifier.width(280.dp).padding(start = 12.dp), maxLines = 2, overflow = TextOverflow.Ellipsis,
                                style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize),
                            )
                        }
                    }
                }
            }
        }
        }
        // Typing a channel's name: the keyboard's room goes to the results, not to the tabs riding up on it.
        @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
        val typing = searching && androidx.compose.foundation.layout.WindowInsets.isImeVisible
        if (!typing) PhoneBottomBar(if (view == PhoneView.GUIDE) PhoneTab.GUIDE else PhoneTab.LIVE, onHome = true)
    }
    sheet?.let { s -> ChannelSheet(s, onClose = { sheet = null }, onMessage = vm::showToast, onProgrammes = s.channel?.let { c -> { PhoneHomeView.showProgrammes(c) } }) }
    toast?.let { Toast(it) }
}

/**
 * A channel's programmes below the video (GitHub issues #5 and #6): the playing one, or one picked by its logo or
 * its menu. A tap on what's on now plays it; other programmes show their card (Watch plays what aired from the archive).
 */
@Composable
private fun ThisChannel(
    vm: PlayerViewModel, channel: app.tiviate.data.db.ChannelEntity?, playing: app.tiviate.data.db.ChannelEntity?,
    playlist: app.tiviate.data.db.PlaylistEntity?, settings: AppSettings, now: Long, modifier: Modifier,
) {
    val graph = LocalGraph.current
    val programmes = app.tiviate.ui.guide.rememberChannelProgrammes(channel, settings.epgPastDays, now, settings.catchupGuess)
    val state = rememberLazyListState()
    LaunchedEffect(channel?.stableKey, programmes.isNotEmpty()) {
        if (programmes.isNotEmpty()) state.scrollToItem((app.tiviate.ui.guide.onAirIndex(programmes, System.currentTimeMillis()) - 2).coerceAtLeast(0))
    }
    var details by remember { mutableStateOf<app.tiviate.ui.guide.FocusBlock?>(null) }
    val other = channel != null && channel.stableKey != playing?.stableKey
    Column(modifier.background(Tokens.Background)) {
        // Which channel this is; another channel than the one playing gets Watch.
        if (channel != null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                app.tiviate.ui.components.ChannelLogo(channel, 32.dp)
                Text(channel.name, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = Tokens.Text, fontSize = Tokens.BodySize, fontWeight = FontWeight.SemiBold))
                if (other) app.tiviate.ui.components.ActionButton(t("Watch"), { vm.tune(channel) }, tag = "phone_programmes_watch")
            }
        }
        app.tiviate.ui.guide.ChannelProgrammes(channel, programmes, now, selected = null, state = state, guessCatchup = settings.catchupGuess, descriptions = settings.guideDescriptions, modifier = Modifier.weight(1f).fillMaxWidth()) { p ->
            val nowMs = System.currentTimeMillis()
            // What's on now on another channel (or after catch-up) plays at once; everything else, the programme
            // already playing included, shows its card with the description (GitHub #72).
            if (channel != null && p.startMs <= nowMs && nowMs < p.stopMs && (other || graph.player.catchup.value != null)) vm.tune(channel)
            else details = app.tiviate.ui.guide.FocusBlock(p.startMs, p.stopMs, p)
        }
    }
    val ch = channel ?: return
    details?.let { block ->
        ProgrammeDetails(ch, block, now, onWatch = {
            details = null
            val aired = block.stopMs <= System.currentTimeMillis()
            if (!aired || !graph.player.playCatchup(ch, playlist, block.programme?.title, block.startMs, block.stopMs)) vm.tune(ch)
        }, onClose = { details = null })
    }
}

/**
 * The playing channel and its programme, with time left. [source]: the playlist's name with "Show playlist and group name"
 * on (Reddit: phones never showed that line); the group follows.
 */
@Composable
private fun NowStrip(vm: PlayerViewModel, now: Long, source: String? = null, descriptions: Boolean = false) {
    val current by vm.current.collectAsStateWithLifecycle()
    val ch = current
    LaunchedEffect(ch?.epgRef) { ch?.epgRef?.let { vm.loadNowNext(listOf(it)) } }
    Column(Modifier.fillMaxWidth().background(Tokens.Background).padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        if (ch == null) {
            Text(t("Tap a channel to start watching"), style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.BodySize))
            return@Column
        }
        val p = ch.epgRef?.let { vm.nowNext[it] }?.now
        // GitHub #229: from the archive, the programme being watched, not the one on air now.
        val archived by LocalGraph.current.player.catchup.collectAsStateWithLifecycle()
        Text(ch.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = Tokens.Cyan, fontSize = Tokens.CaptionSize, fontWeight = FontWeight.SemiBold))
        source?.let { listOfNotNull(it, ch.groupName).joinToString("  ·  ") }?.let {
            Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("phone_now_source"), style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize))
        }
        archived?.let { a ->
            Text(a.title ?: t("Catch-up"), maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = Tokens.Text, fontSize = Tokens.HeadingSize, fontWeight = FontWeight.SemiBold))
            Text(t("Catch-up") + "  ·  ${formatTime(a.startMs)} – ${formatTime(a.stopMs)}", style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize))
            return@Column
        }
        Text(p?.title ?: t("No programme information"), maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = Tokens.Text, fontSize = Tokens.HeadingSize, fontWeight = FontWeight.SemiBold))
        if (p != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${formatTime(p.startMs)} – ${formatTime(p.stopMs)}", style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize))
                ProgressLine(progressOf(p.startMs, p.stopMs, now), Modifier.weight(1f))
                Text(tf("%d min left", minutesLeft(p.stopMs, now)), style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize))
            }
            // GitHub #146 (trmdi): phones showed a description only in a programme's details; the TV shows it under the list.
            if (descriptions) p.description?.takeIf { it.isNotBlank() }?.let {
                Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("phone_now_description"), style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize))
            }
        }
    }
}

@Composable
private fun RoundButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    FocusSurface(onClick = onClick, container = Tokens.Scrim, shape = Tokens.PillShape, scale = 1f) {
        Icon(icon, contentDescription = label, tint = Tokens.Text, modifier = Modifier.padding(12.dp).size(30.dp))
    }
}

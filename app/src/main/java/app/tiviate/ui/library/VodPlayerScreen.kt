package app.tiviate.ui.library

import android.app.Activity
import android.content.pm.ActivityInfo
import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import app.tiviate.data.AppSettings
import app.tiviate.data.LibraryRepository
import app.tiviate.data.MetaRepository
import app.tiviate.data.SubQuery
import app.tiviate.core.meta.SubHit
import app.tiviate.player.ExternalSubtitle
import androidx.compose.runtime.rememberCoroutineScope
import java.io.File
import java.util.Locale
import app.tiviate.data.db.TitlePrefEntity
import app.tiviate.data.VodPlay
import app.tiviate.ui.FormFactor
import app.tiviate.ui.LocalFormFactor
import app.tiviate.ui.LocalGraph
import app.tiviate.ui.LocalNavigator
import app.tiviate.ui.Screen
import app.tiviate.ui.components.ActionButton
import app.tiviate.ui.components.Spinner
import app.tiviate.ui.player.Choice
import app.tiviate.ui.player.ChoiceDialog
import app.tiviate.ui.player.SeekBar
import app.tiviate.ui.player.VideoSlot
import app.tiviate.ui.player.sideSwipes
import app.tiviate.ui.player.focusSoon
import app.tiviate.ui.t
import app.tiviate.ui.tf
import app.tiviate.ui.theme.Tokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch

private const val STEP_MS = 10_000L

/**
 * A film or episode, fullscreen. Remote: Left/Right move 10 s, OK shows the controls (seek bar, pause,
 * sound, subtitles), Play/Pause and rewind/fast-forward keys work; Back leaves. Touch: tap for the
 * controls. Where it stopped is saved every few seconds, so it can carry on later.
 */
@Composable
fun VodPlayerScreen(item: VodPlay) {
    val graph = LocalGraph.current
    val nav = LocalNavigator.current
    val engine = graph.player.engine
    val context = LocalContext.current
    val touch = LocalFormFactor.current != FormFactor.TV
    val settings by graph.settings.screenSettings.collectAsStateWithLifecycle(AppSettings())
    val playback by engine.state.collectAsStateWithLifecycle()
    val ended by graph.player.vodEnded.collectAsState()
    var controls by remember { mutableStateOf(true) }
    var touchedAt by remember { mutableLongStateOf(0L) }
    var picker by remember { mutableStateOf<String?>(null) }
    val root = remember { FocusRequester() }
    val pause = remember { FocusRequester() }
    fun touched() { touchedAt = android.os.SystemClock.uptimeMillis() }
    // Still watching?: any key or touch during this episode shows someone is there. Per item: this screen stays
    // the same composable from one episode to the next.
    var hadInput by remember(item) { mutableStateOf(false) }
    var stillWatching by remember(item) { mutableStateOf<VodPlay?>(null) }

    // Phones turn sideways for films; the system bars hide (AppRoot).
    if (LocalFormFactor.current == FormFactor.PHONE) {
        DisposableEffect(Unit) {
            val activity = context as? Activity
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            onDispose { activity?.let { app.tiviate.ui.phone.Rotation.free(it) } }
        }
    }

    fun save() {
        if (item.itemKey.startsWith("recording:")) return // recordings aren't in Continue watching
        val info = engine.seekInfo() ?: return
        graph.appScope.launch { graph.library.saveProgress(item, info.positionMs, info.durationMs) }
    }
    // GitHub #179: leaving for the home screen stops playback (the provider's connection is freed); back on screen, the
    // film or recording starts again where it was instead of leaving a black screen.
    var startAt by remember(item) { mutableLongStateOf(item.startAtMs) }
    var session by remember(item) { mutableIntStateOf(0) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, item) {
        var left = false
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                // Before the app stops the player (MainActivity.onStop runs this first).
                androidx.lifecycle.Lifecycle.Event.ON_STOP -> { left = true; engine.seekInfo()?.positionMs?.let { startAt = it }; save() }
                androidx.lifecycle.Lifecycle.Event.ON_START -> if (left) { left = false; if (engine.state.value.channelKey == null) session++ }
                else -> {}
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    // The player lives on the main thread; the lookup below may resume elsewhere (it did in tests).
    LaunchedEffect(item, session) { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
        // A subtitle chosen from the internet for this title comes back with it.
        val saved = if (item.itemKey.startsWith("recording:")) null
            else graph.library.pref(item.playlistId, LibraryRepository.titleKey(item))?.subtitlePath?.let(::File)?.takeIf { it.exists() }
        graph.player.playVod(item.url, item.itemKey, startAt, item.userAgent, saved?.let { ExternalSubtitle(it.path, null, ONLINE_LABEL) })
        while (true) { delay(10_000); save() }
    } }
    DisposableEffect(item) {
        onDispose { save(); graph.player.stopVod() }
    }
    LaunchedEffect(ended) { onMain {
        if (!ended) return@onMain
        if (!item.itemKey.startsWith("recording:")) engine.seekInfo()?.let { graph.library.saveProgress(item, it.durationMs, it.durationMs) }
        // A series goes on with its next episode (unless turned off in Settings).
        val next = if (item.seriesId != null && graph.settings.settings.first().autoNextEpisode) runCatching { graph.library.nextEpisode(item) }.getOrNull() else null
        graph.player.vodEnded.value = false // the next screen mustn't see this end as its own
        when {
            next == null -> nav.back()
            // Episodes nobody touched came on one after another: ask before playing on all night.
            stillWatchingDue(item.autoPlays, hadInput) -> stillWatching = next
            else -> { nav.back(); nav.push(Screen.VodPlayer(next.copy(autoPlays = (if (hadInput) 0 else item.autoPlays) + 1))) }
        }
    } }
    // Per film or series (episodes share it): the sound and subtitles chosen last time, and where the intro ends.
    val remembers = !item.itemKey.startsWith("recording:")
    val titleKey = LibraryRepository.titleKey(item)
    fun rememberChoice(change: (TitlePrefEntity) -> TitlePrefEntity) {
        if (remembers) graph.appScope.launch { graph.library.updatePref(item.playlistId, titleKey, change) }
    }
    val services by remember { graph.meta.services }.collectAsStateWithLifecycle(emptySet())
    var introEnd by remember(item) { mutableStateOf<Long?>(null) }
    LaunchedEffect(item) { onMain {
        if (!remembers) return@onMain
        val pref = graph.library.pref(item.playlistId, titleKey) ?: return@onMain
        if (item.seriesId != null) introEnd = pref.introEndMs
        if (pref.audioLang == null && pref.textLang == null && pref.subtitlePath == null) return@onMain
        // shortcut: polls until the stream's tracks are known (at most 15 s); a "tracks changed" signal from the engine would be neater.
        withTimeoutOrNull(15_000) { while (engine.audioTracks().isEmpty() && engine.textTracks().isEmpty()) delay(300) }
        pref.audioLang?.let { lang -> engine.audioTracks().firstOrNull { it.language == lang && !it.selected }?.let(engine::selectAudio) }
        val online = pref.subtitlePath?.let { engine.textTracks().firstOrNull { it.label.contains(ONLINE_LABEL) } }
        if (online != null) {
            if (!online.selected) engine.selectText(online)
        } else when (val lang = pref.textLang) {
            null -> Unit
            "off" -> engine.selectText(null)
            else -> engine.textTracks().firstOrNull { it.language == lang && !it.selected }?.let(engine::selectText)
        }
    } }
    // Skip intro: shown while an episode is still before where its series' intro ends.
    var inIntro by remember(item) { mutableStateOf(false) }
    var hadSkip by remember(item) { mutableStateOf(false) }
    val skip = remember { FocusRequester() }
    LaunchedEffect(introEnd) { onMain {
        val end = introEnd ?: return@onMain
        while (true) {
            val at = engine.seekInfo()?.positionMs
            inIntro = at != null && at < end - 1_000
            if (at != null && at >= end - 1_000) break
            delay(500)
        }
    } }
    LaunchedEffect(inIntro) {
        if (inIntro) { hadSkip = true; focusSoon(skip) } else if (hadSkip) { hadSkip = false; focusSoon(root) }
    }
    LaunchedEffect(controls, touchedAt, picker) {
        if (controls && picker == null) { delay(4_000); controls = false }
    }
    // Seeking keeps the focus on the picture (so Left/Right go on seeking); OK, Up and Down move it to the buttons.
    var toButtons by remember { mutableIntStateOf(0) }
    var rootFocused by remember { mutableStateOf(false) }
    LaunchedEffect(controls) { if (!controls && stillWatching == null) focusSoon(root) }
    LaunchedEffect(toButtons) { if (toButtons > 0) focusSoon(pause) }
    LaunchedEffect(item) { focusSoon(root) } // per item: the next episode comes on in this same screen
    BackHandler(enabled = picker == null) { nav.back() }
    // Brightness and volume swipes, as on live TV (sofiane, 11 Dec).
    var sideLevel by remember { mutableStateOf<Pair<Int, Float>?>(null) }
    LaunchedEffect(sideLevel) { if (sideLevel != null) { kotlinx.coroutines.delay(900); sideLevel = null } }

    Box(
        Modifier.fillMaxSize().testTag("vod_player")
            .onPreviewKeyEvent { hadInput = true; false }
            .pointerInput(item) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial); hadInput = true } }
            .focusRequester(root)
            .onFocusChanged { rootFocused = it.isFocused }
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                val code = e.nativeKeyEvent.keyCode
                when (code) {
                    AndroidKeyEvent.KEYCODE_MEDIA_REWIND -> { engine.seekBy(-STEP_MS); controls = true; touched(); true }
                    AndroidKeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { engine.seekBy(STEP_MS); controls = true; touched(); true }
                    AndroidKeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, AndroidKeyEvent.KEYCODE_MEDIA_PLAY, AndroidKeyEvent.KEYCODE_MEDIA_PAUSE -> { engine.togglePause(); controls = true; touched(); true }
                    // Left/Right seek while the picture has the focus; on the buttons they move between them.
                    AndroidKeyEvent.KEYCODE_DPAD_LEFT -> if (rootFocused) { engine.seekBy(-STEP_MS); controls = true; touched(); true } else { touched(); false }
                    AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> if (rootFocused) { engine.seekBy(STEP_MS); controls = true; touched(); true } else { touched(); false }
                    AndroidKeyEvent.KEYCODE_DPAD_CENTER, AndroidKeyEvent.KEYCODE_ENTER, AndroidKeyEvent.KEYCODE_DPAD_UP, AndroidKeyEvent.KEYCODE_DPAD_DOWN,
                    AndroidKeyEvent.KEYCODE_MENU -> if (rootFocused) { controls = true; touched(); toButtons++; true } else { touched(); false }
                    else -> false
                }
            }
            .focusable()
            .pointerInput(Unit) { detectTapGestures { controls = !controls; touched() } }
            .sideSwipes(settings.touchSideGestures, onLevel = { sideLevel = it; touched() }),
    ) {
        VideoSlot(settings.displayModeFor(VOD_DISPLAY), settings.zoomPercent, Modifier.fillMaxSize())
        sideLevel?.let { (zone, level) -> app.tiviate.ui.player.SideLevelIndicator(zone, level, Modifier.align(if (zone < 0) Alignment.CenterStart else Alignment.CenterEnd).padding(horizontal = 48.dp).testTag("vod_side_level")) }
        when {
            playback.issue != null -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val shieldReason = playback.issueDetail?.takeIf { it.startsWith("Galileo Shield: ") }?.removePrefix("Galileo Shield: ")
                Text(t(if (shieldReason != null) "Galileo Shield stopped playback" else playback.issue!!.title), style = TextStyle(color = Tokens.Text, fontSize = Tokens.BodySize))
                shieldReason?.let { Text(t(it), style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize)) }
                ActionButton(t("Try again"), { engine.retryNow() }, tag = "vod_retry")
            }
            playback.isBuffering && !playback.isPaused -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Spinner(48.dp)
                playback.notice?.let { Text(t(it), style = TextStyle(color = Tokens.Text, fontSize = Tokens.BodySize)) }
            }
        }
        if (controls) {
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Tokens.Scrim).padding(horizontal = Tokens.SafeMargin, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = Tokens.Text, fontSize = Tokens.HeadingSize, fontWeight = FontWeight.SemiBold))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    ActionButton(if (playback.isPaused) t("Play") else t("Pause"), { engine.togglePause(); touched() }, Modifier.focusRequester(pause), primary = true, tag = "vod_pause")
                    ActionButton(t("Audio"), { picker = "audio" }, tag = "vod_audio")
                    ActionButton(t("Subtitles"), { picker = "subtitles" }, tag = "vod_subtitles")
                    ActionButton(t("Display"), { picker = "display" }, tag = "vod_display")
                    if (settings.filmSpeed) ActionButton(tf("Speed %s", speedLabel(engine.speed)), { picker = "speed" }, tag = "vod_speed")
                    // Any episode of the series, without leaving the player.
                    if (item.seriesId != null) ActionButton(t("Episodes"), { picker = "episodes" }, tag = "vod_episodes")
                    if (item.seriesId != null) {
                        ActionButton(t("Intro ends here"), {
                            engine.seekInfo()?.positionMs?.let { at -> introEnd = at; rememberChoice { it.copy(introEndMs = at) } }
                            touched()
                        }, tag = "vod_intro_set")
                    }
                    if (touch) ActionButton(t("Close"), { nav.back() }, tag = "vod_close")
                }
                SeekBar(engine, onUse = ::touched)
            }
        }
        if (inIntro) {
            ActionButton(
                t("Skip intro"), { introEnd?.let { engine.seekTo(it) }; inIntro = false },
                Modifier.align(Alignment.BottomEnd).padding(end = Tokens.SafeMargin, bottom = if (controls) 150.dp else Tokens.SafeMargin).focusRequester(skip),
                primary = true, tag = "vod_skip_intro",
            )
        }
        stillWatching?.let { next -> StillWatchingDialog(onNext = { nav.back(); nav.push(Screen.VodPlayer(next.copy(autoPlays = 0))) }, onClose = { nav.back() }) }
        when (picker) {
            "online" -> OnlineSubtitles(item, onDone = { picker = null }) { file, hit ->
                rememberChoice { it.copy(subtitlePath = file.path) }
                val at = engine.seekInfo()?.positionMs ?: 0
                graph.player.playVod(item.url, item.itemKey, at, item.userAgent, ExternalSubtitle(file.path, hit.language, ONLINE_LABEL))
                // Shown as soon as the player knows it.
                graph.appScope.launch {
                    withTimeoutOrNull(15_000) { while (engine.textTracks().none { it.label.contains(ONLINE_LABEL) }) delay(300) }
                    engine.textTracks().firstOrNull { it.label.contains(ONLINE_LABEL) && !it.selected }?.let(engine::selectText)
                }
            }
            "episodes" -> {
                val all by androidx.compose.runtime.produceState<List<VodPlay>?>(null, item) { value = runCatching { graph.library.episodesOf(item) }.getOrDefault(emptyList()) }
                ChoiceDialog(
                    t("Episodes"),
                    all.orEmpty().map { e ->
                        Choice(e.title.removePrefix("${e.seriesName} · "), e.itemKey == item.itemKey) {
                            picker = null
                            if (e.itemKey != item.itemKey) { nav.back(); nav.push(Screen.VodPlayer(e)) }
                        }
                    },
                    empty = if (all == null) t("Loading episodes…") else t("The episodes couldn't be loaded."),
                    tag = "vod_episodes_picker", onDismiss = { picker = null },
                )
            }
            // Reddit (n8th8n): a 4K show played stretched and the film player had no way to fix it.
            "display" -> ChoiceDialog(
                t("Display"),
                app.tiviate.data.DisplayMode.entries.map { m ->
                    Choice(m.label, m == settings.displayModeFor(VOD_DISPLAY)) {
                        graph.appScope.launch { graph.settings.update { s -> s.copy(channelDisplayModes = s.channelDisplayModes + (VOD_DISPLAY to m)) } }
                        picker = null; touched()
                    }
                },
                tag = "vod_display_picker", onDismiss = { picker = null },
            )
            "speed" -> ChoiceDialog(
                t("Speed"),
                SPEEDS.map { v -> Choice(speedLabel(v), v == engine.speed) { engine.setSpeed(v); picker = null; touched() } },
                tag = "vod_speed_picker", onDismiss = { picker = null },
            )
            "audio" -> ChoiceDialog(
                t("Audio"),
                engine.audioTracks().map { o -> Choice(o.label, o.selected) { engine.selectAudio(o); picker = null; rememberChoice { it.copy(audioLang = o.language) } } },
                empty = t("This stream has one sound track."), onDismiss = { picker = null },
            )
            "subtitles" -> ChoiceDialog(
                t("Subtitles"),
                listOf(Choice(t("Off"), engine.textTracks().none { it.selected }) { engine.selectText(null); picker = null; rememberChoice { it.copy(textLang = "off") } }) +
                    engine.textTracks().map { o -> Choice(o.label, o.selected) { engine.selectText(o); picker = null; rememberChoice { it.copy(textLang = o.language) } } } +
                    // With the viewer's OpenSubtitles key.
                    (if (MetaRepository.Service.OPENSUBTITLES in services) listOf(Choice(t("Search online…"), false) { picker = "online" }) else emptyList()),
                onDismiss = { picker = null },
            )
        }
        if (picker != null) BackHandler { picker = null }
    }
}

/** How a subtitle file from the internet is named in the subtitles list (and found again). */
private const val ONLINE_LABEL = "OpenSubtitles"

/** Settings → Playback → "Speed button for films", and an archive programme's Speed: the choices (1.1–1.2 like YouTube, a viewer's email). */
internal val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.1f, 1.15f, 1.2f, 1.25f, 1.5f, 2f)

/** "1×", "1.5×" ("1,5×" where a comma is the decimal mark). */
internal fun speedLabel(speed: Float): String = java.text.NumberFormat.getInstance().format(speed.toDouble()) + "×"

/** Subtitles for this film or episode from OpenSubtitles, in the viewer's language first; [onChosen] gets the downloaded file. */
@Composable
private fun OnlineSubtitles(item: VodPlay, onDone: () -> Unit, onChosen: (File, SubHit) -> Unit) {
    val graph = LocalGraph.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by graph.settings.screenSettings.collectAsStateWithLifecycle(AppSettings())
    var hits by remember { mutableStateOf<List<SubHit>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(item) {
        val langs = listOf((settings.language ?: Locale.getDefault().language).substringBefore('-').lowercase(), "en").distinct()
        hits = runCatching { graph.meta.searchSubtitles(SubQuery(item.seriesName ?: item.title, null, item.season, item.episode, langs)) }
            .getOrElse { problem = it.message; emptyList() }
    }
    fun name(code: String) = Locale.forLanguageTag(code).displayLanguage.ifEmpty { code }
    ChoiceDialog(
        t("Subtitles from the internet"),
        hits.orEmpty().take(30).map { h ->
            Choice("${name(h.language)}   ${h.release}", false) {
                scope.launch {
                    val file = runCatching { graph.meta.downloadSubtitle(h, File(context.filesDir, "subtitles")) }
                    // Back on the main thread before touching the player (it lives there).
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        file.onSuccess { onChosen(it, h); onDone() }
                            .onFailure { problem = t(it.message ?: "The subtitle couldn't be downloaded.") }
                    }
                }
            }
        },
        empty = problem ?: if (hits == null) t("Searching…") else t("No subtitles found for this title."),
        onDismiss = onDone,
    )
}

/** The player is used on the main thread only; a database read inside an effect may resume elsewhere (it did in tests). */
private suspend fun onMain(block: suspend kotlinx.coroutines.CoroutineScope.() -> Unit) =
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate, block)

/** Films and episodes keep their own display mode, apart from live channels' (stored with them, under this key). */
private const val VOD_DISPLAY = "vod"

package app.tiviate.ui.settings

import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import kotlinx.coroutines.flow.first
import app.tiviate.data.SyncProgress
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.foundation.shape.CircleShape
import app.tiviate.ui.components.InfoChip
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Link
import androidx.compose.foundation.layout.size
import androidx.tv.material3.Icon
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.SettingsRemote
import androidx.compose.material.icons.rounded.SportsSoccer
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.focusable
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Constraints
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import app.tiviate.ui.components.GroupedRow
import app.tiviate.ui.components.leftTo
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.layout.aspectRatio
import app.tiviate.ui.player.backgroundWithHole
import kotlinx.coroutines.flow.map
import androidx.tv.material3.Text
import app.tiviate.BuildConfig
import app.tiviate.core.xtream.XtreamAccount
import app.tiviate.core.xtream.XtreamUrls
import app.tiviate.data.AppSettings
import app.tiviate.data.BufferPreset
import app.tiviate.data.ChannelSort
import app.tiviate.data.DisplayMode
import app.tiviate.data.OpenOn
import app.tiviate.data.REAR_PERCENT_RANGE
import app.tiviate.data.StereoUpmixMode
import app.tiviate.data.GuideHighlight
import app.tiviate.AutoStart
import app.tiviate.data.UpDownMode
import app.tiviate.data.sync.SyncScheduler
import app.tiviate.data.db.EpgOrigin
import app.tiviate.data.db.PlaylistEntity
import app.tiviate.data.db.PlaylistType
import app.tiviate.ui.LocalGraph
import app.tiviate.ui.LocalFormFactor
import app.tiviate.ui.FormFactor
import app.tiviate.ui.LocalNavigator
import app.tiviate.ui.Screen
import app.tiviate.ui.components.ActionButton
import app.tiviate.ui.components.FocusSurface
import app.tiviate.ui.components.ToggleRow
import app.tiviate.ui.components.TvTextField
import app.tiviate.ui.player.focusSoon
import app.tiviate.ui.theme.Tokens
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.launch
import app.tiviate.ui.t
import app.tiviate.ui.tf
import app.tiviate.data.Parental
import app.tiviate.ui.components.PinDialog

private enum class Section(val tag: String, val english: String, val icon: ImageVector) {
    GENERAL("section_general", "General", Icons.Rounded.Tune),
    AI("section_ai", "AI assistant", Icons.Rounded.AutoAwesome),
    PLAYLISTS("section_playlists", "Playlists", Icons.Rounded.PlaylistPlay),
    GUIDE("section_guide", "TV guide", Icons.Rounded.CalendarMonth),
    SPORTS("section_sports", "Sports", Icons.Rounded.SportsSoccer),
    APPEARANCE("section_appearance", "Appearance", Icons.Rounded.Palette),
    PLAYER("section_player", "Playback", Icons.Rounded.PlayCircle),
    REMOTE("section_remote", "Remote control", Icons.Rounded.SettingsRemote),
    RECORDING("section_recording", "Recording", Icons.Rounded.FiberManualRecord),
    PARENTAL("section_parental", "Parental control", Icons.Rounded.Lock),
    PROFILES("section_profiles", "Profiles", Icons.Rounded.People),
    API_KEYS("section_api_keys", "API keys", Icons.Rounded.Key),
    SYNC("section_sync", "Sync", Icons.Rounded.Sync),
    OTHER("section_other", "Other", Icons.Rounded.MoreHoriz),
    ABOUT("section_about", "About", Icons.Rounded.Info);

    /** Looked up each time, so a language change shows at once. */
    val label: String get() = t(english)
}

/**
 * Two-pane settings: sections on the left drive the content on the right. On a phone (narrower than
 * 600 dp) it is two pages instead: the list of sections, then the chosen section full width.
 */
@Composable
fun SettingsScreen(playInSettings: Boolean) {
    val graph = LocalGraph.current
    // [playInSettings] comes from AppRoot, which already has it: read here, the first frame said "off" while AppRoot had
    // stopped drawing the background, so the video showed through Settings for a moment (Reddit, Cool_Preference4053).
    val current by graph.player.current.collectAsStateWithLifecycle()
    var videoRect by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    val withVideo = playInSettings && current != null
    androidx.compose.foundation.layout.BoxWithConstraints(
        // With the channel playing, Settings paints its own background around the picture (AppRoot leaves it see-through).
        Modifier.fillMaxSize().then(if (playInSettings) Modifier.backgroundWithHole(Tokens.Background, { videoRect.takeIf { withVideo } }) else Modifier),
    ) {
        val video: (@Composable (Modifier) -> Unit)? = if (!withVideo) null else { m ->
            app.tiviate.ui.player.VideoSlot(app.tiviate.data.DisplayMode.FIT, 100, m.testTag("settings_video"), onBounds = { videoRect = it })
        }
        if (maxWidth < 600.dp) PhoneSettings() else TwoPaneSettings(video)
    }
}

/** The section the viewer had open last: Settings reopens where they left it, focus included. */
private object SettingsMemory {
    var section: Section = Section.GENERAL
    /** Phones: open [section] at once (a hint elsewhere sent the viewer here), not the list. */
    var jump = false
    /**
     * Phones: the section open while the viewer went to a page from it (GitHub #116: Back, Save or Cancel on Edit
     * playlist came back to the Settings list, not to Playlists). Back from the section clears it.
     */
    var phoneOpen: Section? = null
}

/** Settings opens on the section named [english] (as the section list says it): the assistant's "Open it". */
fun settingsOpenSection(english: String) {
    Section.entries.firstOrNull { it.english == english }?.let {
        SettingsMemory.section = it
        SettingsMemory.jump = true
    }
}

/** Settings opens on API keys: the films' "free TMDB key" hint (sofiane, 11 Dec: TMDB was there but hard to find). */
fun settingsOnApiKeys() {
    SettingsMemory.section = Section.API_KEYS
    SettingsMemory.jump = true
}

/** The open section's place in the TV settings' list, for Left from its rows (see LocalRowLeft). */
private val LocalSectionsFocus = androidx.compose.runtime.compositionLocalOf<FocusRequester?> { null }

@Composable
private fun TwoPaneSettings(video: (@Composable (Modifier) -> Unit)? = null) {
    var section by remember { mutableStateOf(SettingsMemory.section) }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusSoon(first) }

    // Scrolling lists reach the screen's bottom edge; a padding around them would slice rows off part-way up (see SectionColumn).
    Row(Modifier.fillMaxSize().padding(horizontal = Tokens.SafeMargin).testTag("settings_screen"), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        Column(Modifier.width(232.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(t("Settings"), style = BigTitle, modifier = Modifier.padding(start = 10.dp, top = 20.dp, bottom = 14.dp))
            SectionList(section, first, Modifier.weight(1f), spacing = 4.dp) { section = it; SettingsMemory.section = it }
            video?.invoke(Modifier.padding(bottom = 20.dp).fillMaxWidth().aspectRatio(16f / 9f))
        }
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Text(section.label, style = BigTitle, modifier = Modifier.padding(start = 4.dp, top = 20.dp, bottom = 12.dp))
            Box(Modifier.weight(1f).fillMaxWidth()) {
                androidx.compose.runtime.CompositionLocalProvider(LocalSectionsFocus provides first) { SectionContent(section) }
            }
        }
    }
}

/** Page titles in Settings (design A): big and bold, like the welcome screen's. */
private val BigTitle = TextStyle(color = Tokens.Text, fontSize = 30.sp, lineHeight = 34.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.6).sp)

/**
 * Phones: what a section's scroll starts with (its big title, so the title scrolls away with the rows instead of
 * standing above them), set by [PhoneSettings] and read by [SectionColumn].
 */
private val LocalSectionTop = androidx.compose.runtime.compositionLocalOf<(@Composable () -> Unit)?> { null }


/**
 * Phones: the sections as tiles; a tap opens one full width, Back (or the edge swipe) returns. The big title scrolls
 * with the page; on a section a small bar keeps Back in reach and takes the section's name once the big title has gone
 * under it (a fixed header took a fifth of the screen and cut the rows off flat below it).
 */
@Composable
private fun PhoneSettings() {
    var open by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(SettingsMemory.section.takeIf { SettingsMemory.jump } ?: SettingsMemory.phoneOpen) }
    SettingsMemory.jump = false
    androidx.compose.runtime.SideEffect { SettingsMemory.phoneOpen = open }
    androidx.activity.compose.BackHandler(enabled = open != null) { open = null }
    val s = open
    var barBottom by remember { mutableStateOf(0f) }
    var titleGone by remember(s) { mutableStateOf(false) }
    val bigTitle = @Composable { text: String ->
        Text(
            text, style = BigTitle.copy(fontSize = 34.sp, lineHeight = 38.sp),
            modifier = Modifier.padding(start = 4.dp, top = if (s == null) 12.dp else 4.dp, bottom = 10.dp)
                .onGloballyPositioned { titleGone = it.positionInRoot().y + it.size.height < barBottom },
        )
    }
    Column(Modifier.fillMaxSize().testTag("settings_screen")) {
    Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp)) {
        if (s == null) {
            // Remembered for the wide layout too, so turning the phone sideways keeps this section open.
            SectionTiles(Modifier.weight(1f), header = { bigTitle(t("Settings")) }) { open = it; SettingsMemory.section = it }
        } else {
            val shown by androidx.compose.animation.core.animateFloatAsState(if (titleGone) 1f else 0f, label = "bar title")
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 6.dp)
                    .onGloballyPositioned { barBottom = it.positionInRoot().y + it.size.height }
                    // A thin line under the bar once the rows go under it.
                    .drawBehind { if (shown > 0f) drawLine(Tokens.Outline.copy(alpha = shown), Offset(0f, size.height + 6.dp.toPx()), Offset(size.width, size.height + 6.dp.toPx()), 1.dp.toPx()) },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                FocusSurface(onClick = { open = null }, container = Tokens.Surface, shape = CircleShape, scale = 1f, modifier = Modifier.size(44.dp).testTag("settings_back")) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = t("Back"), tint = Tokens.Text, modifier = Modifier.size(22.dp))
                    }
                }
                Text(
                    s.label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.graphicsLayer { alpha = shown },
                    style = TextStyle(color = Tokens.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold),
                )
            }
            Box(Modifier.weight(1f).fillMaxWidth().padding(top = 6.dp)) {
                androidx.compose.runtime.CompositionLocalProvider(LocalSectionTop provides { bigTitle(s.label) }) { SectionContent(s) }
            }
        }
    }
        // The tabs stay at the foot (owner, 15 Dec); out of the way while the keyboard is up (API keys, the guide's links).
        @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
        if (!androidx.compose.foundation.layout.WindowInsets.isImeVisible) app.tiviate.ui.phone.PhoneBottomBar(app.tiviate.ui.phone.PhoneTab.SETTINGS)
    }
}

/** The sections; the list scrolls, so on a short screen (a TV, larger text) the last ones come into view too. */
@Composable
private fun SectionList(selectedSection: Section?, first: FocusRequester, modifier: Modifier, spacing: androidx.compose.ui.unit.Dp, onPick: (Section) -> Unit) {
    Column(
        modifier
            // Back from a section's settings, focus returns to that section, not the one beside the row it left (Reddit,
            // Cool_Preference4053, 7 Dec 2026: Left from General's settings landed on Profiles).
            .then(if (selectedSection == null) Modifier else Modifier.focusProperties { onEnter = { first.requestFocus() } }.focusGroup())
            .verticalScroll(androidx.compose.foundation.rememberScrollState())
            // Inside the scroll: room for the focused row's zoom and ring, which the scroll's clip would cut flat (and for the gesture bar).
            .padding(top = 6.dp, bottom = 6.dp),
        verticalArrangement = Arrangement.spacedBy(spacing),
    ) {
            Section.entries.forEachIndexed { i, s ->
                val selected = s == selectedSection
                FocusSurface(
                    onClick = { onPick(s) },
                    // Focus lands on the section in use, so re-entering Settings keeps the viewer's place.
                    modifier = (if (s == selectedSection || (selectedSection == null && i == 0)) Modifier.focusRequester(first) else Modifier).fillMaxWidth().testTag(s.tag),
                    container = if (selected) Tokens.Selected else Color.Transparent,
                    shape = Tokens.PillShape,
                    scale = 1.02f,
                ) {
                    Row(Modifier.padding(start = 6.dp, end = 12.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        SectionBadge(s, selected, 28.dp)
                        Text(s.label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = if (selected) Tokens.Cyan else Tokens.Text, fontSize = Tokens.BodySize, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium))
                    }
                }
            }
    }
}

/** A section's icon in a tonal badge; the open (or lit) section's badge is a filled circle. */
@Composable
private fun SectionBadge(s: Section, lit: Boolean, size: androidx.compose.ui.unit.Dp) {
    Box(
        Modifier.size(size).background(
            if (lit) Tokens.Cyan else Tokens.Cyan.copy(alpha = 0.16f).compositeOver(Tokens.Surface),
            if (lit) CircleShape else RoundedCornerShape(size / 3),
        ),
        contentAlignment = Alignment.Center,
    ) { Icon(s.icon, contentDescription = null, tint = if (lit) Tokens.Background else Tokens.Cyan, modifier = Modifier.size(size * 0.56f)) }
}

/** Phones (design B): the sections as tiles, two a row, each with its current value or what it holds. */
@Composable
private fun SectionTiles(modifier: Modifier, header: @Composable () -> Unit = {}, onPick: (Section) -> Unit) {
    val graph = LocalGraph.current
    val settings by graph.settings.settings.collectAsStateWithLifecycle(graph.settings.latest)
    Column(modifier.verticalScroll(rememberScrollState()).padding(top = 4.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        header()
        Section.entries.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                pair.forEach { s ->
                    FocusSurface(onClick = { onPick(s) }, modifier = Modifier.weight(1f).height(104.dp).testTag(s.tag), shape = RoundedCornerShape(22.dp), scale = 1f) {
                        Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.SpaceBetween) {
                            SectionBadge(s, lit = s == Section.GENERAL, size = 36.dp)
                            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text(s.label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = Tokens.Text, fontSize = 15.5.sp, fontWeight = FontWeight.Bold))
                                sectionSummary(s, settings)?.let { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = Tokens.TextSecondary, fontSize = 12.sp)) }
                            }
                        }
                    }
                }
                if (pair.size == 1) Box(Modifier.weight(1f))
            }
        }
    }
}

/** A tile's second line: the section's current value where one says it all, else what it holds (texts already translated). */
private fun sectionSummary(s: Section, settings: AppSettings): String? = when (s) {
    Section.GENERAL -> settings.language?.let { tag -> app.tiviate.ui.I18n.LANGUAGES.firstOrNull { it.first == tag }?.second } ?: t("TV's language")
    Section.GUIDE -> t("TV guide sources")
    Section.SPORTS -> if (settings.showSports) t("On") else t("Off")
    Section.APPEARANCE -> settings.accent.label
    Section.PLAYER -> settings.bufferPreset.label
    Section.PROFILES -> if (settings.profiles) t("On") else t("Off")
    Section.SYNC -> t("Sync between devices")
    Section.AI -> if (settings.aiService == app.tiviate.data.ai.AiService.OFF) t("Off") else settings.aiService.label
    Section.OTHER -> t("Recent channels")
    Section.ABOUT -> BuildConfig.VERSION_NAME
    else -> null
}

@Composable
private fun SectionContent(section: Section) {
            when (section) {
                Section.GENERAL -> GeneralSection()
                Section.AI -> AiSection()
                Section.PLAYLISTS -> PlaylistsSection()
                Section.GUIDE -> GuideSection()
                Section.SPORTS -> SportsSection()
                Section.APPEARANCE -> AppearanceSection()
                Section.PLAYER -> PlayerSection()
                Section.REMOTE -> RemoteSection()
                Section.RECORDING -> RecordingSection()
                Section.PARENTAL -> ParentalSection()
                Section.PROFILES -> ProfilesSection()
                Section.API_KEYS -> ApiKeysSection()
                Section.SYNC -> SyncSection()
                Section.OTHER -> OtherSection()
                Section.ABOUT -> AboutSection()
            }
}

/**
 * Household profiles (off by default): each person's own favourites, recent channels, Continue watching, My list and
 * teams; a kids profile sees only the groups chosen for it, and leaving it needs the PIN.
 */
@Composable
private fun ProfilesSection() {
    val graph = LocalGraph.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by graph.settings.settings.collectAsStateWithLifecycle(graph.settings.latest)
    val profiles by graph.profiles.observe().collectAsStateWithLifecycle(emptyList())
    var naming by remember { mutableStateOf<Boolean?>(null) } // a new profile: true = for kids
    var acting by remember { mutableStateOf<app.tiviate.data.db.ProfileEntity?>(null) }
    var renaming by remember { mutableStateOf<app.tiviate.data.db.ProfileEntity?>(null) }
    var choosing by remember { mutableStateOf<app.tiviate.data.db.ProfileEntity?>(null) }
    // The PIN first (switching to a profile that asks for it, or no longer asking): then [pinThen].
    var pinThen by remember { mutableStateOf<(() -> Unit)?>(null) }
    pinThen?.let { then ->
        PinDialog(t("Enter the PIN"), onPin = { pin -> app.tiviate.data.Parental.matches(settings, pin).also { if (it) { pinThen = null; then() } } }, onCancel = { pinThen = null })
        return
    }
    SectionColumn {
        ToggleRow(t("Profiles"), settings.profiles, {
            scope.launch { if (settings.profiles) graph.profiles.disable() else graph.profiles.enable(t("Me")) }
        }, tag = "setting_profiles", caption = t("Everyone who watches gets their own favourites, recent channels, Continue watching, My list and teams; Tiviate asks who's watching when it starts. A kids profile shows only the groups you choose, and leaving it needs the PIN."))
        if (settings.profiles) {
            profiles.forEach { p ->
                val pinned = settings.pinHash != null && p.id.toString() in settings.lockedProfiles
                val note = listOfNotNull(t("Kids").takeIf { p.kids }, t("PIN").takeIf { pinned }, t("Watching").takeIf { p.id == settings.activeProfileId }).joinToString(" · ")
                ValueRow(p.name, note, "setting_profile_${p.id}") { acting = p }
            }
            NavRow(t("Add profile"), { naming = false }, tag = "setting_add_profile")
            NavRow(t("Add kids profile"), {
                if (settings.pinHash == null) android.widget.Toast.makeText(context, t("Set a PIN first: Settings → Parental control"), android.widget.Toast.LENGTH_LONG).show()
                else naming = true
            }, tag = "setting_add_kids_profile")
        }
    }
    naming?.let { kids ->
        app.tiviate.ui.organise.TextInputDialog(if (kids) t("Add kids profile") else t("Add profile"), t("Name"), "", onSave = { name ->
            naming = null
            scope.launch {
                val id = graph.profiles.add(name.trim().ifEmpty { t("Profile") }, kids, emptySet())
                if (kids) choosing = graph.db.profiles().get(id)
            }
        }, onCancel = { naming = null }, tag = "profile_name_dialog")
    }
    renaming?.let { p ->
        app.tiviate.ui.organise.TextInputDialog(t("Rename profile"), t("Name"), p.name, onSave = { name ->
            renaming = null
            scope.launch { graph.profiles.rename(p.id, name.trim().ifEmpty { p.name }) }
        }, onCancel = { renaming = null }, tag = "profile_name_dialog")
    }
    acting?.let { p ->
        val watching = p.id == settings.activeProfileId
        app.tiviate.ui.player.ChoiceDialog(
            p.name,
            buildList {
                if (!watching) add(app.tiviate.ui.player.Choice(t("Watch as this profile"), false) {
                    acting = null
                    val switch = { graph.appScope.launch { app.tiviate.ui.profiles.switchProfile(graph, p) }; Unit }
                    val active = profiles.firstOrNull { it.id == settings.activeProfileId }
                    if (app.tiviate.data.Profiles.needsPin(settings, active, p)) pinThen = switch else switch()
                })
                // A grown-up profile that asks for the PIN before anyone switches to it.
                if (!p.kids) {
                    val pinned = p.id.toString() in settings.lockedProfiles
                    add(app.tiviate.ui.player.Choice(if (pinned) t("Remove the PIN") else t("Ask for the PIN"), false) {
                        acting = null
                        val change = { scope.launch { graph.settings.update { it.copy(lockedProfiles = if (pinned) it.lockedProfiles - p.id.toString() else it.lockedProfiles + p.id.toString()) } }; Unit }
                        when {
                            settings.pinHash == null -> android.widget.Toast.makeText(context, t("Set a PIN first: Settings → Parental control"), android.widget.Toast.LENGTH_LONG).show()
                            pinned -> pinThen = change
                            else -> change()
                        }
                    })
                }
                add(app.tiviate.ui.player.Choice(t("Rename"), false) { acting = null; renaming = p })
                if (p.kids) add(app.tiviate.ui.player.Choice(t("Choose groups"), false) { acting = null; choosing = p })
                if (!watching) add(app.tiviate.ui.player.Choice(t("Delete"), false) { acting = null; scope.launch { graph.profiles.delete(p.id) } })
            },
            tag = "profile_menu", onDismiss = { acting = null },
        )
    }
    choosing?.let { p -> KidsGroupsDialog(p, onDone = { choosing = null }) }
}

/** One country's groups: live TV's, and those of Movies and Series (films came back from every country). */
private data class CountryGroups(
    val live: List<String> = emptyList(), val liveShown: Boolean = false,
    val movies: List<String?> = emptyList(), val moviesShown: Boolean = false,
    val series: List<String?> = emptyList(), val seriesShown: Boolean = false,
) {
    val size get() = live.size + movies.size + series.size
    val shown get() = liveShown || moviesShown || seriesShown
}

private suspend fun countryGroups(graph: app.tiviate.AppGraph, playlistId: Long): Map<String, CountryGroups> {
    val out = HashMap<String, CountryGroups>()
    fun country(name: String?) = name?.let(app.tiviate.core.match.GroupCountry::of)
    for (g in graph.channels.allGroups(playlistId).first()) {
        val c = country(g.name) ?: continue
        val e = out[c] ?: CountryGroups()
        out[c] = e.copy(live = e.live + g.name, liveShown = e.liveShown || !g.hidden)
    }
    for (g in graph.library.groups(playlistId, series = false).first()) {
        val c = country(g.name) ?: continue
        val e = out[c] ?: CountryGroups()
        out[c] = e.copy(movies = e.movies + g.name, moviesShown = e.moviesShown || !g.hidden)
    }
    for (g in graph.library.groups(playlistId, series = true).first()) {
        val c = country(g.name) ?: continue
        val e = out[c] ?: CountryGroups()
        out[c] = e.copy(series = e.series + g.name, seriesShown = e.seriesShown || !g.hidden)
    }
    return out
}

/**
 * Choose countries: the groups of the countries left out are hidden (and shown again when picked), in live TV, Movies
 * and Series; groups with no country stay. Closing the list (Back, a tap above it) keeps the choice as Done does.
 */
@Composable
private fun CountriesDialog(playlistId: Long, countries: Map<String, CountryGroups>, onDone: () -> Unit) {
    val graph = LocalGraph.current
    val initial = remember(countries) { countries.filterValues { it.shown }.keys }
    var picked by remember(countries) { mutableStateOf(initial) }
    fun finish() {
        val choice = picked
        if (choice != initial) graph.appScope.launch {
            countries.forEach { (country, g) ->
                val hidden = country !in choice
                graph.channels.setGroupsHidden(playlistId, g.live, hidden)
                if (g.movies.isNotEmpty()) graph.library.setGroupsHidden(playlistId, false, g.movies, hidden)
                if (g.series.isNotEmpty()) graph.library.setGroupsHidden(playlistId, true, g.series, hidden)
            }
        }
        onDone()
    }
    app.tiviate.ui.player.ChoiceDialog(
        t("Choose countries"),
        listOf(app.tiviate.ui.player.Choice(tf("Done (%d chosen)", picked.size), false) { finish() }) + countries.keys.sorted().map { c ->
            app.tiviate.ui.player.Choice(tf("%s · %d groups", c, countries.getValue(c).size), c in picked) { picked = if (c in picked) picked - c else picked + c }
        },
        message = t("The groups of the countries you leave out are hidden. Groups without a country stay as they are."),
        tag = "countries_dialog", onDismiss = ::finish,
    )
}

/** A kids profile's groups, from every playlist that is on: OK adds or removes one, Done keeps them. */
@Composable
private fun KidsGroupsDialog(profile: app.tiviate.data.db.ProfileEntity, onDone: () -> Unit) {
    val graph = LocalGraph.current
    val scope = rememberCoroutineScope()
    var picked by remember(profile.id) { mutableStateOf(app.tiviate.data.Profiles.decode(profile.allowed)) }
    val groups by produceState(emptyList<Pair<String, String>>()) {
        val playlists = graph.playlists.playlists.first().filter { it.enabled }
        value = playlists.flatMap { pl ->
            graph.db.profiles().groups(pl.id).map { g -> app.tiviate.data.Profiles.groupKey(pl.id, g) to if (playlists.size > 1) "${pl.name} · $g" else g }
        }
    }
    app.tiviate.ui.player.ChoiceDialog(
        tf("Groups for %s", profile.name),
        listOf(app.tiviate.ui.player.Choice(tf("Done (%d chosen)", picked.size), false) {
            scope.launch { graph.profiles.setAllowed(profile.id, picked); onDone() }
        }) + groups.map { (key, label) ->
            app.tiviate.ui.player.Choice(label, key in picked) { picked = if (key in picked) picked - key else picked + key }
        },
        empty = t("Loading channels…"), tag = "kids_groups", onDismiss = onDone,
    )
}

/**
 * The viewer's own free keys for Movies & Series extras: TMDB, OMDb, OpenSubtitles. Saved as typed, shown as dots,
 * checked with a request that costs nothing; a guide says how to get each one.
 */
/**
 * The AI assistant (owner, 21 Dec 2026): which service, the viewer's own key, the model, and whether it may change
 * settings. The key stays on this device (not in backups or sync); it costs the viewer money if it leaks.
 */
@Composable
private fun AiSection() {
    val graph = LocalGraph.current
    val scope = rememberCoroutineScope()
    val nav = LocalNavigator.current
    val settings by graph.settings.settings.collectAsStateWithLifecycle(graph.settings.latest)
    val service = settings.aiService
    var key by remember(settings.aiKey) { mutableStateOf(settings.aiKey.orEmpty()) }
    var address by remember(service, settings.aiAddress) { mutableStateOf(settings.aiAddress ?: service.address.orEmpty()) }
    var pickingService by remember { mutableStateOf(false) }
    var models by remember(service) { mutableStateOf<List<String>?>(null) }
    var pickingModel by remember { mutableStateOf(false) }
    var pickingLanguage by remember { mutableStateOf(false) }
    var status by remember(service) { mutableStateOf<Pair<String, Boolean>?>(null) }
    var checking by remember { mutableStateOf(false) }
    androidx.activity.compose.BackHandler(enabled = pickingService || pickingModel || pickingLanguage) { pickingService = false; pickingModel = false; pickingLanguage = false }

    suspend fun save() = graph.settings.update { s ->
        s.copy(aiKey = key.trim().ifEmpty { null }, aiAddress = address.trim().takeIf { it.isNotEmpty() && it != service.address })
    }
    // The key and address saved, then the service's model list: it proves the key works and gives the choices.
    suspend fun check(): List<String>? {
        checking = true
        save()
        val s = graph.settings.settings.first()
        val where = s.aiAddress ?: service.address.orEmpty()
        val found = try {
            if (service.isClaude) app.tiviate.data.ai.ClaudeChat.models(graph.http, s.aiKey.orEmpty(), where)
            else app.tiviate.data.ai.OpenAiChat.models(graph.http, s.aiKey, where)
        } catch (e: app.tiviate.data.ai.AiException) {
            status = aiProblem(e) to false
            null
        } catch (e: kotlinx.coroutines.CancellationException) {
            checking = false
            throw e
        } catch (e: Exception) {
            // Never a crash from what the viewer typed or what a service answered (reports 307, 308, 313).
            status = aiProblem(app.tiviate.data.ai.AiException(app.tiviate.data.ai.AiException.Kind.OTHER, e.message ?: e.javaClass.simpleName)) to false
            null
        }
        if (found != null) status = tf("The key works: %d models.", found.size) to true
        checking = false
        return found
    }

    SectionColumn {
        Caption(t("Ask Tiviate in your own words: play a channel, find what's on, record, change a setting, or ask how something works and why a channel won't play. It uses your own AI key, so each question costs a little on that AI account."))
        ValueRow(t("AI service"), service.label, "setting_ai_service") { pickingService = true }
        if (service != app.tiviate.data.ai.AiService.OFF) {
            TvTextField(
                t("Key"), key, { key = it },
                Modifier.fillMaxWidth(), tag = "ai_key", password = true, keyboardType = androidx.compose.ui.text.input.KeyboardType.Password,
            )
            service.keyPage?.let { Caption(tf("Get a key at %s", it)) }
            // Long keys are easier to paste on a phone.
            if (LocalFormFactor.current == FormFactor.TV) {
                app.tiviate.ui.components.PhonePanel(app.tiviate.data.PhoneLink.Form.KEYS, { f ->
                    f["ai"]?.trim()?.ifEmpty { null }?.let { v -> key = v; graph.settings.update { it.copy(aiKey = v) }; check() }
                }, Modifier.fillMaxWidth())
            }
            if (!service.isClaude || settings.aiAddress != null) {
                TvTextField(t("Service address"), address, { address = it }, Modifier.fillMaxWidth(), tag = "ai_address", hint = service.address ?: "http://…/v1")
            }
            ValueRow(t("Model"), settings.aiModel ?: service.defaultModel ?: t("Choose one"), "setting_ai_model") {
                scope.launch {
                    val list = models ?: if (service.isClaude && settings.aiKey.isNullOrBlank()) app.tiviate.data.ai.AiService.CLAUDE_MODELS else check()
                    models = list
                    if (list != null) pickingModel = true
                }
            }
            ActionButton(if (checking) t("Checking…") else t("Save and check"), { if (!checking) scope.launch { models = check() } }, primary = true, tag = "ai_check")
            status?.let { (text, ok) -> InfoRow(text, color = if (ok) Tokens.Cyan else Tokens.Danger) }
            ToggleRow(
                t("Let the assistant change settings"), settings.aiChangesSettings,
                { scope.launch { graph.settings.update { it.copy(aiChangesSettings = !it.aiChangesSettings) } } },
                tag = "setting_ai_changes", caption = t("Each change shows Undo. Off: it only says where a setting is."),
            )
            NavRow(t("Talk to Tiviate now"), { scope.launch { save(); nav.push(Screen.Assistant) } }, tag = "setting_ai_open")
            // AI subtitles: their own switch, off until turned on (owner: "give option to on off ai subtitle").
            ToggleRow(
                t("Translate subtitles with AI"), settings.aiSubtitles,
                { scope.launch { graph.settings.update { it.copy(aiSubtitles = !it.aiSubtitles) } } },
                tag = "setting_ai_subtitles",
                caption = t("Subtitles that are on are translated as they appear. Each new line is one short question to the AI service, so a quick, cheap model is best. Subtitles sent as pictures stay as they are."),
            )
            if (settings.aiSubtitles) ToggleRow(
                t("Show the original above the translation"), settings.aiSubtitlesBilingual,
                { scope.launch { graph.settings.update { it.copy(aiSubtitlesBilingual = !it.aiSubtitlesBilingual) } } },
                tag = "setting_ai_subtitles_bilingual",
            )
            ToggleRow(
                t("Live subtitles from the sound (test)"), settings.aiLiveSubtitles,
                { scope.launch { graph.settings.update { it.copy(aiLiveSubtitles = !it.aiLiveSubtitles) } } },
                tag = "setting_ai_live_subtitles",
                caption = t("Turns what's said into subtitles, a few seconds behind the speech. While it's on, the channel's sound goes to the AI service's speech-to-text (OpenAI, Groq, or another that offers it; Claude has none)."),
            )
            if (settings.aiLiveSubtitles) {
                if (service.isClaude) InfoRow(t("Claude has no speech-to-text: choose OpenAI, Groq or another service for live subtitles."), color = Tokens.Danger)
                else {
                    var speech by remember(settings.aiSpeechModel) { mutableStateOf(settings.aiSpeechModel.orEmpty()) }
                    TvTextField(
                        t("Speech model"), speech, { v -> speech = v; scope.launch { graph.settings.update { it.copy(aiSpeechModel = v.trim().ifEmpty { null }) } } },
                        Modifier.fillMaxWidth(), tag = "ai_speech_model", hint = app.tiviate.data.ai.speechModelFor(settings.copy(aiSpeechModel = null)) ?: "whisper-1",
                    )
                }
            }
            if (settings.aiSubtitles) {
                ValueRow(
                    t("Translate into"),
                    app.tiviate.ui.I18n.LANGUAGES.firstOrNull { it.first == (settings.aiSubtitleLanguage ?: app.tiviate.ui.I18n.current) }?.second ?: (settings.aiSubtitleLanguage ?: app.tiviate.ui.I18n.current),
                    "setting_ai_subtitle_language",
                ) { pickingLanguage = true }
            }
            Caption(t("What goes to the AI service: your questions, and the names of the channels, programmes, films and settings Tiviate looks up to answer them. Never your logins, playlist links or PIN. The key stays on this device and isn't in backups."))
        }
    }
    if (pickingService) {
        app.tiviate.ui.player.ChoiceDialog(
            t("AI service"),
            app.tiviate.data.ai.AiService.entries.map { s ->
                app.tiviate.ui.player.Choice(s.label, s == service) {
                    pickingService = false
                    // A new service starts with its own address and default model.
                    scope.launch { graph.settings.update { it.copy(aiService = s, aiModel = null, aiAddress = null) } }
                }
            },
            tag = "ai_service_dialog", onDismiss = { pickingService = false },
        )
    }
    if (pickingLanguage) {
        app.tiviate.ui.player.ChoiceDialog(
            t("Translate into"),
            app.tiviate.ui.I18n.LANGUAGES.map { (tag, name) ->
                app.tiviate.ui.player.Choice(name, tag == (settings.aiSubtitleLanguage ?: app.tiviate.ui.I18n.current)) {
                    pickingLanguage = false
                    scope.launch { graph.settings.update { it.copy(aiSubtitleLanguage = tag) } }
                }
            },
            tag = "ai_language_dialog", onDismiss = { pickingLanguage = false },
        )
    }
    if (pickingModel) {
        app.tiviate.ui.player.ChoiceDialog(
            t("Model"),
            models.orEmpty().map { m ->
                app.tiviate.ui.player.Choice(m, m == (settings.aiModel ?: service.defaultModel)) {
                    pickingModel = false
                    scope.launch { graph.settings.update { it.copy(aiModel = m) } }
                }
            },
            empty = t("No models found"), tag = "ai_model_dialog", onDismiss = { pickingModel = false },
        )
    }
}

/** An assistant problem in plain words (also on its screen). */
internal fun aiProblem(e: app.tiviate.data.ai.AiException): String = when (e.kind) {
    app.tiviate.data.ai.AiException.Kind.KEY -> t("The AI service didn't accept the key. Check it in Settings → AI assistant.")
    // Report 320: OpenRouter's paid models need credits on the account; its ":free" ones don't.
    app.tiviate.data.ai.AiException.Kind.CREDIT -> if ("openrouter" in e.detail.lowercase() && "credit" in e.detail.lowercase()) {
        t("OpenRouter needs credits on your account for this model. Models ending in :free work without credits: choose one in Settings → AI assistant → Model.")
    } else {
        t("The AI service says there's no credit left or too many questions at once. Try again later, or check your account there.")
    }
    app.tiviate.data.ai.AiException.Kind.BUSY -> t("The AI service is busy. Try again in a moment.")
    app.tiviate.data.ai.AiException.Kind.MODEL -> t("That model isn't available. Choose another in Settings → AI assistant.")
    app.tiviate.data.ai.AiException.Kind.NETWORK -> t("Couldn't reach the AI service. Check the internet connection and the service address.")
    app.tiviate.data.ai.AiException.Kind.REFUSED -> t("The AI declined to answer that one.")
    app.tiviate.data.ai.AiException.Kind.OTHER -> tf("Something went wrong: %s", e.detail.take(160))
}

@Composable
private fun ApiKeysSection() {
    val graph = LocalGraph.current
    val scope = rememberCoroutineScope()
    val settings by graph.settings.settings.collectAsStateWithLifecycle(graph.settings.latest)
    var tmdb by remember(settings.tmdbKey) { mutableStateOf(settings.tmdbKey.orEmpty()) }
    var omdb by remember(settings.omdbKey) { mutableStateOf(settings.omdbKey.orEmpty()) }
    var openSubtitles by remember(settings.openSubtitlesKey) { mutableStateOf(settings.openSubtitlesKey.orEmpty()) }
    var results by remember { mutableStateOf<Map<app.tiviate.data.MetaRepository.Service, app.tiviate.data.MetaRepository.KeyCheck>>(emptyMap()) }
    var checking by remember { mutableStateOf(false) }
    var guide by remember { mutableStateOf(false) }
    SectionColumn {
        Caption(t("Optional. With your own free keys, Movies & Series add IMDb and Rotten Tomatoes ratings, cast, Top 10 today, Because you watched and subtitles from the internet. Without keys, Tiviate shows what your provider sends."))
        NavRow(if (guide) t("Hide the guide") else t("How to get the keys"), { guide = !guide }, tag = "apikeys_guide")
        if (guide) ApiKeysGuide()
        // Long keys are easier to paste on a phone.
        if (LocalFormFactor.current == FormFactor.TV) {
            app.tiviate.ui.components.PhonePanel(app.tiviate.data.PhoneLink.Form.KEYS, { f ->
                fun given(name: String) = f[name]?.trim()?.ifEmpty { null }
                graph.settings.update { it.copy(tmdbKey = given("tmdb") ?: it.tmdbKey, omdbKey = given("omdb") ?: it.omdbKey, openSubtitlesKey = given("opensubtitles") ?: it.openSubtitlesKey, aiKey = given("ai") ?: it.aiKey) }
                checking = true
                results = app.tiviate.data.MetaRepository.Service.entries.associateWith { graph.meta.check(it) }
                checking = false
            }, Modifier.fillMaxWidth())
        }
        val services = app.tiviate.data.MetaRepository.Service.entries
        listOf(
            Triple("TMDB", t("Descriptions, pictures, cast, Top 10 and recommendations"), tmdb to { v: String -> tmdb = v }),
            Triple("OMDb", t("IMDb and Rotten Tomatoes ratings (with TMDB)"), omdb to { v: String -> omdb = v }),
            Triple("OpenSubtitles", t("Subtitles from the internet in the film player"), openSubtitles to { v: String -> openSubtitles = v }),
        ).forEachIndexed { i, (name, what, field) ->
            val service = services[i]
            // Design A: one panel per key: what it adds and its state on top, the field under them.
            Column(Modifier.fillMaxWidth().background(Tokens.Surface, RoundedCornerShape(24.dp)).padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    app.tiviate.ui.components.RowText(name, what, Modifier.weight(1f))
                    results[service]?.let { r ->
                        val (text, color) = when (r) {
                            app.tiviate.data.MetaRepository.KeyCheck.Works -> t("Key works") to Tokens.Cyan
                            app.tiviate.data.MetaRepository.KeyCheck.Rejected -> t("Key not accepted") to Tokens.Danger
                            app.tiviate.data.MetaRepository.KeyCheck.Missing -> t("No key") to Tokens.TextSecondary
                            is app.tiviate.data.MetaRepository.KeyCheck.Failed -> tf("Couldn't check: %s", r.message) to Tokens.Danger
                        }
                        StatePill(text, color, "apikeys_result_${service.name.lowercase()}")
                    }
                }
                TvTextField(t("Paste or type the key"), field.first, field.second, tag = "apikeys_${service.name.lowercase()}", hint = name, password = true)
            }
        }
        ActionButton(if (checking) t("Checking…") else t("Save and check"), {
            if (checking) return@ActionButton
            checking = true
            scope.launch {
                graph.settings.update {
                    it.copy(tmdbKey = tmdb.trim().ifEmpty { null }, omdbKey = omdb.trim().ifEmpty { null }, openSubtitlesKey = openSubtitles.trim().ifEmpty { null })
                }
                results = services.associateWith { graph.meta.check(it) }
                checking = false
            }
        }, primary = true, tag = "apikeys_check")
        Caption(t("This product uses the TMDB API but is not endorsed or certified by TMDB."))
    }
}

/** How to get each key, step by step (also in docs/API_KEYS.md). */
@Composable
private fun ApiKeysGuide() {
    val step = TextStyle(color = Tokens.Text, fontSize = Tokens.BodySize)
    Column(Modifier.fillMaxWidth().background(Tokens.Surface, RoundedCornerShape(24.dp)).padding(20.dp).testTag("apikeys_guide_text"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Caption(t("Use a phone or a computer for the websites; then type each key here once, or paste it on a phone."))
        Text("TMDB", style = TextStyle(color = Tokens.Cyan, fontSize = Tokens.BodySize, fontWeight = FontWeight.SemiBold))
        Text(t("1. Create a free account on themoviedb.org."), style = step)
        Text(t("2. In your account settings, open API and ask for an API key (personal use)."), style = step)
        Text(t("3. Copy the \"API Key\" (the short one, not the long \"Read Access Token\") into TMDB here."), style = step)
        Text("OMDb", style = TextStyle(color = Tokens.Cyan, fontSize = Tokens.BodySize, fontWeight = FontWeight.SemiBold))
        Text(t("1. Open omdbapi.com/apikey.aspx, choose FREE (1,000 lookups a day) and enter your email."), style = step)
        Text(t("2. Open the link in the email to turn the key on, then copy the key into OMDb here."), style = step)
        Text("OpenSubtitles", style = TextStyle(color = Tokens.Cyan, fontSize = Tokens.BodySize, fontWeight = FontWeight.SemiBold))
        Text(t("1. Create a free account on opensubtitles.com."), style = step)
        Text(t("2. Open opensubtitles.com/consumers, add a consumer (any name) and copy its API key into OpenSubtitles here."), style = step)
        Text(t("3. A free key allows a few subtitle downloads a day."), style = step)
        Caption(t("To look titles up, Tiviate sends their names to these services. Your playlist, logins and viewing history stay on this device."))
    }
}

/** Where the grouped panels and the lines between rows go; set while laying out, read while drawing. */
private class PanelGeometry {
    var panels by mutableStateOf(emptyList<Pair<Float, Float>>())
    var lines by mutableStateOf(emptyList<Float>())
}

/**
 * A section's content, scrolling. Rows next to each other (ToggleRow, ValueRow, NavRow: marked [GroupedRow]) share one
 * rounded panel with thin lines between them (design A); headings, help lines and buttons sit between panels.
 * Padding is inside the scroll: the top room keeps the first focused row's ring whole (a scroll clips at its edge),
 * the bottom room lets the last row scroll clear of the screen edge.
 */
@Composable
internal fun SectionColumn(content: @Composable () -> Unit) {
    val geometry = remember { PanelGeometry() }
    val panel = Tokens.Surface
    val line = Tokens.Background
    val top = LocalSectionTop.current
    androidx.compose.runtime.CompositionLocalProvider(
        app.tiviate.ui.components.LocalRowIcon provides ::settingIcon,
        app.tiviate.ui.components.LocalRowLeft provides LocalSectionsFocus.current,
    ) { Layout(
        { top?.invoke(); content() },
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 6.dp, bottom = 48.dp).drawBehind {
            val corner = CornerRadius(24.dp.toPx())
            geometry.panels.forEach { (top, bottom) -> drawRoundRect(panel, Offset(0f, top), Size(size.width, bottom - top), corner) }
            val inset = 22.dp.toPx()
            geometry.lines.forEach { y -> drawLine(line, Offset(inset, y), Offset(size.width - inset, y), 1.dp.toPx()) }
        },
    ) { measurables, constraints ->
        val pad = 6.dp.roundToPx()
        val gap = 6.dp.roundToPx()
        val seam = 1.dp.roundToPx().coerceAtLeast(1)
        val width = constraints.maxWidth
        val grouped = measurables.map { it.layoutId == GroupedRow }
        val placeables = measurables.mapIndexed { i, m ->
            val w = if (grouped[i]) (width - 2 * pad).coerceAtLeast(0) else width
            m.measure(Constraints(minWidth = if (grouped[i]) w else 0, maxWidth = w))
        }
        val ys = IntArray(placeables.size)
        val panels = mutableListOf<Pair<Float, Float>>()
        val lines = mutableListOf<Float>()
        var y = 0
        var top = 0
        placeables.forEachIndexed { i, p ->
            if (grouped[i]) {
                if (i == 0 || !grouped[i - 1]) {
                    if (i > 0) y += gap
                    top = y
                    y += pad
                } else {
                    lines += y + seam / 2f
                    y += seam
                }
                ys[i] = y
                y += p.height
                if (i == placeables.lastIndex || !grouped[i + 1]) {
                    y += pad
                    panels += top.toFloat() to y.toFloat()
                }
            } else {
                if (i > 0) y += gap
                ys[i] = y
                y += p.height
            }
        }
        // At least the screen's height, content at the top: a shorter layout would be centred (blank space above a short section).
        layout(width, maxOf(y, constraints.minHeight)) {
            geometry.panels = panels
            geometry.lines = lines
            placeables.forEachIndexed { i, p -> p.place(if (grouped[i]) pad else 0, ys[i]) }
        }
    } }
}

@Composable
internal fun Caption(text: String) = Text(text, Modifier.padding(horizontal = 16.dp), style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize, lineHeight = 17.sp))

/** A setting showing its current value in a pill; OK moves to the next choice. Its help line, if any, sits under the name. */
@Composable
internal fun ValueRow(label: String, value: String, tag: String, caption: String? = null, swatch: androidx.compose.ui.graphics.Color? = null, onClick: () -> Unit) {
    val badge = app.tiviate.ui.components.LocalRowIcon.current(tag)
    FocusSurface(onClick = onClick, modifier = Modifier.leftTo(app.tiviate.ui.components.LocalRowLeft.current).fillMaxWidth().heightIn(min = 56.dp).layoutId(GroupedRow).testTag(tag), shape = Tokens.RowShape, scale = 1.01f) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            badge?.let { app.tiviate.ui.components.RowIcon(it) }
            SideOrUnder(Modifier.weight(1f), { app.tiviate.ui.components.RowText(label, caption) }) {
                Row(
                    Modifier.widthIn(max = 280.dp).background(Tokens.Cyan.copy(alpha = 0.16f).compositeOver(Tokens.Surface), Tokens.PillShape).padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    swatch?.let { Box(Modifier.size(14.dp).background(it, CircleShape)) }
                    Text(value, maxLines = 2, overflow = TextOverflow.Ellipsis, style = TextStyle(color = Tokens.Cyan, fontSize = 14.sp, fontWeight = FontWeight.Bold))
                }
            }
        }
    }
}

/**
 * A setting's name and what sits on its right (a value, buttons): side by side while the name keeps [minText] of room,
 * else the right-hand part goes under the name. On a phone a long value ("Up: next channel · Down: options") squeezed
 * the name into a column one word wide.
 */
@Composable
private fun SideOrUnder(modifier: Modifier, text: @Composable () -> Unit, minText: androidx.compose.ui.unit.Dp = 150.dp, side: @Composable () -> Unit) {
    Layout(contents = listOf(text, side), modifier = modifier) { (textPart, sidePart), c ->
        val gap = 14.dp.roundToPx()
        val under = 8.dp.roundToPx()
        val v = sidePart.first().measure(Constraints(maxWidth = c.maxWidth))
        if (c.maxWidth - v.width - gap >= minText.roundToPx()) {
            val t = textPart.first().measure(Constraints(maxWidth = c.maxWidth - v.width - gap))
            val h = maxOf(t.height, v.height)
            layout(c.maxWidth, h) { t.place(0, (h - t.height) / 2); v.place(c.maxWidth - v.width, (h - v.height) / 2) }
        } else {
            val t = textPart.first().measure(Constraints(maxWidth = c.maxWidth))
            layout(c.maxWidth, t.height + under + v.height) { t.place(0, 0); v.place(0, t.height + under) }
        }
    }
}

/**
 * An action or another screen as a row with a ›, in the same panel as the settings around it: Down reaches it like
 * any setting, instead of a small button found with Left/Right.
 */
@Composable
internal fun NavRow(label: String, onClick: () -> Unit, tag: String? = null, caption: String? = null, danger: Boolean = false, icon: ImageVector? = null) {
    FocusSurface(
        onClick = onClick,
        modifier = Modifier.leftTo(app.tiviate.ui.components.LocalRowLeft.current).fillMaxWidth().heightIn(min = 56.dp).layoutId(GroupedRow).then(if (tag != null) Modifier.testTag(tag) else Modifier),
        shape = Tokens.RowShape,
        scale = 1.01f,
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            (icon ?: app.tiviate.ui.components.LocalRowIcon.current(tag))?.let { app.tiviate.ui.components.RowIcon(it, danger) }
            app.tiviate.ui.components.RowText(label, caption, Modifier.weight(1f), color = if (danger) Tokens.Danger else Tokens.Text)
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = Tokens.TextSecondary, modifier = Modifier.size(22.dp))
        }
    }
}

/** A value changed with − and + (a guide's time offset): the name, then two small buttons, inside a settings panel. */
@Composable
private fun StepperRow(label: String, labelTag: String, minus: String, minusTag: String, onMinus: () -> Unit, plus: String, plusTag: String, onPlus: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).layoutId(GroupedRow).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SideOrUnder(Modifier.weight(1f), { Text(label, Modifier.testTag(labelTag), style = TextStyle(color = Tokens.Text, fontSize = Tokens.BodySize, fontWeight = FontWeight.Medium)) }) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ActionButton(minus, onMinus, Modifier.leftTo(app.tiviate.ui.components.LocalRowLeft.current), tag = minusTag)
                ActionButton(plus, onPlus, tag = plusTag)
            }
        }
    }
}

/** A line of information inside a settings panel (a code, a state, an error): no ›, nothing to press. */
@Composable
internal fun InfoRow(label: String, caption: String? = null, color: androidx.compose.ui.graphics.Color = Tokens.Text, trailing: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).layoutId(GroupedRow).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        app.tiviate.ui.components.RowText(label, caption, Modifier.weight(1f), color = color)
        trailing?.invoke()
    }
}

/** A short coloured state in a pill (Key works, Key not accepted…). */
@Composable
private fun StatePill(text: String, color: androidx.compose.ui.graphics.Color, tag: String) {
    Text(
        text,
        Modifier.background(color.copy(alpha = 0.16f).compositeOver(Tokens.Surface), Tokens.PillShape).padding(horizontal = 12.dp, vertical = 5.dp).testTag(tag),
        style = TextStyle(color = color, fontSize = 13.sp, fontWeight = FontWeight.Bold),
    )
}

private fun <T> List<T>.after(current: T): T = this[(indexOf(current).coerceAtLeast(0) + 1) % size]

@Composable
private fun GeneralSection() {
    val graph = LocalGraph.current
    val scope = rememberCoroutineScope()
    val settings by graph.settings.settings.collectAsStateWithLifecycle(graph.settings.latest)
    var ua by remember(settings.defaultUserAgent) { mutableStateOf(settings.defaultUserAgent.orEmpty()) }
    var pickLanguage by remember { mutableStateOf(false) }
    fun update(transform: (AppSettings) -> AppSettings) = scope.launch { graph.settings.update(transform) }
    if (pickLanguage) {
        app.tiviate.ui.player.ChoiceDialog(
            title = t("Language"),
            choices = listOf(app.tiviate.ui.player.Choice(t("TV's language"), settings.language == null) { pickLanguage = false; update { it.copy(language = null) } }) +
                app.tiviate.ui.I18n.LANGUAGES.map { (tag, name) ->
                    app.tiviate.ui.player.Choice(name, settings.language == tag) { pickLanguage = false; update { it.copy(language = tag) } }
                },
            tag = "language_dialog",
            onDismiss = { pickLanguage = false },
        )
        return
    }
    SectionColumn {
        ValueRow(t("Language"), settings.language?.let { tag -> app.tiviate.ui.I18n.LANGUAGES.firstOrNull { it.first == tag }?.second } ?: t("TV's language"), "setting_language") { pickLanguage = true }
        Heading(t("When Tiviate starts"))
        ToggleRow(t("Open last channel fullscreen on start"), settings.startFullscreen, { update { it.copy(startFullscreen = !it.startFullscreen) } }, tag = "setting_start_fullscreen", caption = t("When off, Tiviate starts on the TV guide; OK on a channel plays it."))
        // Phones upright (GitHub discussion #42): the last channel plays below the list; a TV always resumes it.
        if (LocalFormFactor.current != FormFactor.TV) {
            ToggleRow(t("Play the last channel when Tiviate opens"), settings.resumeOnPhone, { update { it.copy(resumeOnPhone = !it.resumeOnPhone) } }, tag = "setting_resume_phone")
        }
        ToggleRow(
            t("Show the TV guide"), settings.guideScreen, { update { it.copy(guideScreen = !it.guideScreen) } }, tag = "setting_guide_screen",
            caption = t("When off, Tiviate opens fullscreen, Right opens the channel list and Back leaves the app.") +
                (if (!settings.guideScreen) " " + t("The TV guide is still in the player's options when your playlist has one.") else ""),
        )
        val context = androidx.compose.ui.platform.LocalContext.current
        // Google Play builds leave out starting with the TV: it needs "Display over other apps", which Play restricts.
        if (!BuildConfig.PLAY) {
            ToggleRow(t("Start Tiviate when the TV turns on"), settings.autoStartOnBoot, {
                val turningOn = !settings.autoStartOnBoot
                update { it.copy(autoStartOnBoot = turningOn) }
                if (turningOn) AutoStart.askPermissionIfNeeded(context)
            }, tag = "setting_autostart", caption = t("On Android 10 and newer, allow \"Display over other apps\" for Tiviate when asked — the TV needs it to open Tiviate at start-up."))
        }
        Heading(t("Back"))
        // GitHub #63 (trmdi): Back from the guide back to the channel, not out of Tiviate.
        ToggleRow(t("Back in the TV guide returns to the channel"), settings.guideBackToVideo, { update { it.copy(guideBackToVideo = !it.guideBackToVideo) } }, tag = "setting_guide_back_to_video", caption = t("Back then goes between the channel and the TV guide; leave Tiviate with Exit Tiviate in the options."))
        ToggleRow(t("Confirm exit with a second Back"), settings.confirmExit, { update { it.copy(confirmExit = !it.confirmExit) } }, tag = "setting_confirm_exit")
        ToggleRow(t("Keep the channel playing in Settings"), settings.playInSettings, { update { it.copy(playInSettings = !it.playInSettings) } }, tag = "setting_play_in_settings", caption = t("To lock Settings with a PIN: Parental control → Lock Settings too."))
        Heading(t("Connection"))
        TvTextField(t("Default User-Agent (optional)"), ua, { ua = it }, tag = "setting_ua", hint = t("Leave empty to use Tiviate's"))
        ActionButton(t("Save User-Agent"), { update { it.copy(defaultUserAgent = ua.trim().ifEmpty { null }) } })
        var udpProxy by remember(settings.udpProxy) { mutableStateOf(settings.udpProxy.orEmpty()) }
        TvTextField(t("UDP proxy (optional)"), udpProxy, { udpProxy = it }, tag = "setting_udp_proxy", hint = "192.168.1.1:4022")
        Caption(t("For udp:// and rtp:// multicast channels: the address of a udpxy proxy on your network."))
        ActionButton(t("Save proxy"), { update { it.copy(udpProxy = udpProxy.trim().ifEmpty { null }) } }, tag = "setting_udp_proxy_save")
    }
}

@Composable
private fun RemoteSection() {
    val graph = LocalGraph.current
    val scope = rememberCoroutineScope()
    val settings by graph.settings.settings.collectAsStateWithLifecycle(graph.settings.latest)
    SectionColumn {
        ValueRow(
            t("Up / Down while watching"),
            if (settings.upDownMode == UpDownMode.UP_NEXT_DOWN_OPTIONS) t("Up: next channel · Down: options") else t("Up and Down: change channel"),
            "setting_updown",
            caption = t("Menu or a long press of OK always opens the options. CH+ and CH− always change channel."),
        ) {
            scope.launch {
                graph.settings.update {
                    it.copy(upDownMode = if (it.upDownMode == UpDownMode.ZAP) UpDownMode.UP_NEXT_DOWN_OPTIONS else UpDownMode.ZAP)
                }
            }
        }
        ToggleRow(t("Swap channel up and down"), settings.invertChannelKeys, {
            scope.launch { graph.settings.update { it.copy(invertChannelKeys = !it.invertChannelKeys) } }
        }, tag = "setting_invert_channel_keys", caption = t("Up and CH+ go to the previous channel, Down and CH− to the next."))
        ToggleRow(t("Left / Right change channel"), settings.leftRightZap, {
            scope.launch { graph.settings.update { it.copy(leftRightZap = !it.leftRightZap) } }
        }, tag = "setting_left_right_zap", caption = t("When on, the channel list and groups are on OK → Channels."))
        ToggleRow(t("OK opens the channel list"), settings.okOpensChannelList, {
            scope.launch { graph.settings.update { it.copy(okOpensChannelList = !it.okOpensChannelList, okShowsInfo = false) } }
        }, tag = "setting_ok_list")
        // A viewer's email: OK shows what's on, and it goes away by itself.
        ToggleRow(t("OK shows the info bar"), settings.okShowsInfo, {
            scope.launch { graph.settings.update { it.copy(okShowsInfo = !it.okShowsInfo, okOpensChannelList = false) } }
        }, tag = "setting_ok_info", caption = t("Hold OK or press Menu for the player options."))
        ToggleRow(t("Loop lists"), settings.wrapLists, {
            scope.launch { graph.settings.update { it.copy(wrapLists = !it.wrapLists) } }
        }, tag = "setting_wrap_lists", caption = t("Down on the last channel or TV guide row goes back to the first. The channel list and the option cards also go round the other way."))
        ToggleRow(t("Media buttons change channel"), settings.mediaButtons, {
            scope.launch { graph.settings.update { it.copy(mediaButtons = !it.mediaButtons) } }
        }, tag = "setting_media_buttons", caption = t("Next and Previous on headphones, Bluetooth remotes and car steering wheels switch channels, and Play/Pause pauses."))
        // Fixed code (GitHub #140): off, the TV shows a new random code each time; on, it keeps the viewer's own.
        var fixedOn by remember(settings.phoneFixedCode) { mutableStateOf(settings.phoneFixedCode != null) }
        var fixedCode by remember(settings.phoneFixedCode) { mutableStateOf(settings.phoneFixedCode.orEmpty()) }
        ToggleRow(t("Fixed code"), fixedOn, {
            fixedOn = !fixedOn
            if (!fixedOn) scope.launch { graph.settings.update { it.copy(phoneFixedCode = null) } }
        }, tag = "setting_fixed_code", caption = t("Off: the TV shows a new code each time. On: it keeps the code you choose. Anyone on your Wi-Fi who knows it can send things to this TV, so use at least 6 digits and a network you trust."))
        if (fixedOn) {
            TvTextField(
                t("Code"), fixedCode, { v -> fixedCode = v.filter(Char::isDigit).take(app.tiviate.data.PhoneLink.MAX_CODE) },
                tag = "setting_fixed_code_value", hint = "123456", keyboardType = androidx.compose.ui.text.input.KeyboardType.Number,
            )
            if (fixedCode.length < app.tiviate.data.PhoneLink.MIN_FIXED_CODE) Caption(t("The code needs at least 6 digits."))
            ActionButton(t("Save code"), {
                if (fixedCode.length >= app.tiviate.data.PhoneLink.MIN_FIXED_CODE) scope.launch { graph.settings.update { it.copy(phoneFixedCode = fixedCode) } }
            }, primary = fixedCode.length >= app.tiviate.data.PhoneLink.MIN_FIXED_CODE, tag = "setting_fixed_code_save")
        }
        ToggleRow(t("Left goes back to aired programmes"), settings.leftToArchive, {
            scope.launch { graph.settings.update { it.copy(leftToArchive = !it.leftToArchive) } }
        }, tag = "setting_left_archive", caption = t("Channels with an archive, in the TV guide and the channel list: Left goes to the programmes you can watch again. Hold Left for the groups."))
        val nav = LocalNavigator.current
        NavRow(t("Option cards (show, hide, order)"), { nav.push(Screen.OptionCards) }, tag = "setting_option_cards")
        NavRow(t("Remote buttons"), { nav.push(Screen.RemoteButtonSettings) }, tag = "setting_remote_buttons")
    }
}

/** "0 h", "+1 h", "−2 h 30 min". */
internal fun offsetLabel(minutes: Int): String {
    if (minutes == 0) return "0 h"
    val sign = if (minutes > 0) "+" else "−"
    val m = kotlin.math.abs(minutes)
    return sign + (m / 60).toString() + " h" + if (m % 60 != 0) " ${m % 60} min" else ""
}

@Composable
private fun RecordingSection() {
    val graph = LocalGraph.current
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    val settings by graph.settings.settings.collectAsStateWithLifecycle(graph.settings.latest)
    val folders = remember { app.tiviate.data.record.Recordings.folders(context) }
    val current = app.tiviate.data.record.Recordings.folder(context, settings.recordingFolder)
    val index = folders.indexOfFirst { it.path == current.path }.coerceAtLeast(0)
    SectionColumn {
        Caption(t("Record the channel you are watching from the options, or a programme from the TV guide (long-press OK on it). While it records, a recording uses one of your provider's connections."))
        ToggleRow(t("Allow recording"), settings.recordingAllowed, { scope.launch { graph.settings.update { it.copy(recordingAllowed = !it.recordingAllowed) } } }, tag = "setting_recording_allowed", caption = t("Off: Record disappears from the player options and the TV guide, so nobody fills the storage by mistake. Recordings already made or booked stay."))
        val free = android.text.format.Formatter.formatShortFileSize(context, app.tiviate.data.record.Recordings.freeBytes(current))
        ValueRow(
            t("Save recordings to"),
            (if (index == 0) t("This device") else t("USB drive or memory card")) + "  ·  " + tf("%s free", free),
            "setting_recording_folder",
        ) {
            if (folders.size > 1) {
                val next = folders[(index + 1) % folders.size]
                scope.launch { graph.settings.update { it.copy(recordingFolder = next.path) } }
            }
        }
        if (folders.size == 1) Caption(t("Plug in a USB drive to record onto it."))
        ValueRow(t("Start recordings early"), tf("%d min", settings.recordEarlyMin), "setting_record_early") {
            scope.launch { graph.settings.update { it.copy(recordEarlyMin = listOf(0, 1, 2, 5, 10, 15).after(it.recordEarlyMin)) } }
        }
        ValueRow(t("End recordings late"), tf("%d min", settings.recordLateMin), "setting_record_late") {
            scope.launch { graph.settings.update { it.copy(recordLateMin = listOf(0, 2, 5, 10, 15, 30, 45, 60, 90).after(it.recordLateMin)) } }
        }
        Caption(t("Guides are often a few minutes off: a programme recorded from the TV guide starts this much earlier and ends this much later."))
        ToggleRow(t("Download films and episodes"), settings.downloads, { scope.launch { graph.settings.update { it.copy(downloads = !it.downloads) } } }, tag = "setting_downloads", caption = t("A Download button on films, and hold OK on an episode. Downloads are kept, played and deleted with the recordings; while one downloads it uses one of your provider's connections."))
        NavRow(t("Open recordings"), { nav.push(Screen.Recordings) }, tag = "setting_open_recordings")
    }
}

private enum class PinStep { NEW, CONFIRM, CHECK_THEN_NEW, CHECK_THEN_OFF }

@Composable
private fun ParentalSection() {
    val graph = LocalGraph.current
    val scope = rememberCoroutineScope()
    val settings by graph.settings.settings.collectAsStateWithLifecycle(graph.settings.latest)
    var step by remember { mutableStateOf<PinStep?>(null) }
    var firstPin by remember { mutableStateOf("") }
    var note by remember { mutableStateOf<String?>(null) }
    var settingWord by remember { mutableStateOf(false) }
    val shieldContext = androidx.compose.ui.platform.LocalContext.current
    var strictShield by remember { mutableStateOf(app.tiviate.player.GalileoShield.strict(shieldContext)) }
    var shieldPin by remember { mutableStateOf(false) }
    if (shieldPin) {
        PinDialog(t("Enter the current PIN"), onPin = { pin ->
            val ok = app.tiviate.player.GalileoShield.setStrict(shieldContext, settings, pin, !strictShield)
            if (ok) { graph.player.stop(); strictShield = !strictShield; shieldPin = false }
            ok
        }, onCancel = { shieldPin = false })
        return
    }
    if (settingWord) {
        app.tiviate.ui.organise.TextInputDialog(t("Recovery word"), t("A word only grown-ups know (empty: none)"), "", onSave = { word ->
            settingWord = false
            scope.launch { graph.settings.update { it.copy(pinRecoveryHash = word.takeIf(String::isNotBlank)?.let(Parental::recoveryHash)) } }
            note = if (word.isBlank()) t("Recovery word removed") else t("Recovery word saved")
        }, onCancel = { settingWord = false }, tag = "pin_recovery_dialog")
        return
    }
    SectionColumn {
        Heading(t("Galileo Shield"))
        Caption(t("Local visual protection is always on. Live streams wait at least 40 seconds."))
        Caption(t("The first scan downloads a verified model (about 11 MB). Video is never sent to the model provider."))
        if (settings.pinHash != null) {
            ToggleRow(t("Strict visual protection"), strictShield, { shieldPin = true }, caption = t("Changing sensitivity requires your parental PIN."))
        } else {
            Caption(t("Set a parental PIN to change protection sensitivity."))
        }
        Caption(t("A 4-digit PIN locks the channels and groups you choose. Long-press OK on a channel (or in a group) and pick Lock. Locked channels ask for the PIN before they play."))
        Caption(t("The same PIN can lock Settings too, so nobody changes them without it (Lock Settings too, once a PIN is set)."))
        ToggleRow(
            t("Hide adult films and series"), settings.hideAdult, { scope.launch { graph.settings.update { it.copy(hideAdult = !it.hideAdult) } } }, tag = "setting_hide_adult",
            caption = t("The ones the provider marks for adults, and the ones whose name or group says XXX, 18+ or Adult, in every group. Providers send no age ratings, so some may still show."),
        )
        if (settings.pinHash == null) {
            NavRow(t("Set a PIN"), { note = null; step = PinStep.NEW }, tag = "setting_pin_set")
        } else {
            Caption(tf("Locked: %1\$d channels, %2\$d groups", settings.lockedChannels.size, settings.lockedGroups.size))
            ToggleRow(t("Lock Settings too"), settings.lockSettings, {
                scope.launch { graph.settings.update { it.copy(lockSettings = !it.lockSettings) } }
            }, tag = "setting_lock_settings")
            ValueRow(
                t("Stay unlocked"),
                when (settings.unlockMinutes) {
                    0 -> t("Until you leave Tiviate")
                    app.tiviate.data.UNLOCK_EVERY_TIME -> t("Ask every time")
                    else -> tf("%d min", settings.unlockMinutes)
                },
                "setting_unlock_minutes",
            ) {
                scope.launch { graph.settings.update { it.copy(unlockMinutes = listOf(0, app.tiviate.data.UNLOCK_EVERY_TIME, 10, 30, 60, 120).after(it.unlockMinutes)) } }
            }
            ValueRow(
                t("Close the PIN screen after"),
                when (val sec = settings.pinTimeoutSec) { 0 -> t("Off"); in 1..59 -> tf("%d s", sec); else -> tf("%d min", sec / 60) },
                "setting_pin_timeout",
            ) {
                scope.launch { graph.settings.update { it.copy(pinTimeoutSec = listOf(0, 30, 60, 120).after(it.pinTimeoutSec)) } }
            }
            ToggleRow(t("Pause the PIN after 5 wrong tries"), settings.pinLockout, { scope.launch { graph.settings.update { it.copy(pinLockout = !it.pinLockout) } } }, tag = "setting_pin_lockout")
            NavRow(t("Change PIN"), { note = null; step = PinStep.CHECK_THEN_NEW }, tag = "setting_pin_change")
            ValueRow(t("Recovery word"), if (settings.pinRecoveryHash != null) t("Set") else t("None"), "setting_pin_recovery", caption = t("If the PIN is forgotten, the PIN pad's Forgot PIN? takes this word instead: it opens the lock and removes the PIN, to choose a new one.")) { settingWord = true }
            NavRow(t("Turn off parental control"), { note = null; step = PinStep.CHECK_THEN_OFF }, tag = "setting_pin_off", danger = true)
        }
        note?.let { Caption(it) }
    }
    when (step) {
        PinStep.NEW -> PinDialog(t("Choose a 4-digit PIN"), onPin = { pin -> firstPin = pin; step = PinStep.CONFIRM; true }, onCancel = { step = null })
        PinStep.CONFIRM -> PinDialog(t("Enter the same PIN again"), onPin = { pin ->
            if (pin == firstPin) {
                scope.launch { graph.settings.update { it.copy(pinHash = Parental.hash(pin)) } }
                graph.player.unlock()
                note = t("PIN saved")
            } else {
                note = t("The PINs didn't match. Try again.")
            }
            step = null
            true
        }, onCancel = { step = null })
        PinStep.CHECK_THEN_NEW, PinStep.CHECK_THEN_OFF -> PinDialog(t("Enter the current PIN"), onPin = { pin ->
            Parental.matches(settings, pin).also { ok ->
                if (!ok) return@also
                if (step == PinStep.CHECK_THEN_NEW) {
                    step = PinStep.NEW
                } else {
                    scope.launch { graph.settings.update { it.copy(pinHash = null, pinRecoveryHash = null, lockedChannels = emptySet(), lockedGroups = emptySet(), lockSettings = false) } }
                    note = t("Parental control is off")
                    step = null
                }
            }
        }, onCancel = { step = null })
        null -> Unit
    }
}

@Composable
internal fun Heading(text: String) = Text(text, Modifier.padding(start = 4.dp, top = 14.dp, bottom = 2.dp), style = TextStyle(color = Tokens.Text, fontSize = 17.sp, fontWeight = FontWeight.Bold))

@Composable
private fun PlaylistsSection() {
    val graph = LocalGraph.current
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val playlists by graph.playlists.playlists.collectAsStateWithLifecycle(emptyList())
    val settings by graph.settings.settings.collectAsStateWithLifecycle(graph.settings.latest)
    var confirm by remember { mutableStateOf<PlaylistEntity?>(null) }

    val pending = confirm
    if (pending != null) {
        val first = remember { FocusRequester() }
        LaunchedEffect(Unit) { focusSoon(first) }
        Column(Modifier.fillMaxWidth().background(Tokens.Surface, Tokens.Shape).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(tf("Delete “%s”?", pending.name), style = TextStyle(color = Tokens.Text, fontSize = Tokens.HeadingSize, fontWeight = FontWeight.SemiBold))
            Caption(t("Its channels, favorites and history on this device are removed."))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ActionButton(t("Delete"), {
                    confirm = null
                    // On the app's scope: leaving Settings right away must not stop a delete halfway.
                    graph.appScope.launch {
                        graph.player.stop()
                        graph.playlists.delete(pending.id)
                        val remaining = graph.db.playlists().all()
                        if (remaining.isEmpty()) {
                            graph.settings.update { it.copy(activePlaylistId = null, lastChannelKey = null, lastGroup = null) }
                            nav.replaceAll(Screen.Welcome)
                        } else if (settings.activePlaylistId == pending.id) {
                            graph.settings.update { it.copy(activePlaylistId = (remaining.firstOrNull { p -> p.enabled } ?: remaining.first()).id, lastChannelKey = null, lastGroup = null) }
                        }
                    }
                }, Modifier.focusRequester(first), primary = true, tag = "confirm_delete")
                ActionButton(t("Cancel"), { confirm = null })
            }
        }
        return
    }

    SectionColumn {
        // Your playlists first: most come here to manage them; the options follow, grouped.
        // The same player model the Live screen uses: switching here plays the new playlist there.
        val player: app.tiviate.ui.player.PlayerViewModel = androidx.lifecycle.viewmodel.compose.viewModel(factory = app.tiviate.ui.player.PlayerViewModel.factory(graph))
        playlists.forEachIndexed { i, p ->
            // Keyed: after Move up / down the focused button travels with its playlist.
            androidx.compose.runtime.key(p.id) {
                PlaylistCard(i, p, active = p.id == settings.activePlaylistId, movable = playlists.size > 1, onDelete = { confirm = p }, onUse = { player.switchPlaylist(p.id); nav.replaceAll(Screen.Player) })
            }
        }
        if (playlists.any { !it.enabled }) Caption(t("A playlist that is off keeps its channels but is not updated, not offered when switching and not used as a backup."))
        if (playlists.size > 1) {
            var updatingAll by remember { mutableStateOf(false) }
            NavRow(if (updatingAll) t("Updating…") else t("Update all playlists"), {
                if (!updatingAll) {
                    updatingAll = true
                    graph.appScope.launch { graph.playlists.syncAll(); updatingAll = false }
                }
            }, tag = "playlist_update_all")
        }
        // Rows, not a line of buttons: Down walks through them like the settings (design A); same words as the welcome screen.
        Heading(t("Add another playlist"))
        NavRow(t("M3U link"), { nav.push(Screen.AddPlaylist(PlaylistType.M3U_URL)) }, caption = t("Paste a playlist web address"), icon = Icons.Rounded.Link)
        NavRow(t("Xtream Codes"), { nav.push(Screen.AddPlaylist(PlaylistType.XTREAM)) }, caption = t("Server, username and password"), icon = Icons.Rounded.Key)
        NavRow(t("Stalker portal"), { nav.push(Screen.AddPlaylist(PlaylistType.STALKER)) }, tag = "add_stalker", caption = t("Portal address and MAC"))
        NavRow(t("Local file"), { nav.push(Screen.AddPlaylist(PlaylistType.M3U_FILE)) }, caption = t("An .m3u file on this device"), icon = Icons.Rounded.FolderOpen)
        // Organise from your phone (0.7.4): the page is served only while this panel is open.
        val active = settings.activePlaylistId
        if (active != null) {
            var organising by remember { mutableStateOf(false) }
            NavRow(
                if (organising) t("Stop organising from your phone") else t("Organise from your phone"), { organising = !organising }, tag = "setting_organise_phone",
                caption = t("Hide, rename and move groups and channels from a phone on the same Wi-Fi, or copy this TV's setup to another TV."),
            )
            if (organising) {
                val activity = androidx.compose.ui.platform.LocalContext.current as? android.app.Activity
                val organiser = remember(active) {
                    app.tiviate.data.PhoneOrganiser(
                        graph.channels, active,
                        backup = { app.tiviate.data.backup.Backup(graph.db, graph.settings, BuildConfig.VERSION_NAME).toJson() },
                        restore = { json ->
                            require(org.json.JSONObject(json).optString("app") in app.tiviate.APP_NAMES) { "Not a ${app.tiviate.APP_NAME} backup" }
                            graph.appScope.launch {
                                restoreJson(graph, json)
                                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { activity?.recreate() }
                            }
                        },
                        addGuide = { url -> graph.playlists.addEpgSource(url) },
                    )
                }
                // On a TV the panel opened below the screen, and Down had nothing to move to (Reddit, Tokyotree, 5 Dec 2026):
                // it scrolls into view, again as it grows (the code shows once its server is up).
                val inView = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
                var panelHeight by remember { mutableIntStateOf(0) }
                LaunchedEffect(panelHeight) { if (panelHeight > 0) inView.bringIntoView() }
                app.tiviate.ui.components.PhonePanel(
                    app.tiviate.data.PhoneLink.Form.ORGANISE, onReceive = {},
                    Modifier.fillMaxWidth().bringIntoViewRequester(inView).onSizeChanged { panelHeight = it.height },
                    onAsk = organiser::answer,
                )
            }
        }
        Heading(t("Channels"))
        ToggleRow(t("Tidier channel names"), settings.plainChannelNames, {
            val on = !settings.plainChannelNames
            scope.launch { graph.settings.update { it.copy(plainChannelNames = on) }; graph.playlists.applyPlainNames(on) }
        }, tag = "setting_plain_names", caption = t("Styled letters such as ⓋⒾⓅ or ᴿᴬᵂ become plain, symbols go, and rows like \"##### UK SPORTS #####\" that only separate the list are hidden."))
        ValueRow(t("Sort channels"), settings.channelSort.label, "setting_channel_sort") {
            scope.launch { graph.settings.update { it.copy(channelSort = ChannelSort.entries.after(it.channelSort)) } }
        }
        ToggleRow(t("Number every group 1, 2, 3…"), settings.numberEachGroup, { scope.launch { graph.settings.update { it.copy(numberEachGroup = !it.numberEachGroup) } } }, tag = "setting_number_each_group", caption = t("Each group counts its channels from 1, and the number keys pick from the group you are in. All channels keeps the playlist's numbers."))
        ToggleRow(t("Give a channel's repeats one number"), settings.oneNumberForRepeats, { scope.launch { graph.settings.update { it.copy(oneNumberForRepeats = !it.oneNumberForRepeats) } } }, tag = "setting_one_number_repeats")
        ValueRow(t("Open a playlist on"), settings.openPlaylistOn.label, "setting_open_on") {
            scope.launch { graph.settings.update { it.copy(openPlaylistOn = OpenOn.entries.after(it.openPlaylistOn)) } }
        }
        Heading(t("Guide"))
        ToggleRow(t("Match guides more loosely"), settings.looseGuideMatch, {
            val on = !settings.looseGuideMatch
            scope.launch { graph.settings.update { it.copy(looseGuideMatch = on) }; graph.playlists.relinkGuides(on, settings.guideIdOnly) }
        }, tag = "setting_loose_guide", caption = t("More channels find their guide: \"&\" counts as \"and\", long names one letter apart match, and a channel without a guide takes its other copy's. Hold OK on a channel → Assign guide to fix one."))
        ToggleRow(t("Match guides by channel id only"), settings.guideIdOnly, {
            val on = !settings.guideIdOnly
            scope.launch { graph.settings.update { it.copy(guideIdOnly = on) }; graph.playlists.relinkGuides(settings.looseGuideMatch, on) }
        }, tag = "setting_guide_id_only", caption = t("For a guide made for your list: a channel gets a guide only when its tvg-id is the guide's channel id, never by its name."))
        // Favorites (Reddit, r/Tiviate): their own sort, and numbers 1, 2, 3… for the remote's number keys.
        Heading(t("Favorites"))
        ValueRow(t("Sort favorites"), settings.favoritesSort.label, "setting_favorites_sort") {
            scope.launch { graph.settings.update { it.copy(favoritesSort = listOf(ChannelSort.MANUAL, ChannelSort.NAME, ChannelSort.NUMBER).after(it.favoritesSort)) } }
        }
        ToggleRow(t("Number favorites 1, 2, 3…"), settings.numberFavorites, { scope.launch { graph.settings.update { it.copy(numberFavorites = !it.numberFavorites) } } }, tag = "setting_number_favorites", caption = t("In Favorites the list counts from 1, and the number keys pick from it."))
        Heading(t("Updates"))
        ValueRow(t("Update playlists"), settings.playlistUpdate.label, "setting_playlist_update") {
            scope.launch { graph.settings.update { it.copy(playlistUpdate = app.tiviate.data.PlaylistUpdate.entries.after(it.playlistUpdate)) } }
        }
        ToggleRow(t("Don't load hidden groups"), settings.skipHiddenGroups, {
            scope.launch {
                graph.settings.update { it.copy(skipHiddenGroups = !it.skipHiddenGroups) }
                graph.appScope.launch { graph.playlists.syncAll() } // the change shows after a reload
            }
        }, tag = "setting_skip_hidden")
        ToggleRow(t("Update a playlist when switching to it"), settings.updateOnSwitch, { scope.launch { graph.settings.update { it.copy(updateOnSwitch = !it.updateOnSwitch) } } }, tag = "setting_update_on_switch", caption = t("Hidden groups are left out when a playlist loads, guide included: much faster with very big playlists. Showing a group again reloads the playlist."))
    }
}

@Composable
private fun PlaylistCard(index: Int, p: PlaylistEntity, active: Boolean, movable: Boolean, onDelete: () -> Unit, onUse: () -> Unit) {
    val graph = LocalGraph.current
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    var channels by remember(p.id) { mutableStateOf<Int?>(null) }
    var account by remember(p.id) { mutableStateOf<XtreamAccount?>(null) }
    var syncing by remember(p.id) { mutableStateOf(false) }
    var namesEditor by remember(p.id) { mutableStateOf(false) }
    // Choose countries (an imd-tv idea, 0.7.4): offered when the groups name two countries or more.
    var choosingCountries by remember { mutableStateOf(false) }
    // Read again each time the list opens: films and series load after the channels, and the choice changes what is hidden.
    val countries by produceState(emptyMap<String, CountryGroups>(), p.id, p.lastSyncAt, choosingCountries) {
        value = countryGroups(graph, p.id)
    }
    // Its own window over the whole screen: drawn here, inside the scrolling list of settings, the sheet showed only its
    // title and none of the countries.
    if (choosingCountries) androidx.compose.ui.window.Dialog(
        { choosingCountries = false },
        androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        androidx.compose.runtime.CompositionLocalProvider(app.tiviate.ui.components.LocalRowLeft provides null) { CountriesDialog(p.id, countries) { choosingCountries = false } }
    }
    // What to load (an imd-tv idea, 0.7.4): only accounts with films and series offer it.
    var loadChoices by remember { mutableStateOf(false) }
    val hasLibrary = remember(p) { p.type == app.tiviate.data.db.PlaylistType.STALKER || runCatching { app.tiviate.data.LibraryRepository.libraryCreds(p) }.getOrNull() != null }
    fun setLoad(live: Boolean = p.loadLive, movies: Boolean = p.loadMovies, series: Boolean = p.loadSeries) = graph.appScope.launch {
        graph.playlists.setLoad(p.id, live, movies, series)
        graph.playlists.sync(p.id).collect { }
    }
    var prefixes by remember(p.id, p.namePrefixes) { mutableStateOf(p.namePrefixes.orEmpty()) }
    var suffixes by remember(p.id, p.nameSuffixes) { mutableStateOf(p.nameSuffixes.orEmpty()) }
    LaunchedEffect(p.id, p.lastSyncAt) {
        channels = graph.playlists.channelCount(p.id)
        if (p.type == PlaylistType.XTREAM || p.type == PlaylistType.M3U_URL) account = graph.playlists.xtreamAccount(p.id)
    }
    val typeIcon = when (p.type) {
        PlaylistType.M3U_URL -> Icons.Rounded.Link
        PlaylistType.M3U_FILE -> Icons.Rounded.FolderOpen
        PlaylistType.XTREAM -> Icons.Rounded.Dns
        PlaylistType.STALKER -> Icons.Rounded.Router
    }
    // Design A: the playlist is one panel of rows in the Settings list (they group by themselves): what it is first,
    // then each action as a row with a › that Down reaches, instead of a block of small buttons.
    Column(Modifier.fillMaxWidth().layoutId(GroupedRow).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(48.dp).background(Tokens.BrandGradient, CircleShape), contentAlignment = Alignment.Center) {
                Icon(typeIcon, contentDescription = null, tint = Tokens.Text, modifier = Modifier.size(24.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(p.name, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = Tokens.Text, fontSize = 19.sp, fontWeight = FontWeight.Bold))
                    if (active) Text(t("Active"), style = TextStyle(color = Tokens.Background, fontSize = Tokens.CaptionSize, fontWeight = FontWeight.Bold), modifier = Modifier.background(Tokens.Cyan, Tokens.PillShape).padding(horizontal = 10.dp, vertical = 2.dp))
                    if (!p.enabled) Text(t("Off"), style = TextStyle(color = Tokens.Text, fontSize = Tokens.CaptionSize, fontWeight = FontWeight.Bold), modifier = Modifier.background(Tokens.TextSecondary.copy(alpha = 0.35f), Tokens.PillShape).padding(horizontal = 10.dp, vertical = 2.dp).testTag("playlist_off_$index"))
                }
                Text(
                    when (p.type) {
                        PlaylistType.M3U_URL -> t("M3U link")
                        PlaylistType.M3U_FILE -> t("Local file")
                        PlaylistType.XTREAM -> t("Xtream Codes")
                        PlaylistType.STALKER -> t("Stalker portal")
                    },
                    style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize),
                )
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            channels?.let { InfoChip(Icons.Rounded.LiveTv, "$it") }
            p.lastSyncAt?.let { InfoChip(Icons.Rounded.Sync, DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it))) }
            account?.let { a ->
                a.status?.let { InfoChip(Icons.Rounded.VerifiedUser, it, if (it.equals("Active", ignoreCase = true)) Tokens.Cyan else Tokens.Danger) }
                a.expiresAtMs?.let { exp ->
                    val days = ((exp - System.currentTimeMillis()) / 86_400_000L).coerceAtLeast(0)
                    InfoChip(Icons.Rounded.Event, tf("Expires %s", DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(exp))) + "  ·  $days d", if (days < 7) Tokens.Danger else Tokens.TextSecondary)
                }
                a.maxConnections?.let { InfoChip(Icons.Rounded.Devices, "${a.activeConnections ?: 0}/$it") }
            }
        }
        p.lastError?.let { Text(it, style = TextStyle(color = Tokens.Danger, fontSize = Tokens.CaptionSize)) }
    }
    if (!active && p.enabled) NavRow(t("Use this playlist"), onUse, tag = "playlist_use_$index", icon = Icons.Rounded.PlayArrow)
    NavRow(if (syncing) t("Updating…") else t("Update now"), {
        if (!syncing) {
            syncing = true
            graph.appScope.launch {
                graph.playlists.sync(p.id).collect { }
                syncing = false
            }
        }
    }, tag = "playlist_refresh_$index", icon = Icons.Rounded.Refresh)
    NavRow(t("Edit"), { nav.push(Screen.AddPlaylist(p.type, editId = p.id)) }, tag = "playlist_edit_$index", icon = Icons.Rounded.Edit)
    NavRow(t("Names editor"), { namesEditor = !namesEditor }, tag = "playlist_names_$index", icon = Icons.Rounded.TextFields)
    if (namesEditor) {
        Caption(t("Remove these from the start and end of channel names, separated by commas — for example \"UK:, IN |\" and \"| FHD, HEVC\"."))
        TvTextField(t("Prefixes to remove"), prefixes, { prefixes = it }, tag = "names_prefixes_$index")
        TvTextField(t("Suffixes to remove"), suffixes, { suffixes = it }, tag = "names_suffixes_$index")
        ActionButton(t("Apply"), {
            namesEditor = false
            scope.launch { graph.playlists.setNameEditor(p.id, prefixes, suffixes) }
        }, primary = true, tag = "names_apply_$index")
    }
    if (hasLibrary) {
        NavRow(
            t("What to load"), { loadChoices = !loadChoices }, tag = "playlist_load_$index", icon = Icons.Rounded.Tune,
            caption = if (loadChoices) t("Turn off what you don't watch from this account: it loads faster and uses less storage. The playlist updates now.") else null,
        )
        if (loadChoices) {
            ToggleRow(t("Live TV"), p.loadLive, { setLoad(live = !p.loadLive) }, tag = "playlist_load_live_$index")
            ToggleRow(t("Movies"), p.loadMovies, { setLoad(movies = !p.loadMovies) }, tag = "playlist_load_movies_$index")
            ToggleRow(t("Series"), p.loadSeries, { setLoad(series = !p.loadSeries) }, tag = "playlist_load_series_$index")
        }
    }
    if (countries.size > 1) NavRow(t("Choose countries"), { choosingCountries = true }, tag = "playlist_countries_$index", icon = Icons.Rounded.Public)
    if (!active) NavRow(if (p.enabled) t("Turn off") else t("Turn on"), { scope.launch { graph.playlists.setEnabled(p.id, !p.enabled) } }, tag = "playlist_enabled_$index", icon = Icons.Rounded.PowerSettingsNew)
    if (movable) {
        // Always shown (a no-op at the ends) so the focused row never vanishes on TV.
        NavRow(t("Move up"), { scope.launch { graph.playlists.move(p.id, up = true) } }, tag = "playlist_up_$index", icon = Icons.Rounded.ArrowUpward)
        NavRow(t("Move down"), { scope.launch { graph.playlists.move(p.id, up = false) } }, tag = "playlist_down_$index", icon = Icons.Rounded.ArrowDownward)
    }
    NavRow(t("Delete"), onDelete, tag = "playlist_delete_$index", icon = Icons.Rounded.Delete, danger = true)
    Box(Modifier) // ends this playlist's panel: the next playlist gets its own
}

@Composable
private fun GuideSection() {
    val graph = LocalGraph.current
    val scope = rememberCoroutineScope()
    val sources by graph.playlists.epgSources.collectAsStateWithLifecycle(emptyList())
    val settings by graph.settings.settings.collectAsStateWithLifecycle(graph.settings.latest)
    var url by remember { mutableStateOf("") }
    // The update runs app-wide: coming back to Settings shows it going on instead of offering another (GitHub #44).
    val guide by graph.playlists.guideProgress.collectAsStateWithLifecycle()
    val updating = guide != null
    var unguided by remember { mutableStateOf<List<app.tiviate.data.db.ChannelEntity>?>(null) }
    var assigning by remember { mutableStateOf<app.tiviate.data.db.ChannelEntity?>(null) }
    assigning?.let { ch ->
        app.tiviate.ui.organise.AssignGuideDialog(ch, onDismiss = { assigning = null }) {
            assigning = null
            scope.launch { unguided = graph.db.channels().withoutGuide(ch.playlistId) }
        }
        return
    }
    val manualSources = sources.count { it.origin == EpgOrigin.MANUAL }
    SectionColumn {
        Heading(t("TV guide sources"))
        Caption(t("The guide from your playlist is added automatically. Add more XMLTV links (plain, .gz or .xz) to fill gaps."))
        // Design A: one panel per guide. Its switch turns it on or off (GitHub #54: the playlist's own guide can step
        // aside for one the viewer added); the rows under it adjust, rename, remove and order it.
        sources.forEach { s ->
            val updated = s.lastSyncAt?.let { tf("Updated %s", DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it))) } ?: t("Not updated yet")
            ToggleRow(
                s.name + if (s.origin == EpgOrigin.AUTO) "  (from playlist)" else "",
                s.enabled,
                { scope.launch { graph.playlists.setEpgSourceEnabled(s.id, !s.enabled, settings.looseGuideMatch, settings.guideIdOnly) } },
                tag = "epg_enabled_${s.id}",
                // A playlist's guide can be a list of many links: the first, and how many more (all of them filled a phone's screen).
                caption = if (s.url.startsWith(app.tiviate.data.sync.EpgSyncer.PORTAL_GUIDE)) t("Stalker portal") + "\n" + updated
                else s.url.split(',').map { it.trim() }.filter { it.isNotEmpty() }.let { links ->
                    XtreamUrls.redact(links.firstOrNull() ?: s.url) + if (links.size > 1) "  +${links.size - 1}" else ""
                } + "\n" + updated,
            )
            s.lastError?.let { InfoRow(t(it), color = Tokens.Danger) } // known errors are translated
            // A guide in the wrong time zone: move all its programmes by an hour at a time.
            StepperRow(
                tf("Time offset: %s", offsetLabel(s.timeOffsetMin)), "epg_offset_${s.id}",
                "−1 h", "epg_offset_minus_${s.id}", { scope.launch { graph.channels.setEpgOffset(s.id, s.timeOffsetMin - 60) } },
                "+1 h", "epg_offset_plus_${s.id}", { scope.launch { graph.channels.setEpgOffset(s.id, s.timeOffsetMin + 60) } },
            )
            var renaming by remember(s.id) { mutableStateOf(false) }
            var newName by remember(s.id, s.name) { mutableStateOf(s.name) }
            if (renaming) {
                TvTextField(t("Source name"), newName, { newName = it }, tag = "epg_name_${s.id}")
                ActionButton(t("Save name"), { renaming = false; scope.launch { graph.playlists.renameEpgSource(s.id, newName) } }, tag = "epg_name_save_${s.id}")
            } else {
                NavRow(t("Rename"), { renaming = true }, tag = "epg_rename_${s.id}")
            }
            if (s.origin == EpgOrigin.MANUAL) NavRow(t("Remove"), { scope.launch { graph.playlists.deleteEpgSource(s.id) } }, tag = "epg_remove_${s.id}", danger = true)
            if (s.origin == EpgOrigin.MANUAL && manualSources > 1) {
                NavRow(t("Move up"), { scope.launch { graph.playlists.moveEpgSource(s.id, up = true) } }, tag = "epg_up_${s.id}")
                NavRow(t("Move down"), { scope.launch { graph.playlists.moveEpgSource(s.id, up = false) } }, tag = "epg_down_${s.id}")
            }
            Box(Modifier) // ends this guide's panel: the next guide gets its own
        }
        if (manualSources > 1) Caption(t("When two guide links have the same channel, the higher one wins (from the next guide update)."))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TvTextField(t("Add a guide link"), url, { url = it }, Modifier.weight(1f), tag = "epg_url", hint = "http://…/guide.xml.gz")
            ActionButton(t("Add"), {
                val link = url.trim()
                if (link.startsWith("http", ignoreCase = true)) scope.launch { graph.playlists.addEpgSource(link); url = "" }
            }, Modifier.padding(bottom = 4.dp), tag = "epg_add")
        }
        NavRow(guide?.let { g -> g.percent?.let { tf("Updating guide… %d%%", it) } ?: tf("Updating guide… %d programmes", g.programmes) } ?: t("Update guide now"), {
            val pid = settings.activePlaylistId ?: return@NavRow
            // GitHub #106: a link typed but not added was left out of the update, and nowhere in the list.
            val link = url.trim().takeIf { it.startsWith("http", ignoreCase = true) }
            if (link != null) url = ""
            if (!updating) graph.appScope.launch {
                link?.let { graph.playlists.addEpgSource(it) }
                runCatching { graph.playlists.refreshGuide(pid) }
            }
        }, tag = "epg_refresh")
        settings.activePlaylistId?.let { pid ->
            NavRow(if (unguided == null) t("Channels without a guide") else t("Hide the list"), {
                scope.launch { unguided = if (unguided == null) graph.db.channels().withoutGuide(pid) else null }
            }, tag = "epg_unguided")
            NavRow(t("Clear guide data"), {
                if (!updating) graph.appScope.launch { runCatching { graph.playlists.clearGuide(pid) } }
            }, tag = "epg_clear", caption = t("Clear guide data removes every programme and loads the guide again: it helps when the guide shows old or wrong programmes."))
            unguided?.let { list ->
                Caption(if (list.isEmpty()) t("Every channel has a guide.") else tf("%d channels have no guide. OK picks one by hand.", list.size))
                @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // shortcut: the first 300 only, so a huge unmatched playlist can't freeze Settings; a paged list if anyone needs more.
                    list.take(300).forEach { ch -> ActionButton(ch.name, { assigning = ch }, tag = "unguided_${ch.id}") }
                }
            }
        }
        Heading(t("Updates"))
        val context = androidx.compose.ui.platform.LocalContext.current
        ValueRow(t("Keep past programmes for"), if (settings.epgPastDays == 1) "1 day" else "${settings.epgPastDays} days", "setting_epg_past_days") {
            scope.launch { graph.settings.update { it.copy(epgPastDays = listOf(1, 2, 3, 7).after(it.epgPastDays)) } }
        }
        ToggleRow(t("Programme descriptions"), settings.guideDescriptions, { scope.launch { graph.settings.update { it.copy(guideDescriptions = !it.guideDescriptions) } } }, tag = "setting_guide_descriptions", caption = t("Off keeps only programme titles: the guide loads faster and takes less space. Applies at the next guide update."))
        ValueRow(t("Reminders come before the start"), tf("%d min", settings.reminderLeadMinutes), "setting_reminder_lead") {
            scope.launch { graph.settings.update { it.copy(reminderLeadMinutes = listOf(1, 2, 5, 10, 15).after(it.reminderLeadMinutes)) } }
        }
        // GitHub #89 (trmdi): phones and tablets choose how much time the guide shows; less time, wider tiles.
        if (app.tiviate.ui.LocalFormFactor.current != app.tiviate.ui.FormFactor.TV) {
            ValueRow(t("Time shown in the guide"), tf("%d min", settings.phoneGuideMinutes), "setting_phone_guide_minutes") {
                scope.launch { graph.settings.update { it.copy(phoneGuideMinutes = app.tiviate.ui.phone.nextPhoneGuideMinutes(it.phoneGuideMinutes)) } }
            }
        }
        // GitHub #94: a reminder nobody answers switches to its channel when the programme starts.
        ToggleRow(t("Switch to the channel when it starts"), settings.reminderAutoSwitch, { scope.launch { graph.settings.update { it.copy(reminderAutoSwitch = !it.reminderAutoSwitch) } } }, tag = "setting_reminder_auto_switch")
        // Reddit (WillingObscurity): Radar out of the side menus; Search keeps its button.
        ToggleRow(t("Show Radar"), settings.showRadar, { scope.launch { graph.settings.update { it.copy(showRadar = !it.showRadar) } } }, tag = "setting_show_radar")
        // My reminders: the ones still to come; OK cancels one.
        val upcoming = app.tiviate.data.Reminders.all(settings).filter { it.startMs > System.currentTimeMillis() }
        if (upcoming.isNotEmpty()) {
            Caption(t("Your reminders (OK cancels one):"))
            val timeFormat = android.text.format.DateFormat.getTimeFormat(context)
            val dateFormat = android.text.format.DateFormat.getMediumDateFormat(context)
            upcoming.forEach { r ->
                val day = java.util.Date(r.startMs)
                ActionButton("${dateFormat.format(day)} ${timeFormat.format(day)}  ·  ${r.channelName}  ·  ${r.title}", {
                    scope.launch { app.tiviate.data.Reminders.cancel(context, graph.settings, r) }
                }, tag = "reminder_row_${r.startMs}")
            }
        }
        ToggleRow(t("Update the guide when Tiviate starts"), settings.updateOnStart, { scope.launch { graph.settings.update { it.copy(updateOnStart = !it.updateOnStart) } } }, tag = "setting_update_on_start")
        ValueRow(t("Update the guide every"), tf("%d hours", settings.updateIntervalHours), "setting_update_interval") {
            val next = listOf(6, 12, 24).after(settings.updateIntervalHours)
            scope.launch { graph.settings.update { it.copy(updateIntervalHours = next) } }
            graph.appScope.launch(kotlinx.coroutines.Dispatchers.IO) { SyncScheduler.schedulePeriodic(context, next) }
        }
    }
}

/**
 * Scores and fixtures from ESPN (off until turned on), the leagues to show and the teams followed. The first league
 * change keeps the country's leagues as the viewer's own list, with that one changed.
 */
@Composable
private fun SportsSection() {
    val graph = LocalGraph.current
    val scope = rememberCoroutineScope()
    val settings by graph.settings.settings.collectAsStateWithLifecycle(graph.settings.latest)
    fun update(transform: (AppSettings) -> AppSettings) = scope.launch { graph.settings.update(transform) }
    val country = remember { java.util.Locale.getDefault().country }
    val follows = app.tiviate.data.SportsScores.followed(settings)
    // A team stays listed (shown off) until the section closes: OK on it doesn't take the focus away with the row.
    var shownTeams by remember { mutableStateOf(emptyList<app.tiviate.data.FollowedTeam>()) }
    LaunchedEffect(follows) { shownTeams = (shownTeams + follows).distinct() }
    SectionColumn {
        ToggleRow(t("Show Sports"), settings.showSports, { update { it.copy(showSports = !it.showSports) } }, tag = "setting_show_sports", caption = t("Off takes Sports out of the menus and the games out of an empty Search. Turn it back on here."))
        if (!settings.showSports) return@SectionColumn
        ToggleRow(t("Scores and fixtures from the internet"), settings.sportsScores, { update { it.copy(sportsScores = !it.sportsScores) } }, tag = "setting_sports_scores", caption = t("Downloads public scores and schedules from ESPN for the leagues below, only while Sports is open. ESPN sees your IP address, the app and Android versions, and which leagues and days are asked for. Nothing about your channels or playlists is sent.") + " " + t("On phones, Sports is at the top of Search, so scores load there too."))
        if (settings.sportsScores) {
            ToggleRow(t("Best quality first"), settings.sportsBestQuality, { update { it.copy(sportsBestQuality = !it.sportsBestQuality) } }, tag = "setting_sports_best_quality", caption = t("A game's channels list 4K first, then FHD, HD and SD, as their names say."))
            ValueRow(t("Hide scores"), settings.sportsHideScores.label, "setting_sports_hide_scores", caption = t("Spoiler-free: scores stay hidden until you ask. OK on a finished game, or hold OK on any game, shows its score.")) {
                update { it.copy(sportsHideScores = app.tiviate.data.ScoreSpoilers.entries.after(it.sportsHideScores)) }
            }
            ToggleRow(t("Goal alerts for my teams"), settings.goalAlerts, { update { it.copy(goalAlerts = !it.goalAlerts) } }, tag = "setting_goal_alerts", caption = t("While Tiviate is open, a goal of a team you follow (football, hockey) shows for a few seconds over any screen."))
            ToggleRow(t("Preview a game while choosing"), settings.sportsPreview, { update { it.copy(sportsPreview = !it.sportsPreview) } }, tag = "setting_sports_preview", caption = t("Resting on a live game for a moment plays its channel beside the scores."))
            Heading(t("Leagues"))
            val picked = app.tiviate.data.SportsScores.leagues(settings, country)
            app.tiviate.core.sports.Leagues.ALL.groupBy { it.group }.forEach { (group, leagues) ->
                Caption(t(group))
                leagues.forEach { l ->
                    ToggleRow(t(l.name), l.id in picked, {
                        update { s -> app.tiviate.data.SportsScores.leagues(s, country).let { now -> s.copy(sportsLeagues = if (l.id in now) now - l.id else now + l.id) } }
                    }, tag = "setting_league_${l.id}")
                }
            }
            Heading(t("Teams you follow"))
            if (shownTeams.isEmpty()) Caption(t("None yet: in Sports, hold OK on a game to follow a team."))
            shownTeams.forEach { team ->
                val league = app.tiviate.core.sports.Leagues.byId(team.league)?.name?.let(::t) ?: team.league
                ToggleRow("${team.name} · $league", team in follows, {
                    update { s -> s.copy(sportsTeams = if (team.stored in s.sportsTeams) s.sportsTeams - team.stored else s.sportsTeams + team.stored) }
                }, tag = "setting_team_${team.league}:${team.teamId}")
            }
        }
    }
}

@Composable
private fun PlayerSection() {
    val graph = LocalGraph.current
    val scope = rememberCoroutineScope()
    val settings by graph.settings.settings.collectAsStateWithLifecycle(graph.settings.latest)
    fun update(transform: (AppSettings) -> AppSettings) = scope.launch { graph.settings.update(transform) }
    SectionColumn {
        // Discussion #83: related options together, the rarely needed ones folded away (Advanced, at the end).
        val label = settings.bufferPreset.label
        ValueRow(t("Buffer size"), label, "setting_buffer", caption = t("A bigger buffer helps if channels often pause to load; a smaller one changes channels faster on a good connection.")) {
            update { it.copy(bufferPreset = nextPreset(it.bufferPreset)) }
        }
        ToggleRow(t("Always highest quality"), settings.highestQuality, { update { it.copy(highestQuality = !it.highestQuality) } }, tag = "setting_highest_quality", caption = t("Off: automatic — the quality follows your connection."))
        ToggleRow(t("Black screen while switching channels"), settings.blackOnSwitch, { update { it.copy(blackOnSwitch = !it.blackOnSwitch) } }, tag = "setting_black")
        // Reddit (azione1992): another player restarts a stream stuck loading after 5–30 s, the viewer's choice.
        ValueRow(t("Restart a channel stuck loading after"), tf("%d s", settings.stuckRestartSec), "setting_stuck_restart") {
            update { it.copy(stuckRestartSec = listOf(5, 10, 15, 20, 30).after(it.stuckRestartSec)) }
        }
        Heading(t("Picture and sound"))
        ToggleRow(t("Match TV refresh rate to video"), settings.matchRefreshRate, { update { it.copy(matchRefreshRate = !it.matchRefreshRate) } }, tag = "setting_afr", caption = t("Switches the TV to each channel's frame rate (50 Hz for 25 or 50 fps, 60 Hz for 30 or 60 fps), which removes judder; the screen may blink when it switches."))
        ToggleRow(t("Prefer surround sound (5.1/7.1) when a channel has it"), settings.preferSurround, { update { it.copy(preferSurround = !it.preferSurround) } }, tag = "setting_surround")
        ValueRow(t("Upmix stereo to 5.1"), settings.stereoUpmixMode.label, "setting_stereo_upmix",
            caption = t("Requires 5.1 PCM output. Passthrough skips the effect. Tunneling is suspended while upmix is on.")) {
            update { it.copy(stereoUpmixMode = StereoUpmixMode.entries.after(it.stereoUpmixMode)) }
        }
        if (settings.stereoUpmixMode == StereoUpmixMode.FULL_STEREO) {
            fun adjustRear(delta: Int) = update {
                it.copy(rearSpeakerPercent = (it.rearSpeakerPercent + delta).coerceIn(REAR_PERCENT_RANGE))
            }
            StepperRow(
                tf("Rear speakers (%d%% of front level)", settings.rearSpeakerPercent), "setting_rear_level",
                "−1%", "setting_rear_minus", { adjustRear(-1) },
                "+1%", "setting_rear_plus", { adjustRear(1) },
            )
        }
        ToggleRow(t("Audio passthrough (Dolby, DTS)"), settings.audioPassthrough, { update { it.copy(audioPassthrough = !it.audioPassthrough) } }, tag = "setting_passthrough", caption = t("Surround sound goes to the TV, soundbar or receiver as it is, when it can take it. Turn off if one gives no sound: Tiviate then decodes it."))
        ValueRow(t("Audio sync"), app.tiviate.ui.player.audioSyncLabel(settings.audioOffsetMs), "setting_audio_sync") {
            update { it.copy(audioOffsetMs = listOf(0, 50, 100, 150, 200, 300, 400, 500, -500, -400, -300, -200, -150, -100, -50).after(it.audioOffsetMs)) }
        }
        Heading(t("Live TV and the archive"))
        ToggleRow(t("Rewind live TV"), settings.liveRewind, { update { it.copy(liveRewind = !it.liveRewind) } }, tag = "setting_live_rewind")
        if (settings.liveRewind) {
            ValueRow(t("Keep the last"), tf("%d min", settings.liveRewindMinutes), "setting_live_rewind_minutes") {
                update { it.copy(liveRewindMinutes = listOf(15, 30, 60, 120).after(it.liveRewindMinutes)) }
            }
        }
        Caption(t("Pause and go back on any live channel: Tiviate keeps the last minutes on the device while you watch (about 1 GB an hour in HD). Channels take a moment longer to start."))
        // GitHub #53: how far Left/Right skip in the archive (to jump past adverts).
        ValueRow(t("Skip with Left/Right in the archive"), settings.archiveSkipSec.let { if (it < 60) tf("%d s", it) else tf("%d min", it / 60) }, "setting_archive_skip") {
            update { it.copy(archiveSkipSec = listOf(5, 10, 15, 30, 60, 120, 300).after(it.archiveSkipSec)) }
        }
        // GitHub #105 (Denio-7): the corner badge while the archive plays can go.
        ToggleRow(t("Show \"Catch-up\" in the corner while the archive plays"), settings.catchupBadge, { update { it.copy(catchupBadge = !it.catchupBadge) } }, tag = "setting_catchup_badge")
        ToggleRow(t("Play from another playlist when a channel can't play"), settings.failoverToOtherPlaylists, { update { it.copy(failoverToOtherPlaylists = !it.failoverToOtherPlaylists) } }, tag = "setting_failover")
        ToggleRow(t("Play a channel's repeats as its sources"), settings.repeatsAsSources, { update { it.copy(repeatsAsSources = !it.repeatsAsSources) } }, tag = "setting_repeats_as_sources", caption = t("Multi-source lists (one channel listed with several links) show one row; the player's Sources option picks a link."))
        // Only with repeats as sources: the player looks up a channel's other links then.
        if (settings.repeatsAsSources) {
            ToggleRow(t("Try the channel's other sources in the same list"), settings.failoverWithinPlaylist, { update { it.copy(failoverWithinPlaylist = !it.failoverWithinPlaylist) } }, tag = "setting_failover_siblings", caption = t("Multi-source lists (one channel listed with several links) play the next link when one fails."))
        }
        Heading(t("Films and series"))
        ToggleRow(t("Speed button for films and episodes"), settings.filmSpeed, { update { it.copy(filmSpeed = !it.filmSpeed) } }, tag = "setting_film_speed", caption = t("Play films and episodes from 0.5× to 2×. Live channels always play at normal speed."))
        ToggleRow(t("Play the next episode automatically"), settings.autoNextEpisode, { update { it.copy(autoNextEpisode = !it.autoNextEpisode) } }, tag = "setting_auto_next")
        Heading(t("More"))
        // Reddit (dberthia): more Multi-view layouts; four equal, one big and three small, or two side by side.
        val multiLayout = when { settings.multiViewTwo -> t("Two pictures side by side"); settings.multiViewBig -> t("One big picture and three small"); else -> t("Four equal pictures") }
        ValueRow(t("Multi-view"), multiLayout, "setting_multiview_layout") {
            update { s -> when { s.multiViewTwo -> s.copy(multiViewTwo = false, multiViewBig = false); s.multiViewBig -> s.copy(multiViewBig = false, multiViewTwo = true); else -> s.copy(multiViewBig = true) } }
        }
        // Sofiane: channels go straight to the player picked the first time; turning this off forgets it (the next pick asks again).
        val externalContext = androidx.compose.ui.platform.LocalContext.current
        ToggleRow(t("Always open channels in another player"), settings.alwaysExternalPlayer, { app.tiviate.player.ExternalPlayer.forget(externalContext); update { it.copy(alwaysExternalPlayer = !it.alwaysExternalPlayer) } }, tag = "setting_external")
        ToggleRow(t("Picture-in-picture when Home is pressed"), settings.pipOnHome, { update { it.copy(pipOnHome = !it.pipOnHome) } }, tag = "setting_pip_home")
        // Swipes need a touch screen; a TV remote has none (review of PR #60).
        if (app.tiviate.ui.LocalFormFactor.current != app.tiviate.ui.FormFactor.TV) {
            ToggleRow(t("Brightness and volume gestures"), settings.touchSideGestures, { update { it.copy(touchSideGestures = !it.touchSideGestures) } }, tag = "setting_touch_gestures", caption = t("Phones and tablets: swipe up/down in the left quarter of the screen to change brightness and in the right quarter for volume; the middle of the screen still changes channels."))
            // Discussion #69 (AlexYangYH): turning the phone works also with its rotation lock on.
            ToggleRow(t("Turn with the device, even with auto-rotate off"), settings.followTilt, { update { it.copy(followTilt = !it.followTilt) } }, tag = "setting_follow_tilt", caption = t("Sideways goes fullscreen and upright brings back the list and the TV guide, whatever the rotation lock says."))
            // GitHub #73: the clock and battery stay in view; fullscreen video still hides them.
            ToggleRow(t("Show the status bar when the phone is upright"), settings.statusBarUpright, { update { it.copy(statusBarUpright = !it.statusBarUpright) } }, tag = "setting_status_bar")
        }
        // Phones and tablets only: on TVs it would lag and fail.
        if (app.tiviate.ui.LocalFormFactor.current != app.tiviate.ui.FormFactor.TV) {
            val bgContext = androidx.compose.ui.platform.LocalContext.current
            // Android 13+: the notification with play/pause and stop needs this permission.
            val askNotifications = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { }
            ToggleRow(t("Keep playing in the background"), settings.backgroundPlayback, {
                val turningOn = !settings.backgroundPlayback
                update { it.copy(backgroundPlayback = !it.backgroundPlayback) }
                if (turningOn && android.os.Build.VERSION.SDK_INT >= 33 &&
                    bgContext.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
                ) askNotifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }, tag = "setting_background_playback", caption = t("Leaving Tiviate or turning the screen off keeps the sound playing, with play/pause in the notification."))
        }
        val captionContext = androidx.compose.ui.platform.LocalContext.current
        NavRow(t("Subtitle style (TV settings)"), {
            runCatching { captionContext.startActivity(android.content.Intent(android.provider.Settings.ACTION_CAPTIONING_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }, tag = "setting_caption_style", caption = t("Subtitles use the size, colour and background chosen in the TV's caption settings."))
        // GitHub #165: Tiviate's own subtitle look, each over the TV's caption setting (the default) and the channel's own style.
        ValueRow(t("Subtitle size"), settings.subtitleSize.label, "setting_subtitle_size") {
            update { it.copy(subtitleSize = app.tiviate.data.SubtitleSize.entries.after(it.subtitleSize)) }
        }
        ValueRow(t("Subtitle position"), settings.subtitlePosition.label, "setting_subtitle_position") {
            update { it.copy(subtitlePosition = app.tiviate.data.SubtitlePosition.entries.after(it.subtitlePosition)) }
        }
        ValueRow(t("Subtitle background"), settings.subtitleBackground.label, "setting_subtitle_background", caption = t("Subtitles sent as pictures keep their own look.")) {
            update { it.copy(subtitleBackground = app.tiviate.data.SubtitleBackground.entries.after(it.subtitleBackground)) }
        }
        Heading(t("For all channels"))
        ValueRow(
            t("Audio language"),
            settings.preferredAudioLanguage?.let { java.util.Locale.forLanguageTag(it).displayLanguage.ifBlank { it } } ?: t("Not set"),
            "setting_audio_lang",
        ) { if (settings.preferredAudioLanguage != null) update { it.copy(preferredAudioLanguage = null) } }
        Caption(t("Choose it while watching: Down → Audio → \"Use this language for all channels\". OK here clears it."))
        ToggleRow(t("Subtitles on"), settings.subtitlesForAll, { update { it.copy(subtitlesForAll = !it.subtitlesForAll) } }, tag = "setting_subs_all")
        ToggleRow(t("Subtitles on for English channels"), settings.englishSubtitles, { update { it.copy(englishSubtitles = !it.englishSubtitles) } }, tag = "setting_subs_english")
        ValueRow(t("Display mode"), settings.displayMode.label, "setting_display_mode") { update { it.copy(displayMode = DisplayMode.entries.after(it.displayMode)) } }
        ValueRow(t("Zoom"), "${settings.zoomPercent}%", "setting_zoom") { update { it.copy(zoomPercent = listOf(100, 110, 120, 130, 140, 150).after(it.zoomPercent)) } }
        // For a channel that plays without sound or a picture that turns green: most never need these.
        Folded(t("Advanced"), "setting_playback_advanced") {
            ToggleRow(t("Prefer software video decoder"), settings.preferSoftwareDecoder, { update { it.copy(preferSoftwareDecoder = !it.preferSoftwareDecoder) } }, tag = "setting_software")
            ToggleRow(t("Prefer software audio decoder"), settings.preferSoftwareAudio, { update { it.copy(preferSoftwareAudio = !it.preferSoftwareAudio) } }, tag = "setting_software_audio", caption = t("Turn on if a channel plays without sound or the sound stutters."))
            ToggleRow(t("Tunneled playback"), settings.tunneling, { update { it.copy(tunneling = !it.tunneling) } }, tag = "setting_tunneling")
            ToggleRow(t("Use TextureView for the video"), settings.videoTextureView, { update { it.copy(videoTextureView = !it.videoTextureView) } }, tag = "setting_texture_view", caption = t("Keeps the last picture on screen while switching (some TVs turn green without it); may cost HDR or overlays on others."))
            ToggleRow(
                t("Sync DVB subtitles to the picture (beta)"), settings.syncDvbSubtitles,
                { update { it.copy(syncDvbSubtitles = !it.syncDvbSubtitles) } },
                tag = "setting_sync_dvb_subs",
                caption = t("On: subtitle pages from providers that send them on another clock are put back on the stream's clock. Off keeps the player exactly as before."),
            )
            ToggleRow(t("Try catch-up even when the playlist says nothing about it"), settings.catchupGuess, { update { it.copy(catchupGuess = !it.catchupGuess) } }, tag = "setting_catchup_guess")
        }
    }
}

/** A group of options folded away until opened (discussion #83: the rarely needed ones out of the way). */
@Composable
private fun Folded(title: String, tag: String, content: @Composable () -> Unit) {
    var open by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    FocusSurface(onClick = { open = !open }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 56.dp).testTag(tag), container = Color.Transparent, shape = Tokens.RowShape) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, modifier = Modifier.weight(1f), style = TextStyle(color = Tokens.Text, fontSize = 17.sp, fontWeight = FontWeight.Bold))
            Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, contentDescription = null, tint = Tokens.TextSecondary)
        }
    }
    if (open) content()
}

private fun nextPreset(p: BufferPreset) = BufferPreset.entries[(p.ordinal + 1) % BufferPreset.entries.size]

/** The launcher icon (TV or player styles); the one picked shows once Tiviate leaves the screen (see AppIcons). */
@Composable
private fun AppIconPicker() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val shown = remember { app.tiviate.AppIcons.current(context) }
    var picked by remember { mutableStateOf(app.tiviate.AppIcons.pending(context) ?: shown) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        app.tiviate.AppIcons.all.forEach { c ->
            val selected = c == picked
            FocusSurface(
                onClick = { app.tiviate.AppIcons.choose(context, c); picked = c },
                modifier = Modifier.testTag("app_icon_${c.key}")
                    .then(if (selected) Modifier.border(1.5.dp, Tokens.Cyan, Tokens.SmallShape) else Modifier),
                container = if (selected) Tokens.Selected else Tokens.Surface,
                shape = Tokens.SmallShape,
            ) {
                Column(Modifier.width(96.dp).padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(c.preview), contentDescription = null, modifier = Modifier.size(64.dp))
                    Text(
                        t(c.label), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = TextStyle(color = if (selected) Tokens.Cyan else Tokens.Text, fontSize = Tokens.CaptionSize, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
                    )
                }
            }
        }
    }
    if (picked != shown) Caption(t("The new icon appears after you leave Tiviate."))
}

@Composable
private fun AppearanceSection() {
    val graph = LocalGraph.current
    val scope = rememberCoroutineScope()
    val settings by graph.settings.settings.collectAsStateWithLifecycle(graph.settings.latest)
    fun update(transform: (AppSettings) -> AppSettings) = scope.launch { graph.settings.update(transform) }
    SectionColumn {
        ValueRow(t("Accent colour"), settings.accent.label, "setting_accent", swatch = androidx.compose.ui.graphics.Color(settings.accent.argb)) { update { it.copy(accent = app.tiviate.data.AccentColor.entries.after(it.accent)) } }
        ValueRow(t("Background"), settings.backgroundTheme.label, "setting_background") { update { it.copy(backgroundTheme = app.tiviate.data.BackgroundTheme.entries.after(it.backgroundTheme)) } }
        ValueRow(t("Font size"), settings.fontSize.label, "setting_font_size") { update { it.copy(fontSize = app.tiviate.data.FontSize.entries.after(it.fontSize)) } }
        // Reddit (dberthia): the guide's text apart from the rest of the app.
        ValueRow(t("TV guide font size"), settings.guideFontSize?.label ?: t("Same as the app"), "setting_guide_font_size") {
            update { it.copy(guideFontSize = app.tiviate.ui.guide.nextGuideFontSize(it.guideFontSize)) }
        }
        ValueRow(t("Panel transparency"), "${settings.panelTransparency} %", "setting_transparency") { update { it.copy(panelTransparency = listOf(0, 20, 40, 60).after(it.panelTransparency)) } }
        ToggleRow(t("Solid black info bar"), settings.solidInfoBar, { update { it.copy(solidInfoBar = !it.solidInfoBar) } }, tag = "setting_solid_info_bar")
        ToggleRow(t("Animations"), settings.animations, { update { it.copy(animations = !it.animations) } }, tag = "setting_animations")
        ToggleRow(t("Loading spinner"), settings.loadingSpinner, { update { it.copy(loadingSpinner = !it.loadingSpinner) } }, tag = "setting_loading_spinner", caption = t("The spinning wheel while a channel opens or changes."))
        Heading(t("Channels"))
        ToggleRow(t("Bigger channel logos"), settings.bigLogos, { update { it.copy(bigLogos = !it.bigLogos) } }, tag = "setting_big_logos")
        ValueRow(t("Logo style"), settings.logoStyle.label, "setting_logo_style") { update { it.copy(logoStyle = app.tiviate.data.LogoStyle.entries.after(it.logoStyle)) } }
        ToggleRow(t("Two-line channel names"), settings.twoLineNames, { update { it.copy(twoLineNames = !it.twoLineNames) } }, tag = "setting_two_line_names")
        ToggleRow(t("Show channel numbers"), settings.showChannelNumbers, { update { it.copy(showChannelNumbers = !it.showChannelNumbers) } }, tag = "setting_show_numbers")
        ToggleRow(t("Prefer the guide's channel logos"), settings.guideLogosFirst, { update { it.copy(guideLogosFirst = !it.guideLogosFirst) } }, tag = "setting_guide_logos_first", caption = t("Off: the playlist's logo comes first and the guide's icon fills in where it has none."))
        val logoContext = androidx.compose.ui.platform.LocalContext.current
        var folderNote by remember { mutableStateOf<String?>(null) }
        val folderPicker = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) {
                runCatching { logoContext.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                update { it.copy(logoFolder = uri.toString()) }
            }
        }
        NavRow(
            if (settings.logoFolder == null) t("Choose a logos folder") else t("Change the logos folder"),
            { runCatching { folderPicker.launch(null) }.onFailure { folderNote = t("This device can't pick a folder.") } },
            tag = "setting_logo_folder",
            caption = folderNote ?: t("Pictures named like a channel (for example \"BBC One.png\") replace its logo."),
        )
        if (settings.logoFolder != null) NavRow(t("Stop using the folder"), { update { it.copy(logoFolder = null) } }, tag = "setting_logo_folder_off")
        // Logos and posters load again from the provider: for pictures that changed or broke.
        val imageContext = androidx.compose.ui.platform.LocalContext.current
        var cacheCleared by remember { mutableStateOf(false) }
        NavRow(if (cacheCleared) t("Picture cache cleared") else t("Clear picture cache"), {
            coil3.SingletonImageLoader.get(imageContext).let { it.memoryCache?.clear(); it.diskCache?.clear() }
            cacheCleared = true
        }, tag = "setting_clear_images")
        Heading(t("Groups list"))
        ToggleRow(t("Show \"All channels\""), settings.showAllChannels, { update { it.copy(showAllChannels = !it.showAllChannels) } }, tag = "setting_show_all")
        // GitHub #139: every enabled playlist's channels in one group (with two playlists or more).
        ToggleRow(t("Show \"All channels in all playlists\""), settings.allPlaylistsChannels, { update { it.copy(allPlaylistsChannels = !it.allPlaylistsChannels) } }, tag = "setting_all_playlists_channels")
        ToggleRow(t("Show \"Favorites\""), settings.showFavoritesGroup, { update { it.copy(showFavoritesGroup = !it.showFavoritesGroup) } }, tag = "setting_show_favorites")
        ToggleRow(t("Show \"Recent\""), settings.showRecentGroup, { update { it.copy(showRecentGroup = !it.showRecentGroup) } }, tag = "setting_show_recent")
        ToggleRow(t("Show \"Catch-up\": every channel with an archive"), settings.showCatchupGroup, { update { it.copy(showCatchupGroup = !it.showCatchupGroup) } }, tag = "setting_show_catchup")
        ToggleRow(t("Channel counts beside the groups"), settings.groupCounts, { update { it.copy(groupCounts = !it.groupCounts) } }, tag = "setting_group_counts")
        ToggleRow(t("Playlists as sections in the groups"), settings.playlistSections, { update { it.copy(playlistSections = !it.playlistSections) } }, tag = "setting_playlist_sections")
        ToggleRow(t("Continue watching on the TV's home screen"), settings.homeWatchNext, { update { it.copy(homeWatchNext = !it.homeWatchNext) } }, tag = "setting_home_watch_next", caption = t("Films and episodes you haven't finished appear in the home screen's Watch Next row (Android TV, not Fire TV)."))
        ToggleRow(t("Show Favorites only"), settings.favoritesOnly, { update { it.copy(favoritesOnly = !it.favoritesOnly) } }, tag = "setting_favorites_only", caption = t("The groups list offers only your favorites, and every playlist opens on them."))
        // Hide, show and order the playlist's groups (also in a channel's menu): where people coming from other players look.
        settings.activePlaylistId?.let { pid ->
            val nav = LocalNavigator.current
            NavRow(t("Manage groups"), { nav.push(Screen.ManageGroups(pid)) }, tag = "setting_manage_groups")
        }
        Heading(t("TV guide"))
        ToggleRow(t("TV guide over the full-screen video"), settings.guideOverlay, { update { it.copy(guideOverlay = !it.guideOverlay) } }, tag = "setting_guide_overlay")
        if (!settings.guideOverlay) ToggleRow(t("Smaller video preview in the TV guide"), settings.guideSmallPreview, { update { it.copy(guideSmallPreview = !it.guideSmallPreview) } }, tag = "setting_guide_small_preview")
        ToggleRow(t("Two-line programme titles in the guide"), settings.twoLineTitles, { update { it.copy(twoLineTitles = !it.twoLineTitles) } }, tag = "setting_two_line_titles")
        ToggleRow(
            t("Colour shows by genre"), settings.genreColours, { update { it.copy(genreColours = !it.genreColours) } }, tag = "setting_genre_colours",
            caption = t("Movies purple, series pink, sports orange, news blue, kids yellow, documentaries teal. Not every guide says the genre."),
        )
        ValueRow(t("Highlight in the TV guide"), settings.guideHighlight.label, "setting_guide_highlight") {
            update { it.copy(guideHighlight = GuideHighlight.entries.after(it.guideHighlight)) }
        }
        Heading(t("Screens"))
        ToggleRow(t("Channel list with a small video window"), settings.listPreview, { update { it.copy(listPreview = !it.listPreview) } }, tag = "setting_list_preview")
        ToggleRow(t("Stay on the channel list after switching"), settings.stayOnList, { update { it.copy(stayOnList = !it.stayOnList) } }, tag = "setting_stay_on_list")
        ValueRow(t("Play the channel you stop on in the list"), if (settings.autoplayDelaySec == 0) t("Off") else "after ${settings.autoplayDelaySec} s", "setting_autoplay") {
            update { it.copy(autoplayDelaySec = listOf(0, 1, 2, 3).after(it.autoplayDelaySec)) }
        }
        ToggleRow(t("Show what's on in the channel list"), settings.listShowProgramme, { update { it.copy(listShowProgramme = !it.listShowProgramme) } }, tag = "setting_list_programme")
        ToggleRow(t("Show programme descriptions"), settings.listShowDescription, { update { it.copy(listShowDescription = !it.listShowDescription) } }, tag = "setting_list_description")
        if (LocalFormFactor.current == FormFactor.TV) {
            ToggleRow(t("The channel's programmes beside the list"), settings.programmesBesideList, { update { it.copy(programmesBesideList = !it.programmesBesideList) } }, tag = "setting_programmes_beside_list", caption = t("Right goes to them: OK plays an aired one from the archive, the one on now, or sets a reminder for a later one."))
            // Discussion #131 (baloo2): with both off, the Channels action shows the list alone.
            ToggleRow(t("The channel's details beside the list"), settings.detailsBesideList, { update { it.copy(detailsBesideList = !it.detailsBesideList) } }, tag = "setting_details_beside_list", caption = t("What's on and next beside the list when its programmes aren't shown. With both off, only the channel list opens."))
        }
        ValueRow(
            t("Close the channel list and options after"),
            if (settings.panelTimeoutSec == 0) t("Never") else "${settings.panelTimeoutSec} s",
            "setting_panel_timeout",
        ) { update { it.copy(panelTimeoutSec = listOf(0, 10, 20, 30).after(it.panelTimeoutSec)) } }
        Heading(t("Search"))
        ToggleRow(t("Favorites first in search"), settings.searchFavoritesFirst, { update { it.copy(searchFavoritesFirst = !it.searchFavoritesFirst) } }, tag = "setting_search_favorites_first")
        ToggleRow(t("Remember recent searches"), settings.searchHistoryOn, {
            update { it.copy(searchHistoryOn = !it.searchHistoryOn, recentSearches = if (it.searchHistoryOn) emptyList() else it.recentSearches) }
        }, tag = "setting_search_history")
        ToggleRow(t("Movies and series in search"), settings.searchLibrary, { update { it.copy(searchLibrary = !it.searchLibrary) } }, tag = "setting_search_library")
        ToggleRow(
            t("Also search descriptions, cast and directors"), settings.searchDetails, { update { it.copy(searchDetails = !it.searchDetails) } }, tag = "setting_search_details",
            caption = t("Programme descriptions and series' cast, director and story. Films are found by name: providers don't list their cast. Slower on very big guides."),
        )
        ToggleRow(t("Remember watched programmes"), settings.programmeHistoryOn, {
            update { it.copy(programmeHistoryOn = !it.programmeHistoryOn, programmeHistory = if (it.programmeHistoryOn) emptyList() else it.programmeHistory) }
        }, tag = "setting_programme_history", caption = t("Search shows the programmes you watched lately; OK plays one again from catch-up when the channel has it."))
        Heading(t("Info bar"))
        ToggleRow(t("Show video and sound details"), settings.showStreamBadges, { update { it.copy(showStreamBadges = !it.showStreamBadges) } }, tag = "setting_stream_badges", caption = t("The resolution, frame rate and sound format beside the channel's name."))
        ToggleRow(t("Show playlist and group name in the info bar"), settings.showPlaylistAndGroup, { update { it.copy(showPlaylistAndGroup = !it.showPlaylistAndGroup) } }, tag = "setting_show_source")
        val seconds = settings.bannerTimeoutMs / 1000
        ValueRow(t("Info bar stays for"), "$seconds s", "setting_banner_timeout") { update { it.copy(bannerTimeoutMs = nextBanner(it.bannerTimeoutMs)) } }
        ToggleRow(t("Show clock"), settings.showClock, { update { it.copy(showClock = !it.showClock) } })
        Folded(t("Clock"), "setting_clock_group") {
            ValueRow(t("Clock size"), settings.clockSize.label, "setting_clock_size") { update { it.copy(clockSize = app.tiviate.data.ClockSize.entries.after(it.clockSize)) } }
            ToggleRow(t("Show the date"), settings.clockShowDate, { update { it.copy(clockShowDate = !it.clockShowDate) } }, tag = "setting_clock_date")
            ValueRow(t("Clock on the video"), settings.clockCorner.label, "setting_clock_corner") { update { it.copy(clockCorner = app.tiviate.data.ClockCorner.entries.after(it.clockCorner)) } }
        }
        // The Play build has its own single icon (TVphile's); the picker's choices are Tiviate's.
        if (!BuildConfig.PLAY) {
            // Discussion #83: set once, so folded away.
            Folded(t("App icon"), "setting_app_icon_group") { AppIconPicker() }
        }
    }
}

private fun nextBanner(ms: Int): Int = listOf(3_000, 4_000, 6_000, 8_000).let { list -> list[(list.indexOf(ms).coerceAtLeast(0) + 1) % list.size] }

@Composable
private fun OtherSection() {
    val graph = LocalGraph.current
    val scope = rememberCoroutineScope()
    val settings by graph.settings.settings.collectAsStateWithLifecycle(graph.settings.latest)
    var done by remember { mutableStateOf(false) }
    SectionColumn {
        BackupRows()
        Heading(t("Recent channels"))
        ValueRow(t("Channels to keep"), "${settings.recentCount}", "setting_recent_count") {
            scope.launch { graph.settings.update { it.copy(recentCount = listOf(20, 50, 100).after(it.recentCount)) } }
        }
        ValueRow(t("Add a channel after watching for"), "${settings.recentDelaySec} s", "setting_recent_delay") {
            scope.launch { graph.settings.update { it.copy(recentDelaySec = listOf(3, 5, 10, 30).after(it.recentDelaySec)) } }
        }
        NavRow(if (done) t("History cleared") else t("Clear history"), {
            settings.activePlaylistId?.let { pid -> scope.launch { graph.playlists.clearHistory(pid); done = true } }
        }, tag = "clear_history")
    }
}

@Composable
private fun AboutSection() {
    var reporting by remember { mutableStateOf(false) }
    SectionColumn {
        AboutHero()
        if (BuildConfig.SELF_UPDATE) {
            Heading(t("Updates"))
            UpdateRows()
        }
        Heading(t("Help and feedback"))
        val context = androidx.compose.ui.platform.LocalContext.current
        val scope = rememberCoroutineScope()
        var logNote by remember { mutableStateOf<String?>(null) }
        NavRow(
            t("Send logs"), { scope.launch { if (!app.tiviate.data.Logs.share(context)) logNote = t("No app on this device can receive the log.") } }, tag = "about_send_logs",
            caption = logNote ?: t("Shares Tiviate's recent log as a text file for a bug report. Links are cut down to their server name and logins are taken out."),
        )
        // Owner (4 Dec 2026): a report straight to the developer, also from a TV with no app to share to (GitHub #31).
        if (app.tiviate.data.Reports.available) {
            val graph = LocalGraph.current
            val settings by graph.settings.screenSettings.collectAsStateWithLifecycle(graph.settings.latest)
            NavRow(
                t("Send a report to the developer"), { reporting = true }, tag = "about_send_report",
                caption = t("Sends what Tiviate did lately (what played, errors), the Tiviate version and the device model to the developer. Logins and links are taken out."),
            )
            ToggleRow(
                t("Send crash and problem reports automatically"), settings.autoCrashReports,
                { scope.launch { graph.settings.update { it.copy(autoCrashReports = !it.autoCrashReports) } } }, tag = "setting_auto_crash_reports",
            )
        }
        // Google Play builds: no donation links in the app (Play's payments policy), and the privacy policy linked.
        if (!BuildConfig.PLAY) SupportRows() else PrivacyRow()
        Heading(t("Legal"))
        Column(Modifier.fillMaxWidth().reachableByRemote().background(Tokens.Surface, AboutPanel).padding(horizontal = 20.dp, vertical = 18.dp).testTag("about_legal"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            LegalText(t("Tiviate is a player only. It does not provide, host or store any channels, playlists or streams."))
            LegalText(t("You add your own subscription from your own provider, and you are responsible for having the right to watch it."))
            // Not in the Play build: naming another app there invites a trademark flag, and the lines above already say it.
            if (!BuildConfig.PLAY) LegalText(t("Tiviate is an independent project. It is not affiliated with TiviMate or any IPTV provider, and contains none of their code, images or text."))
            LegalText(t("No accounts, no ads and no tracking: your logins stay on this device."))
            Text(t("Licence: GNU GPL v3.0"), style = TextStyle(color = Tokens.Text, fontSize = Tokens.BodySize, fontWeight = FontWeight.Medium))
            LegalText(
                t("Open-source components: AndroidX Media3 (ExoPlayer), Jetpack Compose & Compose for TV, Room, WorkManager, ") +
                    t("DataStore, Paging (Apache-2.0); OkHttp & Okio, Moshi (Apache-2.0); Coil (Apache-2.0); XZ for Java (0BSD); Kotlin (Apache-2.0); ") +
                    t("Jellyfin FFmpeg decoder and FFmpeg (GPL-3.0)."),
            )
        }
    }
    // Outside the scrolling column, like the other sections' dialogs: inside it a phone's sheet had no height to fill.
    if (reporting) ReportDialog { reporting = false }
}

private val AboutPanel = RoundedCornerShape(24.dp)

/**
 * A panel with nothing to press (QR codes, the legal text) that the remote can still reach: Down moves onto it, so the
 * page scrolls to it; a ring shows it is there. Without it, focus stopped at the last button and the rest stayed hidden.
 */
@Composable
private fun Modifier.reachableByRemote(): Modifier {
    var focused by remember { mutableStateOf(false) }
    return onFocusChanged { focused = it.isFocused }
        .focusable()
        .then(if (focused) Modifier.border(Tokens.FocusBorder, Tokens.Cyan, AboutPanel) else Modifier)
}

@Composable
private fun LegalText(text: String) = Text(text, style = TextStyle(color = Tokens.TextSecondary, fontSize = 13.sp, lineHeight = 19.sp))

/** About's header (design A): the app with its version and what it is, then who made it. */
@Composable
private fun AboutHero() {
    Column(Modifier.fillMaxWidth().background(Tokens.Surface, AboutPanel).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            // The logo layer of the adaptive icon (as on the welcome screen); the Play build's resources give TVphile's.
            androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(app.tiviate.R.mipmap.ic_launcher_foreground), contentDescription = null, modifier = Modifier.size(84.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(app.tiviate.APP_NAME, style = TextStyle(color = Tokens.Text, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.5).sp))
                    Text(
                        BuildConfig.VERSION_NAME,
                        Modifier.background(Tokens.Cyan.copy(alpha = 0.16f).compositeOver(Tokens.Surface), Tokens.PillShape).padding(horizontal = 12.dp, vertical = 4.dp),
                        style = TextStyle(color = Tokens.Cyan, fontSize = 14.sp, fontWeight = FontWeight.Bold),
                    )
                }
                Text(t("A player for your own IPTV playlists. Tiviate doesn't provide any channels or content."), style = TextStyle(color = Tokens.TextSecondary, fontSize = 14.sp, lineHeight = 20.sp))
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Tokens.Background))
        // Who made it.
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(48.dp).background(Tokens.BrandGradient, CircleShape), contentAlignment = Alignment.Center) {
                Text("AK", style = TextStyle(color = Tokens.Text, fontSize = 16.sp, fontWeight = FontWeight.Bold))
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(tf("Made by %s", AUTHOR_NAME), style = TextStyle(color = Tokens.Text, fontSize = Tokens.BodySize, fontWeight = FontWeight.SemiBold))
                Text("github.com/$AUTHOR_GITHUB", style = TextStyle(color = Tokens.Cyan, fontSize = 14.sp, fontWeight = FontWeight.Medium))
                // Google Play builds update only through Play.
                Text(
                    if (BuildConfig.PLAY) tf("Source code: %s", PROJECT_URL) else tf("Source code and updates: %s", PROJECT_URL),
                    style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize),
                )
            }
        }
    }
}

/**
 * Support Tiviate: QR codes for the maker's PayPal page and UPI ID on TVs (Fire TV has no browser); on phones, buttons
 * that open PayPal and the phone's UPI app.
 */
@Composable
private fun SupportRows() {
    val context = androidx.compose.ui.platform.LocalContext.current
    fun open(uri: String) = runCatching {
        context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(uri)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    }
    Heading(t("Support Tiviate"))
    Caption(t("Tiviate is free. If you like it, you can support it with PayPal or UPI."))
    if (LocalFormFactor.current == FormFactor.TV) {
        Row(Modifier.fillMaxWidth().reachableByRemote().background(Tokens.Surface, AboutPanel).padding(20.dp), horizontalArrangement = Arrangement.spacedBy(40.dp)) {
            for ((label, uri, shown, tag) in listOf(
                listOf("PayPal", DONATE_URL, DONATE_URL.removePrefix("https://"), "support_paypal"),
                listOf("UPI", UPI_URI, UPI_ID, "support_upi"),
            )) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    app.tiviate.ui.components.QrImage(uri, 120.dp, Modifier.testTag(tag))
                    Text(label, style = TextStyle(color = Tokens.Text, fontSize = Tokens.BodySize, fontWeight = FontWeight.SemiBold))
                    Text(shown, style = TextStyle(color = Tokens.Cyan, fontSize = Tokens.CaptionSize, fontWeight = FontWeight.Medium))
                }
            }
        }
    } else {
        NavRow(t("Donate with PayPal"), { open(DONATE_URL) }, tag = "support_paypal_open", caption = DONATE_URL.removePrefix("https://"))
        NavRow(t("Pay with UPI"), { open(UPI_URI) }, tag = "support_upi_open", caption = "UPI: $UPI_ID")
    }
}

const val DONATE_URL = "https://paypal.me/amitoo7"
const val UPI_ID = "amitk2108@ptyes"
/** A UPI payment link any UPI app opens (or scans as a QR code): the amount is the payer's to choose. */
const val UPI_URI = "upi://pay?pa=$UPI_ID&pn=Amit%20Kumar&cu=INR"

/** The maker of Tiviate, shown in Settings → About (and in the README). */
const val AUTHOR_NAME = "Amit Kumar"
const val AUTHOR_GITHUB = "Amitk2108"
const val PROJECT_URL = "github.com/Amitk2108/tiviate"

/** Google Play wants the privacy policy reachable in the app: a QR code on TVs (Fire TV has no browser), a button on phones. */
@Composable
private fun PrivacyRow() {
    val context = androidx.compose.ui.platform.LocalContext.current
    if (LocalFormFactor.current == FormFactor.TV) {
        Row(Modifier.fillMaxWidth().reachableByRemote().background(Tokens.Surface, AboutPanel).padding(20.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            app.tiviate.ui.components.QrImage(PRIVACY_URL, 96.dp, Modifier.testTag("about_privacy"))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(t("Privacy policy"), style = TextStyle(color = Tokens.Text, fontSize = Tokens.BodySize, fontWeight = FontWeight.SemiBold))
                Text(PRIVACY_URL.removePrefix("https://"), style = TextStyle(color = Tokens.Cyan, fontSize = Tokens.CaptionSize, fontWeight = FontWeight.Medium))
            }
        }
    } else {
        NavRow(t("Privacy policy"), {
            runCatching {
                context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(PRIVACY_URL)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }, tag = "about_privacy_open", caption = PRIVACY_URL.removePrefix("https://"))
    }
}

const val PRIVACY_URL = "https://amitk2108.github.io/tiviate/tvphile/privacy.html"


@Composable
private fun UpdateRows() {
    val graph = LocalGraph.current
    val scope = rememberCoroutineScope()
    val settings by graph.settings.settings.collectAsStateWithLifecycle(graph.settings.latest)
    var checking by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    NavRow(if (checking) t("Updating…") else t("Check for updates"), {
            if (checking) return@NavRow
            checking = true
            result = null
            scope.launch {
                val latest = app.tiviate.data.update.UpdateChecker.latest(graph.http, settings.testBuilds)
                checking = false
                result = when {
                    latest == null -> t("Couldn't check for updates")
                    app.tiviate.data.update.UpdateChecker.isNewer(latest.version, BuildConfig.VERSION_NAME, settings.testBuilds) -> { app.tiviate.ui.components.UpdatePrompt.release = latest; null }
                    else -> t("You have the latest version")
                }
            }
        }, tag = "about_check_updates", caption = result)
    ToggleRow(t("Check for updates automatically"), settings.checkUpdates, { scope.launch { graph.settings.update { it.copy(checkUpdates = !it.checkUpdates) } } }, tag = "setting_check_updates")
    ToggleRow(t("Test builds"), settings.testBuilds, { scope.launch { graph.settings.update { it.copy(testBuilds = !it.testBuilds) } } }, tag = "setting_test_builds", caption = t("Early versions with the newest fixes, before the release. They can have new bugs; the next release replaces them."))
}

/**
 * Restores the backup at [uri] (its playlists' channels load first), then restarts the screens; [done] says whether it
 * worked. The guides and Movies & Series load afterwards in the background: waiting for a big guide kept the dialog up
 * for many minutes (GitHub #45).
 */
internal fun restoreBackup(graph: app.tiviate.AppGraph, activity: android.app.Activity, uri: android.net.Uri, done: (Boolean) -> Unit) {
    graph.appScope.launch {
        val ok = runCatching {
            val json = app.tiviate.data.backup.BackupFiles.read(activity, uri)
            restoreJson(graph, json)
        }.isSuccess
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
            done(ok)
            if (ok) activity.recreate()
        }
    }
}

/** A backup's data, settings and channels; then the guides and films in the background. */
internal suspend fun restoreJson(graph: app.tiviate.AppGraph, json: String) {
    graph.player.stop()
    app.tiviate.data.backup.Backup(graph.db, graph.settings, BuildConfig.VERSION_NAME).restore(json) { id -> graph.playlists.syncChannels(id) }
    graph.playlists.loadGuidesAndLibraries()
}

/** A backup file opened from a file manager: restore it, or not. */
@Composable
internal fun RestoreBackupDialog(uri: android.net.Uri, onClose: () -> Unit) {
    val graph = LocalGraph.current
    val activity = androidx.compose.ui.platform.LocalContext.current as? android.app.Activity
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusSoon(first) }
    // Back closes it, also while restoring (that goes on, and the screens restart when it's done): on a TV the dialog
    // had no way out (GitHub #45).
    androidx.activity.compose.BackHandler { onClose() }
    app.tiviate.ui.organise.DialogFrame(t("Restore this backup?"), "restore_backup_dialog", onDismiss = { onClose() }) {
        Caption(
            when {
                failed -> t("Couldn't read this backup")
                busy -> t("Restoring… loading your channels")
                else -> t("It replaces the playlists, favourites and settings on this TV.")
            },
        )
        if (!busy) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ActionButton(t("Restore"), {
                    val a = activity ?: return@ActionButton
                    busy = true
                    restoreBackup(graph, a, uri) { ok -> busy = false; if (ok) onClose() else failed = true }
                }, Modifier.focusRequester(first), primary = true, tag = "restore_backup_confirm")
                ActionButton(t("Cancel"), onClose, tag = "restore_backup_cancel")
            }
        }
    }
}

/** "Send a report to the developer": what happened, in the viewer's words, then Send. */
@Composable
private fun ReportDialog(onClose: () -> Unit) {
    val graph = LocalGraph.current
    val context = androidx.compose.ui.platform.LocalContext.current
    var note by remember { mutableStateOf("") }
    var contact by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var sent by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusSoon(first) }
    androidx.activity.compose.BackHandler { onClose() }
    app.tiviate.ui.organise.DialogFrame(t("Send a report to the developer"), "report_dialog", onDismiss = { onClose() }) {
        if (!sent) {
            TvTextField(t("What happened? (you can leave it empty)"), note, { note = it }, Modifier.fillMaxWidth().focusRequester(first), tag = "report_note", keyboardType = androidx.compose.ui.text.input.KeyboardType.Text)
            // The owner (7 Dec 2026): reports came in anonymous and couldn't be answered. Only if the viewer fills it in.
            TvTextField(t("How can I reach you? (optional: an email, or a Reddit or GitHub name)"), contact, { contact = it }, Modifier.fillMaxWidth(), tag = "report_contact", keyboardType = androidx.compose.ui.text.input.KeyboardType.Email)
        }
        Caption(status ?: t("Sends what Tiviate did lately (what played, errors), the Tiviate version and the device model to the developer. Logins and links are taken out."))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!sent) ActionButton(if (busy) t("Sending…") else t("Send"), {
                if (busy) return@ActionButton
                busy = true
                graph.appScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                    status = runCatching { app.tiviate.data.Reports.send(context, graph.http, "report", if (contact.isBlank()) note else listOf(note.trim(), "Contact: ${contact.trim()}").filter { it.isNotEmpty() }.joinToString("\n\n")) }.fold(
                        { n -> sent = true; tf("Sent, report number %d. Mention it when you write about the problem.", n) },
                        { e -> tf("Couldn't send the report: %s", e.message ?: "") },
                    )
                    busy = false
                }
            }, primary = true, tag = "report_send")
            ActionButton(if (sent) t("Close") else t("Cancel"), onClose, tag = "report_close")
        }
    }
}

@Composable
private fun BackupRows() {
    val graph = LocalGraph.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val activity = context as? android.app.Activity
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var backups by remember { mutableStateOf(emptyList<app.tiviate.data.backup.BackupFile>()) }
    var confirm by remember { mutableStateOf<android.net.Uri?>(null) }
    val backup = remember { app.tiviate.data.backup.Backup(graph.db, graph.settings, BuildConfig.VERSION_NAME) }
    LaunchedEffect(Unit) { backups = app.tiviate.data.backup.BackupFiles.list(context) }

    fun restore(uri: android.net.Uri) {
        busy = true
        status = t("Restoring… loading your channels")
        restoreBackup(graph, activity ?: return, uri) { ok -> busy = false; if (!ok) status = t("Couldn't read this backup") }
    }
    val pick = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) confirm = uri
    }
    val writePermission = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { }

    Heading(t("Backup"))
    Caption(t("Backups include your playlist logins — keep the file private."))
    // Design A: one panel of rows (back up, restore from a file, each saved backup, move), not a line of buttons.
    NavRow(t("Back up now"), {
            if (busy) return@NavRow
            if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q &&
                androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) { writePermission.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE); return@NavRow }
            scope.launch {
                // A save that fails says so, with the reason (it said "Couldn't read this backup", Reddit), and logs it.
                status = runCatching {
                    val where = app.tiviate.data.backup.BackupFiles.save(context, backup.toJson())
                    tf("Saved to %s", where) + if (where.startsWith("Android/data/")) " " +
                        t("This TV doesn't let apps save in Download, so it's in Tiviate's own folder, which goes if Tiviate is uninstalled: copy it elsewhere to keep it.") else ""
                }
                    .getOrElse { e ->
                        app.tiviate.data.EventLog.note("Backup", "save failed: $e")
                        tf("Couldn't save the backup: %s", e.message ?: e.javaClass.simpleName)
                    }
                backups = app.tiviate.data.backup.BackupFiles.list(context)
            }
        }, tag = "backup_now")
    val openPicker: () -> Unit = {
        // Report #158: Fire TV has no file picker.
        runCatching { pick.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }.onFailure { status = t("This device can't pick a file.") }
    }
    var browsing by remember { mutableStateOf(false) }
    val onTv = LocalFormFactor.current == FormFactor.TV
    // TVs: Tiviate's own folders, which the remote can use (Reddit, Sir-3842: Fire TV's picker showed the file but couldn't select it).
    NavRow(t("Restore a backup"), { if (onTv) browsing = true else openPicker() }, tag = "backup_pick", caption = t("Choose a file…"))
    if (browsing) app.tiviate.ui.welcome.BackupBrowserDialog({ browsing = false; confirm = it }, { browsing = false }) { browsing = false; openPicker() }
    backups.take(5).forEach { f ->
        NavRow(t("Restore") + ": " + f.name.substringAfter("-backup-").removeSuffix(".json"), { confirm = f.uri }, tag = "backup_restore_${f.name}")
    }
    // Moving to the renamed app on Google Play (owner, 8 Dec 2026): the whole backup handed straight to it.
    app.tiviate.data.backup.AppMove.newPackage?.let { pkg ->
        val name = app.tiviate.data.backup.AppMove.newName ?: pkg
        NavRow(tf("Move everything to %s", name), {
            if (busy) return@NavRow
            scope.launch {
                val sent = runCatching { app.tiviate.data.backup.AppMove.send(context, backup.toJson(), pkg) }.getOrDefault(false)
                if (!sent) status = tf("Install %s from Google Play, then try again.", name)
            }
        }, tag = "backup_move", caption = tf("Sends your playlists, favourites, channel changes, film progress and settings straight to %s. Recordings stay here.", name))
    }
    status?.let { Caption(it) }
    confirm?.let { uri ->
        Column(Modifier.fillMaxWidth().background(Tokens.Surface, RoundedCornerShape(24.dp)).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(t("Restore this backup?"), style = TextStyle(color = Tokens.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold))
            Caption(t("It replaces the playlists, favourites and settings on this TV."))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ActionButton(t("Restore"), { confirm = null; restore(uri) }, primary = true, tag = "backup_confirm")
                // One of the backups listed here (not a file picked elsewhere): it can be deleted too (Reddit).
                if (backups.any { it.uri == uri }) ActionButton(t("Delete"), {
                    confirm = null
                    scope.launch {
                        status = if (app.tiviate.data.backup.BackupFiles.delete(context, uri)) t("Backup deleted")
                            else t("Couldn't delete this backup. Delete it with a file manager.")
                        backups = app.tiviate.data.backup.BackupFiles.list(context)
                    }
                }, tag = "backup_delete", icon = androidx.compose.material.icons.Icons.Rounded.Delete)
                ActionButton(t("Cancel"), { confirm = null }, tag = "backup_cancel")
            }
        }
    }
}

package app.tiviate.player

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.text.TextRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import androidx.media3.ui.PlayerView
import app.tiviate.data.AppSettings
import app.tiviate.data.StereoUpmixMode
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import okhttp3.OkHttpClient

/**
 * Media3 ExoPlayer tuned for live IPTV on TV boxes: hardware decoding with fallback, fast start,
 * live speed pinned at 1.0×, automatic reconnect with backoff and a stall watchdog.
 * Must be used from the main thread.
 */
@OptIn(UnstableApi::class)
class Media3Engine(
    private val context: Context,
    private val http: OkHttpClient,
    private var settings: AppSettings,

    private val watchdog: StallWatchdog = StallWatchdog(),
) : PlaybackEngine {

    private data class Request(
        val url: String,
        val headers: Map<String, String>,
        val userAgent: String,
        val channelKey: String,
        val forcedMime: String? = null,
        /** The other format (.ts <-> .m3u8) was already tried for this channel. */
        val triedOtherFormat: Boolean = false,
        /** The channel's own link from the playlist (url may be the other format, after a fallback). */
        val originalUrl: String = url,
        /** The stream has played at least once: later errors reconnect to the same link, no format guessing. */
        val played: Boolean = false,
        /** Decided when it first plays: a film (fixed length), not live. A live list that later ends stays live. */
        val film: Boolean = false,
        /** An archive link was checked once its window was known (did the server ignore the archive query?). */
        val archiveChecked: Boolean = false,
        /** Resume point of a film, used for the first connection only. */
        val startAtMs: Long = 0,
        val drm: DrmSpec? = null,
        /** The stream type the playlist states (e.g. DASH for a link without ".mpd"). */
        val manifestMime: String? = null,
        /** Links still to try while nothing has played yet. */
        val alternatives: List<String> = emptyList(),
        val subtitle: ExternalSubtitle? = null,
    )

    /** Channels that only played in the other format: later tunes go straight to it (this run of the app). */
    private val workingUrl = HashMap<String, String>()

    private val main = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow(PlaybackState())
    override val state: StateFlow<PlaybackState> = _state

    private var request: Request? = null

    /** Sound against picture, µs (+ = sound later); read by the audio sink on the playback thread. */
    @Volatile private var audioOffsetUs: Long = settings.audioOffsetMs * 1_000L
    @Volatile private var rearSpeakerPercent = settings.rearSpeakerPercent
    private var surroundChecked = false
    private var subtitlesChecked = false
    /** The channel's tracks as last written to the log: each change once (a report shows what played). */
    private var tracksNoted: String? = null
    /** kaczi99's FHD RAW channels started, then stopped, and the reports couldn't say why: the decoders and sound path a channel
     *  used, and its first wait for data after it started, are written once per channel. */
    private val decodersNoted = mutableSetOf<String>()
    /** Video decoders that gave their pictures out of order (GitHub #170): the next one is used, for this run of the app. Before the player: buildPlayer() reads it. */
    private val avoidedDecoders: MutableSet<String> = java.util.Collections.synchronizedSet(mutableSetOf())
    @Volatile private var videoDecoderName: String? = null
    private var stillHereAtMs = 0L
    /** A Pluto TV session of this playback's own (see [withOwnPlutoSession]). */
    @Volatile private var plutoSid = java.util.UUID.randomUUID().toString()
    private val outOfOrder = OutOfOrderWatch()
    private var stallNoted = false
    private var droppedFrames = 0
    private var playingSinceMs = 0L
    /** Rewind live TV (Settings → Playback): the buffer on the device, and which link it holds (or couldn't). */
    private var liveBuffer: LiveBuffer? = null
    private var shieldFailedRequest: Request? = null
    private var shieldVodJob: kotlinx.coroutines.Job? = null
    private var shieldVodFile: java.io.File? = null
    private var shieldVodUrl: String? = null
    @Volatile private var shieldVodGeneration = 0L
    @Volatile private var shieldVodCall: okhttp3.Call? = null
    private var bufferedLink: String? = null
    private var bufferedLocal: String? = null
    private var unbufferable: String? = null
    /** The rewind buffer is taking a channel in (it holds a connection to the provider). */
    internal val rewindBufferAlive: Boolean get() = liveBuffer?.alive == true
    /** An HLS link that listed no sound: started again reading the stream itself instead of trusting its playlist. */
    private var hlsReadStream: String? = null
    private val bufferScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate)

    /** Reddit (Mi Box S): MPEG-TS streams don't state their frame rate, so "Match refresh rate" measures it. */
    private val frameRateMeter = FrameRateMeter()
    private val tunnelledRate = FrameCountRate()

    /** "Select surround audio track by default": once per channel, switch to a 5.1/7.1 track if there is one. */
    private fun preferSurround(tracks: Tracks) {
        val groups = tracks.groups
        if (groups.none { it.type == C.TRACK_TYPE_AUDIO }) return
        surroundChecked = true
        val current = tracks.selectedFormat(C.TRACK_TYPE_AUDIO)
        if ((current?.channelCount ?: 0) >= 6) return
        for (group in groups) {
            if (group.type != C.TRACK_TYPE_AUDIO) continue
            for (i in 0 until group.length) {
                val f = group.getTrackFormat(i)
                if (group.isTrackSupported(i) && f.channelCount >= 6 && (current?.language == null || f.language == current.language)) {
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                        .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, i)).build()
                    return
                }
            }
        }
    }

    /** English channels: once per channel, show an English (or unlabelled) subtitle track if the stream has one. */
    private fun englishChannelSubtitles(tracks: Tracks) {
        val audio = tracks.selectedFormat(C.TRACK_TYPE_AUDIO) ?: return
        // Closed captions are injected into every TS stream (see EXTRACTORS) and only shown when chosen:
        // while they are the only text tracks, the stream's own subtitles may still be on their way, so decide again.
        val texts = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
            .flatMap { g -> (0 until g.length).filter { g.isTrackSupported(it) && !isClosedCaptions(g.getTrackFormat(it)) }.map { g to it } }
        if (texts.isEmpty() && tracks.groups.any { it.type == C.TRACK_TYPE_TEXT }) return
        subtitlesChecked = true
        if (!autoSubtitles(audio.language, settings.englishSubtitles, settings.subtitlesForAll)) return
        val pick = pickSubtitle(texts.map { (g, i) -> g.getTrackFormat(i).language }) ?: return
        val (group, index) = texts[pick]
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index)).build()
    }

    /** Called when a stream ends; returning true means the caller takes over (no reconnect). */
    var onEnded: (() -> Boolean)? = null

    /** The stream failed for good; true = the caller takes over and calls [showIssue] if nothing else plays. */
    var onGiveUp: ((PlaybackIssue, String?) -> Boolean)? = null

    /** The caller is finding another link: the spinner stays although the player is idle. */
    private var handingOver = false

    /** The link the next (re)connection will use. */
    val currentUrl: String? get() = request?.url

    /** How many times a stream connection was (re)opened; lets tests prove the guide never re-tunes. */
    var startCount: Int = 0
        private set
    private var pausedAtMs: Long? = null
    private var boundView: PlayerView? = null

    private val retryRunnable = Runnable { startCurrent(keepPlace = true) }
    private val reconnector: Reconnector = Reconnector(
        watchdog,
        schedule = { delay, issue ->
            _state.update { it.copy(isBuffering = true, retrying = reconnector.attempt, notice = if (issue.longRetry) BUSY_NOTICE else null) }
            main.postDelayed(retryRunnable, delay)
        },
        giveUp = { issue, detail -> gaveUp(issue, detail) },
    )

    internal fun gaveUp(issue: PlaybackIssue, detail: String?) {
        handingOver = true // set before stop(): its idle event must not hide the spinner
        player.stop() // a stalled stream still holds the account's connection
        dropBuffer() // and so does the rewind buffer; "Try again" takes the channel in afresh
        when {
            onGiveUp?.invoke(issue, detail) != true -> showIssue(issue, detail)
            handingOver -> _state.update { it.copy(isBuffering = true, retrying = 0, notice = null) } // not answered at once: still looking
        }
    }

    /** The error card for [issue]. */
    fun showIssue(issue: PlaybackIssue, detail: String?) {
        handingOver = false
        _state.update {
            it.copy(isBuffering = false, isPlaying = false, issue = issue, issueDetail = detail, error = issue.title, notice = null, retrying = 0)
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            val p = player
            if (GalileoShield.enabled && request != null && bufferedLocal != null && liveBuffer?.alive != true) {
                shieldStop(liveBuffer?.shieldFailure ?: "Analyzer stopped")
            }
            if (GalileoShield.enabled && request != null && bufferedLocal == null && liveBuffer?.alive == true) {
                liveBuffer?.shieldStatus?.let { status -> if (_state.value.notice != status) _state.update { it.copy(notice = status, isBuffering = true) } }
            }
            if (request != null && pausedAtMs == null && (!GalileoShield.enabled || bufferedLocal != null)) {
                val buffering = p.playbackState == Player.STATE_BUFFERING
                // Logged: these restarts were silent, and a loop of them (report #234) left nothing to go on.
                if (reconnector.onSample(SystemClock.elapsedRealtime(), p.isPlaying, buffering, p.currentPosition)) {
                    val r = request
                    if (r != null && archiveSpan != null && !r.played && r.alternatives.isNotEmpty()) {
                        // GitHub #105 (iLook): archive-…m3u8 answered with a list that then never loaded, and only that link was
                        // tried again; timeshift_rel-… worked. An archive link that never started gives way to the next form.
                        main.removeCallbacks(retryRunnable)
                        reconnector.reset()
                        val next = r.alternatives.first()
                        app.tiviate.data.EventLog.note("Player", "${app.tiviate.data.Logs.archiveForm(r.url)} never started; next: ${app.tiviate.data.Logs.archiveForm(next)}")
                        _state.update { it.copy(retrying = 0, notice = null) }
                        request = r.copy(url = next, originalUrl = next, forcedMime = null, alternatives = r.alternatives.drop(1))
                        startCurrent()
                    } else {
                        app.tiviate.data.EventLog.note("Player", (if (buffering) "Stuck loading for ${settings.stuckRestartSec} s (retry ${reconnector.attempt}, ${p.totalBufferedDuration} ms buffered)" else "Picture stuck for 10 s (retry ${reconnector.attempt})") + "; " + decoderCounts(p))
                        if (buffering && p.totalBufferedDuration >= 5_000 && stuckWithData(p)) {
                            main.removeCallbacks(retryRunnable)
                            reconnector.reset()
                        }
                    }
                }
                // A portal channel: the box's "still here" every 2 minutes while it plays, as a MAG box does; some portals end
                // the stream after a few minutes without it.
                val playing = request?.url
                if (playing != null && p.isPlaying && playing.startsWith(app.tiviate.data.stalker.StalkerLinks.SCHEME + "://") &&
                    SystemClock.elapsedRealtime() - stillHereAtMs >= 120_000
                ) {
                    stillHereAtMs = SystemClock.elapsedRealtime()
                    Thread { runCatching { app.tiviate.data.stalker.StalkerLinks.stillHere(playing) } }.start()
                }
                // Tunnelled video shows frames the app can't check for a frozen picture; a software decoder in use has nothing to fall back to.
                val video = p.videoFormat
                if (video != null && !softwareVideo && !settings.preferSoftwareDecoder && !settings.useTunneling) {
                    val shown = p.videoDecoderCounters?.let { it.ensureUpdated(); it.renderedOutputBufferCount.toLong() }
                    if (shown != null && frozenPicture.onSample(SystemClock.elapsedRealtime(), p.isPlaying, shown, p.currentPosition)) {
                        softwareVideo = true
                        app.tiviate.data.EventLog.note("Player", "The picture stopped while the sound played (${video.sampleMimeType} ${video.width}×${video.height}): software video decoder from now on")
                        rebuildAndResume()
                    }
                }
                // Tunnelled frames never reach frameRateMeter: count them instead, for "Match refresh rate".
                if (video != null && settings.useTunneling && settings.matchRefreshRate && video.frameRate <= 0 && _state.value.frameRate == null) {
                    val shown = p.videoDecoderCounters?.let { it.ensureUpdated(); it.renderedOutputBufferCount.toLong() }
                    if (shown != null) tunnelledRate.onSample(SystemClock.elapsedRealtime(), p.isPlaying, shown)?.let { fps -> _state.update { it.copy(frameRate = fps) } }
                }
            }
            main.postDelayed(this, 1_000)
        }
    }

    /** The text subtitle lines as they change (null: none), for AI subtitles; set only while those are on. */
    @Volatile var onCueText: ((String?) -> Unit)? = null

    private val listener = object : Player.Listener {
        override fun onCues(cueGroup: androidx.media3.common.text.CueGroup) {
            val send = onCueText ?: return
            // Text only: subtitles sent as pictures (DVB) have no words to translate.
            send(cueGroup.cues.mapNotNull { it.text?.toString()?.trim()?.ifEmpty { null } }.joinToString("\n").ifEmpty { null })
        }

        override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
            noteArchiveSeekable(timeline)
            checkArchiveWindow(timeline)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            _state.update { it.copy(isBuffering = playbackState == Player.STATE_BUFFERING || handingOver) }
            if (playbackState == Player.STATE_BUFFERING && request?.played == true && pausedAtMs == null && !stallNoted) {
                stallNoted = true
                // Little buffered: the data came too slowly. Seconds buffered: the decoders or the sound clock held playback up.
                val shown = player.videoDecoderCounters?.let { it.ensureUpdated(); it.renderedOutputBufferCount }
                app.tiviate.data.EventLog.note(
                    "Player",
                    "Waiting for data ${(SystemClock.elapsedRealtime() - playingSinceMs) / 1000} s after it started: " +
                        "${player.totalBufferedDuration} ms buffered, ${shown ?: "?"} frames shown, $droppedFrames dropped",
                )
            }
            // Live TV never "ends": the provider closed the connection (or the HLS list ended), so reconnect
            // instead of leaving a frozen picture with no spinner.
            if (playbackState == Player.STATE_ENDED && request != null && pausedAtMs == null && onEnded?.invoke() != true) {
                reconnector.onIssue(PlaybackIssue.NO_CONNECTION, "Stream ended")
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) {
                reconnector.onPlaying()
                request?.let {
                    if (!it.played) {
                        // The settings that change what is heard, for a report on a silent channel (TOX3 reports).
                        val how = listOfNotNull(
                            if (settings.liveRewind) "rewind" else null, if (settings.useTunneling) "tunneling" else null,
                            if (settings.stereoUpmix) "stereo upmix enabled" else null,
                            if (settings.audioPassthrough) null else "passthrough off", if (settings.preferSoftwareAudio) "software audio" else null,
                            if (settings.matchRefreshRate) "refresh rate match" else null,
                        ).joinToString(", ")
                        app.tiviate.data.EventLog.note("Player", "Playing ${app.tiviate.data.Logs.archiveForm(it.url)}" + if (how.isEmpty()) "" else " ($how)")
                        playingSinceMs = SystemClock.elapsedRealtime()
                        val film = player.isCurrentMediaItemSeekable && !player.isCurrentMediaItemLive && player.duration != C.TIME_UNSET
                        request = it.copy(played = true, film = film)
                        if (it.url.startsWith(app.tiviate.data.stalker.StalkerLinks.SCHEME + "://")) app.tiviate.data.stalker.StalkerLinks.played(it.url)
                    }
                }
            }
            _state.update {
                it.copy(
                    isPlaying = isPlaying,
                    error = if (isPlaying) null else it.error,
                    issue = if (isPlaying) null else it.issue,
                    retrying = if (isPlaying) 0 else it.retrying,
                    notice = if (isPlaying) null else it.notice,
                )
            }
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            _state.update { it.copy(videoWidth = videoSize.width, videoHeight = videoSize.height) }
        }

        override fun onTracksChanged(tracks: Tracks) {
            // A track switch is asynchronous: the pickers redraw when the list they chose from finally changed.
            _state.update { it.copy(tracksVersion = it.tracksVersion + 1) }
            if (!audioChecked && restoreAudio()) Unit else if (settings.preferSurround && !surroundChecked) preferSurround(tracks)
            if (!subtitlesChecked && !restoreSubtitles()) englishChannelSubtitles(tracks)
            if (!tracks.isEmpty) describeTracks(tracks).takeIf { it != tracksNoted }?.let { tracksNoted = it; app.tiviate.data.EventLog.note("Player", "Tracks: $it") }
            // Raima (TOX3, reports #152 #153): HD channels played without sound, no audio track at all. Their HLS playlist names only
            // the video codec, and Media3's quick start believes it. Once per link: start again, reading the stream itself.
            val r = request
            if (r != null && hlsReadStream != r.url && player.currentMediaItem?.localConfiguration?.mimeType == androidx.media3.common.MimeTypes.APPLICATION_M3U8 &&
                tracks.groups.any { it.type == C.TRACK_TYPE_VIDEO } && tracks.groups.none { it.type == C.TRACK_TYPE_AUDIO }
            ) {
                hlsReadStream = r.url
                app.tiviate.data.EventLog.note("Player", "No sound track listed: reading the stream itself")
                main.post { startCurrent(keepPlace = true) }
                return
            }
            val video = tracks.selectedFormat(C.TRACK_TYPE_VIDEO)
            val audio = tracks.selectedFormat(C.TRACK_TYPE_AUDIO)
            _state.update {
                it.copy(
                    frameRate = video?.frameRate?.takeIf { f -> f > 0 } ?: it.frameRate, audioLabel = audio?.let(::audioBadge),
                    audioLanguages = tracks.formats(C.TRACK_TYPE_AUDIO).map { f -> f.language },
                    // Not the closed captions Tiviate offers on every MPEG-TS channel: those may well be empty.
                    subtitleLanguages = tracks.formats(C.TRACK_TYPE_TEXT).filterNot { f -> isClosedCaptions(f) && f.language == null }.map { f -> f.language },
                )
            }
        }

        override fun onPlayerError(error: PlaybackException) = handleError(error)
    }

    // Declared after the listener/runnables above: Kotlin initialises properties in order.
    // Before the player: buildPlayer() attaches it.
    private val analytics = object : androidx.media3.exoplayer.analytics.AnalyticsListener {
        override fun onVideoDecoderInitialized(
            eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long,
        ) {
            videoDecoderName = decoderName
            noteDecoder("video $decoderName")
        }

        override fun onAudioDecoderInitialized(
            eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long,
        ) = noteDecoder("audio $decoderName")

        override fun onAudioTrackInitialized(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, audioTrackConfig: AudioSink.AudioTrackConfig) {
            if (!androidx.media3.common.util.Util.isEncodingLinearPcm(audioTrackConfig.encoding)) {
                noteDecoder("sound sent undecoded (${undecodedName(audioTrackConfig.encoding)})" + if (audioTrackConfig.offload) ", offload" else "")
            }
        }

        override fun onDroppedVideoFrames(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
            this@Media3Engine.droppedFrames += droppedFrames
        }
    }

    private fun noteDecoder(what: String) {
        if (decodersNoted.add(what)) app.tiviate.data.EventLog.note("Player", "Decoder: $what")
    }

    var player: ExoPlayer = buildPlayer(settings)
        private set

    init {
        watchdog.bufferingLimitMs = settings.stuckRestartSec * 1_000L
        applyPreferences(settings)
        main.post(tick)
    }

    /**
     * "For all channels" choices: the preferred audio language, and subtitles on (with a language)
     * or off. Per-channel picks are overrides that a channel change clears again.
     * [textDefaultChanged]: this call follows a change of the "for all channels" subtitle choice, which may overrule a channel's own pick.
     */
    private fun applyPreferences(s: AppSettings, keepOverrides: Boolean = false, textDefaultChanged: Boolean = false) {
        val builder = player.trackSelectionParameters.buildUpon()
            .apply { if (!keepOverrides) clearOverrides() }
            .setPreferredAudioLanguages(*listOfNotNull(s.preferredAudioLanguage).toTypedArray())
            .setPreferredTextLanguages(*listOfNotNull(s.preferredTextLanguage.takeIf { s.subtitlesForAll }).toTypedArray())
            .setSelectUndeterminedTextLanguage(s.subtitlesForAll)
            // Highest quality by default; "automatic" lets the stream drop to a lower one on a slow connection.
            .setForceHighestSupportedBitrate(s.highestQuality)
        // A channel's own subtitle choice (on or off) is in force while it plays: changing an unrelated
        // preference (audio language, quality) must not turn it back off or on.
        val ownPick = keepOverrides && !textDefaultChanged && request?.channelKey?.let { textPicks.containsKey(it) } == true
        if (!ownPick) {
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !s.subtitlesForAll)
            // The new default overrules the old pick; a stale override or remembered pick would win it back.
            if (textDefaultChanged) {
                builder.clearOverridesOfType(C.TRACK_TYPE_TEXT)
                // The "all channels" choice overrules every channel's remembered pick, not just the one playing.
                textPicks.clear()
            }
        }
        player.trackSelectionParameters = builder.build()
    }

    // Hardware tunneling bypasses PCM processing. Preserve the user's preference for later.
    private val AppSettings.useTunneling get() = tunneling && !videoTextureView && !stereoUpmix

    private fun buildPlayer(s: AppSettings): ExoPlayer {
        val renderers = object : DefaultRenderersFactory(context) {
            // Audio sync: the picture follows the audio clock, so shifting the reported clock shifts sound against picture.
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean): AudioSink? {
                // Without a Context the sink defaults to PCM only, forcing Dolby/DTS decoding.
                @Suppress("DEPRECATION")
                val builder = if (s.audioPassthrough) DefaultAudioSink.Builder(context) else DefaultAudioSink.Builder()
                val processors = mutableListOf<androidx.media3.common.audio.AudioProcessor>()
                if (s.stereoUpmix) {
                    val fullStereo = s.stereoUpmixMode == StereoUpmixMode.FULL_STEREO
                    processors += StereoUpmix(fullStereo, { rearSpeakerPercent }) { rate -> supportsPcm51(context, rate) }
                }
                // Live subtitles (a test, off by default): a copy of the sound for the speech-to-text; nothing changes otherwise.
                if (s.aiLiveSubtitles) processors += androidx.media3.exoplayer.audio.TeeAudioProcessor(app.tiviate.data.ai.LiveCaptions)
                if (processors.isNotEmpty()) builder.setAudioProcessors(processors.toTypedArray())
                val sink = builder.setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioOutputPlaybackParameters(enableAudioOutputPlaybackParams)
                    .build()
                return object : ForwardingAudioSink(sink) {
                    override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
                        return shiftAudioClock(super.getCurrentPositionUs(sourceEnded), audioOffsetUs)
                    }
                }
            }

            // GitHub #172: DVB subtitles (pictures, in MPEG-TS) reach the text renderer undecoded, and nothing was drawn.
            // Legacy decoding hands them to Media3's own DVB decoder; other subtitles take the same path as before.
            // Found by rodvieirasilva (PR #136).
            override fun buildTextRenderers(
                context: Context, output: androidx.media3.exoplayer.text.TextOutput, outputLooper: android.os.Looper,
                extensionRendererMode: Int, out: java.util.ArrayList<androidx.media3.exoplayer.Renderer>,
            ) {
                out.add(androidx.media3.exoplayer.text.TextRenderer(output, outputLooper).apply { experimentalSetLegacyDecodingEnabled(true) })
            }
        }
            .setEnableDecoderFallback(true)
            // FFmpeg audio only when the device has no decoder for the track (AC3/DTS on many TV chips).
            .setExtensionRendererMode(if (s.preferSoftwareAudio || softwareAudio) DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER else DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
        val softwareFirst = s.preferSoftwareDecoder || softwareVideo
        if (softwareFirst || avoidedDecoders.isNotEmpty()) renderers.setMediaCodecSelector { mimeType, secure, tunneling ->
            val all = MediaCodecUtil.getDecoderInfos(mimeType, secure, tunneling)
            val ordered = if (softwareFirst) all.sortedBy { it.hardwareAccelerated } else all
            ordered.filterNot { it.name in avoidedDecoders }.ifEmpty { ordered }
        }

        val preset = s.bufferPreset
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(preset.minMs, preset.maxMs, preset.startMs, preset.restartMs)
            // At most a quarter of the heap, and that limit wins over time: a film downloads faster than it plays, and the
            // time-first buffer (~144 MB) filled a Fire TV's 384 MB heap while a film played (reports 280, 291). Playback
            // starts once the limit is reached, so nothing waits for time that no longer fits.
            .setTargetBufferBytes(bufferLimitBytes(Runtime.getRuntime().maxMemory()))
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()
        val trackSelector = DefaultTrackSelector(context).apply {
            setParameters(buildUponParameters().setTunnelingEnabled(s.useTunneling)) // tunnelling needs a SurfaceView
        }
        return ExoPlayer.Builder(context, renderers)
            .setLoadControl(loadControl)
            .setTrackSelector(trackSelector)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
                /* handleAudioFocus = */ true,
            )
            .setWakeMode(C.WAKE_MODE_NETWORK)
            // Report #237 (Vontar X3): the video's decoder let go of the screen slower than Media3's 2 s, which ended
            // playback ("Detaching surface timed out") as the picture moved between the guide's preview and fullscreen.
            .setDetachSurfaceTimeoutMs(8_000)
            .build()
            .apply {
                videoChangeFrameRateStrategy = frameRateStrategy(s)
                // shortcut: tunnelled playback reports no frames here, so a TS stream's rate stays unknown with tunnelling on.
                setVideoFrameMetadataListener { presentationTimeUs, _, format, _ ->
                    if (outOfOrder.onFrame(presentationTimeUs)) main.post { decoderOutOfOrder() }
                    if (format.frameRate <= 0) frameRateMeter.onFrame(presentationTimeUs)?.let { fps ->
                        if (_state.value.frameRate != fps) _state.update { s -> s.copy(frameRate = fps) }
                    }
                }
                playWhenReady = true
                addListener(listener)
                addAnalyticsListener(analytics)
            }
    }

    /**
     * The video asks the screen for its frame rate only with "Match refresh rate" on. Asked by default, Android 14 TVs
     * with QMS (Google TV Streamer) switched the refresh rate on every channel and the picture froze while the sound
     * went on (Reddit: two Streamer viewers, and "A14 QMS: audio plays, video does not").
     */
    private fun frameRateStrategy(s: AppSettings) =
        if (s.matchRefreshRate) C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS else C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF

    /** Rebuilds the player when buffer/decoder/tunneling settings change, resuming the current channel. */
    fun reconfigure(newSettings: AppSettings) {
        val needsRebuild = newSettings.bufferPreset != settings.bufferPreset ||
            newSettings.preferSoftwareDecoder != settings.preferSoftwareDecoder ||
            newSettings.preferSoftwareAudio != settings.preferSoftwareAudio ||
            newSettings.audioPassthrough != settings.audioPassthrough ||
            newSettings.stereoUpmixMode != settings.stereoUpmixMode ||
            newSettings.tunneling != settings.tunneling ||
            newSettings.videoTextureView != settings.videoTextureView ||
            // The subtitle clock is chosen when the media source is built: rebuild to apply it now.
            newSettings.syncDvbSubtitles != settings.syncDvbSubtitles ||
            newSettings.aiLiveSubtitles != settings.aiLiveSubtitles
        val prefsChanged = newSettings.preferredAudioLanguage != settings.preferredAudioLanguage ||
            newSettings.subtitlesForAll != settings.subtitlesForAll ||
            newSettings.preferredTextLanguage != settings.preferredTextLanguage ||
            newSettings.highestQuality != settings.highestQuality
        val subtitlesForAllChanged = newSettings.subtitlesForAll != settings.subtitlesForAll
        audioOffsetUs = newSettings.audioOffsetMs * 1_000L
        watchdog.bufferingLimitMs = newSettings.stuckRestartSec * 1_000L
        rearSpeakerPercent = newSettings.rearSpeakerPercent
        settings = newSettings
        player.videoChangeFrameRateStrategy = frameRateStrategy(newSettings)
        if (!needsRebuild) {
            // Keeps this channel's own picks: a subtitle chosen "for all channels" reset its sound track to the first (GitHub #137).
            if (prefsChanged) applyPreferences(newSettings, keepOverrides = true, textDefaultChanged = subtitlesForAllChanged)
            return
        }
        player.removeListener(listener)
        player.release()
        player = buildPlayer(newSettings)
        applyPreferences(newSettings)
        boundView?.player = player
        // A new player starts with no tracks listed: put the channel's own audio/subtitle picks back as they arrive.
        audioChecked = false
        surroundChecked = false
        subtitlesChecked = false
        tracksNoted = null
        if (request != null) startCurrent(keepPlace = true)
    }

    override fun play(
        url: String, headers: Map<String, String>, userAgent: String, channelKey: String, startAtMs: Long, drm: DrmSpec?, manifestMime: String?,
        alternatives: List<String>, subtitle: ExternalSubtitle?, quick: Boolean,
    ) {
        main.removeCallbacks(retryRunnable)
        if (GalileoShield.enabled) {
            shieldFailedRequest = null
            player.stop()
            player.clearMediaItems()
            dropBuffer()
            clearShieldVod()
        }
        plutoSid = java.util.UUID.randomUUID().toString()
        request = Request(
            workingUrl[channelKey]?.takeIf { StreamFallback.otherFormat(it) == url } ?: url, headers, userAgent, channelKey,
            originalUrl = url, startAtMs = startAtMs, drm = drm, manifestMime = manifestMime, alternatives = alternatives, subtitle = subtitle,
        )
        reconnector.reset()
        reconnector.quick = quick
        pausedAtMs = null
        rewound = false
        archiveOffsetMs = 0
        archiveUnseekable = false
        archiveGrowing = false
        main.removeCallbacks(reopenRunnable)
        reopenAt = null
        if (soundOff) {
            soundOff = false
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false).build()
        }
        applyPreferences(settings) // a new channel starts from the "for all channels" choices
        surroundChecked = false
        audioChecked = false
        subtitlesChecked = false
        tracksNoted = null
        decodersNoted.clear()
        stallNoted = false
        droppedFrames = 0
        frameRateMeter.reset()
        tunnelledRate.reset()
        if (player.playbackParameters.speed != 1f) player.setPlaybackSpeed(1f) // a film's speed never carries over
        _state.value = PlaybackState(channelKey = channelKey, isBuffering = true)
        startCurrent()
    }

    /** A film keeps its place when reconnecting or resuming after a long pause. */
    private fun isFilm(): Boolean = request?.film == true || archiveSpan != null

    private fun startCurrent(keepPlace: Boolean = false) {
        val r = request ?: return
        if (GalileoShield.enabled && r.channelKey.startsWith(VOD_KEY)) {
            startShieldVod(r)
            return
        }
        if (GalileoShield.enabled && !shieldEligible(r)) {
            shieldStop("Unsupported source in Galileo Shield")
            return
        }
        // An archive that can't seek would start over (Media3 plays such a stream from its start): it reopens at its place.
        if (keepPlace && archiveUnseekable && player.playbackState != Player.STATE_ENDED) {
            archiveLinkAt(r, archiveOffsetMs + player.currentPosition)?.let { request = it; return startCurrent() }
        }
        handingOver = false
        // A film reconnecting mid-way carries on where it was (at its end it starts again, as before).
        val place = if (keepPlace && isFilm() && player.playbackState != Player.STATE_ENDED) player.currentPosition
            else r.startAtMs.takeIf { it > 0 && !r.played }
                // An archive starts at the programme's start: some servers hand it as a list the player reads as live, whose
                // default place is its live end, "now" (GitHub #16, EDEM). 1 ms, not 0: Media3 reads a start of 0 as "no start given".
                ?: 1L.takeIf { archiveSpan != null }
        // (A reconnecting archive stays where it was too: starting over would replay what was seen.)
        startCount++
        main.removeCallbacks(retryRunnable)
        reconnector.onStarted()
        frozenPicture.reset()
        outOfOrder.reset()
        // A player-side client: same pool as the app's, plus the catch-up end tag (see SealCatchupInterceptor).
        val network = OkHttpDataSource.Factory(http.newBuilder().addInterceptor(SealCatchupInterceptor()).addInterceptor(ManifestTokenInterceptor()).build())
            .setUserAgent(r.userAgent)
            .setDefaultRequestProperties(r.headers)
        // Links go over the network; recordings (file://) and picked files (content://) are read locally.
        // Stalker portal channels are stored as stalker:// links: each connect (and reconnect) asks the portal for a fresh one.
        val dataSource = androidx.media3.datasource.ResolvingDataSource.Factory(androidx.media3.datasource.DefaultDataSource.Factory(context, network)) { spec ->
            if (GalileoShield.enabled) {
                val root = bufferedLocal?.let { android.net.Uri.parse(it).path }?.let { java.io.File(it).parentFile }?.canonicalFile
                val candidate = spec.uri.path?.let { java.io.File(it).canonicalFile }
                if (spec.uri.scheme != "file" || root == null || candidate == null || candidate.parentFile != root || (candidate.name != "live.m3u8" && !candidate.name.matches(Regex("seg_[0-9]+[.]ts")))) throw java.io.IOException("Shield rejected unapproved URI")
            }
            val proxied = UdpProxy.rewrite(spec.uri.toString(), settings.udpProxy)
            if (proxied != spec.uri.toString()) spec.withUri(android.net.Uri.parse(proxied))
            else if (spec.uri.scheme != app.tiviate.data.stalker.StalkerLinks.SCHEME) {
                val own = withOwnPlutoSession(spec.uri.toString(), plutoSid)
                if (own == spec.uri.toString()) spec else spec.withUri(android.net.Uri.parse(own))
            }
            else spec.withUri(android.net.Uri.parse(app.tiviate.data.stalker.StalkerLinks.resolve(spec.uri.toString()) ?: throw java.io.IOException("The portal gave no link for this channel")))
                .withAdditionalHeaders(app.tiviate.data.stalker.StalkerLinks.headers(spec.uri.toString()))
        }
        // Rewind live TV: an ordinary live link plays from the buffer once it has a few seconds (else as usual).
        val local = if (GalileoShield.enabled || bufferable(r)) bufferedLocal?.takeIf { bufferedLink == r.url && liveBuffer?.alive == true } ?: run {
            if (GalileoShield.enabled && bufferedLink == r.url && liveBuffer?.alive == true) return
            startBuffer(r); return
        } else null
        if (GalileoShield.enabled && local == null) { shieldStop("Unanalyzed source"); return }
        // What plays now isn't buffered (an archive, a film, DRM): the buffer of the channel before it lets go of its connection.
        if (local == null) dropBuffer()
        val item = MediaItem.Builder()
            .setUri(local ?: r.url)
            .setMimeType(if (local != null) androidx.media3.common.MimeTypes.APPLICATION_M3U8 else r.forcedMime ?: r.manifestMime ?: StreamType.mimeFromUrl(r.url))
            .setLiveConfiguration(MediaItem.LiveConfiguration.Builder().setMinPlaybackSpeed(1f).setMaxPlaybackSpeed(1f).build())
            .apply {
                r.subtitle?.let { s ->
                    val mime = if (s.path.endsWith(".vtt", ignoreCase = true)) androidx.media3.common.MimeTypes.TEXT_VTT else androidx.media3.common.MimeTypes.APPLICATION_SUBRIP
                    setSubtitleConfigurations(
                        listOf(
                            MediaItem.SubtitleConfiguration.Builder(android.net.Uri.fromFile(java.io.File(s.path)))
                                .setMimeType(mime).setLanguage(s.language).setLabel(s.label).setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build(),
                        ),
                    )
                }
            }
            .build()
        val live = archiveSpan == null && !r.channelKey.startsWith(VOD_KEY) && StreamType.lengthIsMadeUp(r.url)
        // Beta setting (Settings → Playback): off keeps main's extractors exactly; on adds the subtitle clock guard (SubtitleClock.kt).
        val syncSubtitleClock = settings.syncDvbSubtitles
        val factory = DefaultMediaSourceFactory(if (live) androidx.media3.datasource.DataSource.Factory { LengthUnknown(dataSource.createDataSource()) } else dataSource, FlvFixingExtractors(if (syncSubtitleClock) GUARDED_EXTRACTORS else EXTRACTORS))
        r.drm?.let { spec -> val manager = DrmSupport.sessionManager(spec, network); factory.setDrmSessionManagerProvider { manager } }
        // A kind of link this build has no player part for (rtsp://, Smooth Streaming): the error card, not a crash (report #132).
        val isHls = item.localConfiguration?.mimeType == androidx.media3.common.MimeTypes.APPLICATION_M3U8
        val source = try {
            if (hlsReadStream == r.url && r.drm == null && isHls) {
                // Second try without trusting the playlist's CODECS; the subtitle clock guard when the setting is on.
                androidx.media3.exoplayer.hls.HlsMediaSource.Factory(dataSource).setAllowChunklessPreparation(false)
                    .setExtractorFactory(if (syncSubtitleClock) SubtitleClockHlsExtractorFactory(ignorePlaylistCodecs = true) else HlsIgnoringPlaylistCodecs)
                    .createMediaSource(item)
            } else if (syncSubtitleClock && isHls && r.drm == null) {
                // HLS segments get the subtitle clock guard (see SubtitleClock.kt); DRM keeps the default path.
                androidx.media3.exoplayer.hls.HlsMediaSource.Factory(dataSource)
                    .setExtractorFactory(SubtitleClockHlsExtractorFactory()).createMediaSource(item)
            } else factory.createMediaSource(item)
        } catch (e: IllegalStateException) {
            val kind = android.net.Uri.parse(r.url).scheme ?: "?"
            app.tiviate.data.EventLog.problem("Player", "No player for $kind links: ${e.cause?.message ?: e.message}")
            showIssue(PlaybackIssue.UNSUPPORTED_FORMAT, "$kind://")
            return
        }
        if (place != null) player.setMediaSource(source, place) else player.setMediaSource(source, /* resetPosition = */ true)
        player.prepare()
        if (pausedAtMs == null) player.play() else player.pause()
    }

    /** Live (not a film or an archive), a web link with no DRM or DASH, and not already found unbufferable. */
    private fun bufferable(r: Request): Boolean = settings.liveRewind && !isFilm() && r.drm == null && unbufferable != r.url &&
        r.manifestMime != androidx.media3.common.MimeTypes.APPLICATION_MPD && (r.url.startsWith("http://") || r.url.startsWith("https://")) &&
        !r.url.substringBefore('?').endsWith(".mpd") && UdpProxy.rewrite(r.url, settings.udpProxy) == r.url

    /** The rewind buffer stops downloading and forgets what it kept: one-connection accounts need the connection back. */
    private fun dropBuffer() {
        if (bufferedLink == null && liveBuffer?.alive != true) return
        liveBuffer?.clear()
        bufferedLink = null
        bufferedLocal = null
    }

    private fun shieldEligible(r: Request): Boolean = !isFilm() && !r.channelKey.startsWith(VOD_KEY) &&
        r.drm == null && r.manifestMime != MimeTypes.APPLICATION_MPD &&
        (r.url.startsWith("http://") || r.url.startsWith("https://")) &&
        !r.url.substringBefore('?').endsWith(".mpd", ignoreCase = true) &&
        UdpProxy.rewrite(r.url, settings.udpProxy) == r.url

    private fun clearShieldVod() {
        shieldVodGeneration++
        shieldVodJob?.cancel()
        shieldVodCall?.cancel()
        shieldVodCall = null
        shieldVodJob = null
        shieldVodFile?.delete()
        shieldVodFile = null
        shieldVodUrl = null
    }

    private fun startShieldVod(r: Request) {
        if (r.drm != null || shieldVodExtension(r.url) == null ||
            !(r.url.startsWith("https://") || r.url.startsWith("http://"))) {
            shieldStop("Unsupported protected VOD container")
            return
        }
        if (shieldVodJob?.isActive == true && shieldVodUrl == r.url) return
        val existing = shieldVodFile
        if (existing != null && shieldVodUrl == r.url && existing.isFile) {
            val position = player.currentPosition.coerceAtLeast(r.startAtMs)
            player.setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(existing)), position)
            player.prepare()
            if (pausedAtMs == null) player.play()
            return
        }
        player.stop()
        player.clearMediaItems()
        dropBuffer()
        clearShieldVod()
        shieldVodUrl = r.url
        val generation = shieldVodGeneration
        _state.update { it.copy(isBuffering = true, notice = "Galileo Shield: preparing model") }
        shieldVodJob = bufferScope.launch {
            var approved: java.io.File? = null
            try {
                approved = GalileoVod.prepare(context, http, r.url, r.userAgent, r.headers, onCall = { call ->
                    shieldVodCall = call
                    if (generation != shieldVodGeneration) call.cancel()
                }, status = { status ->
                    if (generation == shieldVodGeneration) _state.update { it.copy(notice = status, isBuffering = true) }
                })
                if (generation != shieldVodGeneration || request?.url != r.url) return@launch
                shieldVodFile = approved
                approved = null
                val local = shieldVodFile ?: throw java.io.IOException("Approved video missing")
                player.setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(local)), r.startAtMs.coerceAtLeast(0))
                player.prepare()
                if (pausedAtMs == null) player.play()
            } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
            catch (err: Exception) {
                if (generation == shieldVodGeneration) {
                    app.tiviate.data.EventLog.problem("Shield", "VOD: ${err.javaClass.simpleName}/${err.cause?.javaClass?.simpleName.orEmpty()}")
                    shieldStop(if (err is java.io.IOException && (err is ShieldTransportException || err is java.net.SocketTimeoutException || err is java.net.UnknownHostException || err is java.net.ConnectException || err is javax.net.ssl.SSLException)) protectedNetworkReason(err) else "VOD blocked or analysis unavailable")
                }
            } finally { approved?.delete() }
        }
    }

    private fun shieldStop(reason: String) {
        shieldFailedRequest = request ?: shieldFailedRequest
        request = null
        app.tiviate.data.EventLog.problem("Shield", reason)
        main.removeCallbacks(retryRunnable)
        player.stop()
        player.clearMediaItems()
        dropBuffer()
        clearShieldVod()
        showIssue(if (reason.contains("timed out") || reason.contains("unreachable") || reason.contains("DNS")) PlaybackIssue.NO_CONNECTION else PlaybackIssue.UNSUPPORTED_FORMAT, "Galileo Shield: $reason")
    }

    private fun startBuffer(r: Request) {
        val window = if (GalileoShield.enabled) GalileoShield.WINDOW_MS else settings.liveRewindMinutes * 60_000L
        val buffer = if (GalileoShield.enabled) {
            player.stop()
            player.clearMediaItems()
            liveBuffer?.clear()
            LiveBuffer(java.io.File(context.cacheDir, "shield-" + java.util.UUID.randomUUID()), http, window, context.applicationContext).also { liveBuffer = it }
        } else liveBuffer?.takeIf { it.windowMs == window } ?: LiveBuffer(java.io.File(context.cacheDir, "live"), http, window).also { liveBuffer?.clear(); liveBuffer = it }
        bufferedLink = r.url
        bufferedLocal = null
        if (GalileoShield.enabled) _state.update { it.copy(isBuffering = true, notice = "Galileo Shield: preparing model") }
        bufferScope.launch {
            val local = buffer.start(r.url, r.userAgent, r.headers)
            if (request?.url != r.url || liveBuffer !== buffer) return@launch // another channel meanwhile
            if (GalileoShield.enabled && (local == null || !buffer.alive)) { shieldStop(buffer.shieldFailure ?: "Protected stream did not become ready"); return@launch }
            if (local == null) unbufferable = r.url else bufferedLocal = local
            startCurrent()
        }
    }

    /** The box's own sound decoder failed: FFmpeg's from now on, for this run of the app (GitHub #88). */
    private var softwareAudio = false

    /** The box's own video decoder froze the picture: the software one from now on, for this run of the app (report #240). */
    private var softwareVideo = false
    private val frozenPicture = FrozenPictureWatch()

    /** The video decoder gave its pictures out of order: the device's next decoder (its other hardware one, then software). */
    private fun decoderOutOfOrder() {
        val name = videoDecoderName ?: return
        if (settings.useTunneling || !avoidedDecoders.add(name)) return
        app.tiviate.data.EventLog.note("Player", "The video decoder $name gave its pictures out of order (the picture stuttered): the next decoder from now on")
        rebuildAndResume()
    }

    /** For the log: how much each decoder took in and gave out, which shows which one a stall is in (report 318). */
    private fun decoderCounts(p: ExoPlayer): String {
        fun of(name: String, c: androidx.media3.exoplayer.DecoderCounters?) =
            c?.let { it.ensureUpdated(); "$name ${it.queuedInputBufferCount} in, ${it.renderedOutputBufferCount} out" } ?: "$name no decoder"
        return of("picture", p.videoDecoderCounters) + ", " + of("sound", p.audioDecoderCounters)
    }

    /**
     * Report 318 (Galaxy S25 Ultra, FHD channels with Dolby sound): "Stuck loading" with 13 s of the stream downloaded, so
     * it isn't the network: a decoder isn't taking the data. The one stuck gives way to the software one, for this run of
     * the app, as after a frozen picture or a failed sound decoder. False when nothing is left to try.
     */
    private fun stuckWithData(p: ExoPlayer): Boolean {
        val video = p.videoDecoderCounters?.also { it.ensureUpdated() }
        val pictureStuck = p.videoFormat != null && (video == null || video.renderedOutputBufferCount <= 1)
        // The picture waits for the sound's clock: one stuck in the device's Dolby decoder stops both, and kaczi99 found
        // "Prefer software video decoder" didn't help. Sound the device decodes itself, other than AAC, goes first.
        val ownSound = !softwareAudio && !settings.preferSoftwareAudio && p.audioFormat?.sampleMimeType in DEVICE_DECODED_SOUND
        when {
            ownSound -> {
                softwareAudio = true
                app.tiviate.data.EventLog.note("Player", "Stuck with the stream downloaded: Tiviate's own sound decoder (${p.audioFormat?.sampleMimeType}) from now on")
            }
            pictureStuck && !softwareVideo && !settings.preferSoftwareDecoder && !settings.useTunneling -> {
                softwareVideo = true
                app.tiviate.data.EventLog.note("Player", "Stuck with the stream downloaded and no pictures out: software video decoder from now on")
            }
            !softwareAudio && !settings.preferSoftwareAudio && p.audioFormat != null -> {
                softwareAudio = true
                app.tiviate.data.EventLog.note("Player", "Stuck with the stream downloaded: Tiviate's own sound decoder (${p.audioFormat?.sampleMimeType}) from now on")
            }
            else -> return false
        }
        rebuildAndResume()
        return true
    }

    /** A new player with the decoders chosen now, carrying on where the stream was. */
    private fun rebuildAndResume() {
        player.removeListener(listener)
        player.release()
        player = buildPlayer(settings)
        applyPreferences(settings)
        boundView?.player = player
        audioChecked = false
        surroundChecked = false
        subtitlesChecked = false
        tracksNoted = null
        startCurrent(keepPlace = true)
    }

    private fun handleError(error: PlaybackException) {
        val r = request ?: return
        // A portal's link refused before it played (report 305: create_link's answered 404 every time): the channel's own
        // link, or back to create_link's, once each.
        val refused = httpStatus(error)
        if (!r.played && refused != null && refused in 400..599 && r.url.startsWith(app.tiviate.data.stalker.StalkerLinks.SCHEME + "://") &&
            app.tiviate.data.stalker.StalkerLinks.failed(r.url)
        ) {
            app.tiviate.data.EventLog.note("Stalker", "the link failed (HTTP $refused): trying the other one")
            startCurrent(keepPlace = true)
            return
        }
        when {
            audioDecoderFailed(error) && !softwareAudio && !settings.preferSoftwareAudio -> {
                // GitHub #88 (Fire TV Stick 4K Max): MPEG Layer 2 sound that the box's decoder can't take. The same
                // channel again with the software decoder, as "Prefer software audio decoder" would.
                softwareAudio = true
                app.tiviate.data.EventLog.note("Player", "Sound decoder failed (${(error as androidx.media3.exoplayer.ExoPlaybackException).rendererFormat?.sampleMimeType}): software audio from now on")
                rebuildAndResume()
                return
            }
            // Report 293 (a channel's AAC sound declared 0 channels): neither the box's decoder nor FFmpeg takes it, and the
            // whole channel failed. The picture plays without the sound, and the viewer is told.
            audioDecoderFailed(error) && !soundOff -> {
                soundOff = true
                app.tiviate.data.EventLog.note("Player", "No decoder takes this sound (${(error as androidx.media3.exoplayer.ExoPlaybackException).rendererFormat?.let { "${it.sampleMimeType}, ${it.channelCount} channels" }}): playing without it")
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
                onNotice?.invoke("This channel's sound can't be played on this device: playing without it")
                startCurrent(keepPlace = true)
                return
            }
            error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW -> {
                player.seekToDefaultPosition()
                player.prepare()
                return
            }
            // Raima (TOX3, report #166): the HLS playlist describes other tracks than the stream carries, so the player
            // can't match them. Read the stream itself (as for a playlist that lists no sound), before any other link
            // form: the .ts form of these links is refused (403), which then blamed the provider.
            hlsTracksMismatch(error) && hlsReadStream != r.url && r.drm == null &&
                player.currentMediaItem?.localConfiguration?.mimeType == MimeTypes.APPLICATION_M3U8 -> {
                hlsReadStream = r.url
                app.tiviate.data.EventLog.note("Player", "The playlist's tracks don't match the stream: reading the stream itself")
                startCurrent(keepPlace = true)
                return
            }
            error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED && r.forcedMime == null && !r.played -> {
                // URL without an extension that is actually HLS: retry once as HLS.
                request = r.copy(forcedMime = MimeTypes.APPLICATION_M3U8)
                startCurrent()
                return
            }
        }
        val status = httpStatus(error)
        val issue = PlaybackIssue.classify(status, error.errorCode)
        // The server doesn't know this link: the next form of it.
        val next = r.alternatives.firstOrNull()
        if (next != null && !r.played && StreamFallback.nextFormWorthTrying(issue)) {
            app.tiviate.data.EventLog.note("Player", "${app.tiviate.data.Logs.archiveForm(r.url)} failed (${status?.let { "HTTP $it" } ?: error.errorCodeName}); next: ${app.tiviate.data.Logs.archiveForm(next)}")
            request = r.copy(url = next, originalUrl = next, forcedMime = null, alternatives = r.alternatives.drop(1))
            startCurrent()
            return
        }
        // A catch-up link is built from the playlist's own catchup template: swapping the extension
        // produces a URL the provider never promised. On Huawei UWP archives the .ts form of a playseek
        // link 404s unconditionally, so when such a link hiccuped mid-playback the swap abandoned the
        // working stream for a dead one and the reconnect loop kept hitting 404.
        val other = if (r.url.contains("playseek=", ignoreCase = true)) null else StreamFallback.otherFormat(r.url)
        if (other != null && !r.played && StreamFallback.worthTrying(issue, r.triedOtherFormat)) {
            // Logged here too: a report showed only the other form's failure, never why the channel's own link failed.
            app.tiviate.data.EventLog.note("Player", "${app.tiviate.data.Logs.archiveForm(r.url)} failed (${status?.let { "HTTP $it" } ?: error.errorCodeName}); trying ${app.tiviate.data.Logs.archiveForm(other)}")
            request = r.copy(url = other, forcedMime = null, triedOtherFormat = true)
            workingUrl[r.channelKey] = other // kept only if it plays (cleared below on a second failure)
            startCurrent()
            return
        }
        if (r.triedOtherFormat && !r.played) {
            // The other format failed too: reconnect attempts (and "Try again") use the channel's own link.
            workingUrl.remove(r.channelKey)
            request = r.copy(url = r.originalUrl, forcedMime = null)
        }
        // The deepest cause says where it failed ("Failed to connect to host:port"): a report alone showed no more than the code.
        // No message: the full class name and where it was thrown, which a shrunk build's mapping can look up ("l" alone, in
        // reports 239–289, and a bare IllegalArgumentException starting films, report 280, couldn't be).
        // Report 324: shrinking gave Media3's "stuck list" the name of an unrelated class; these say what happened in words.
        val cause = generateSequence(error.cause) { it.cause }.lastOrNull()?.let {
            " — " + when (it) {
                is androidx.media3.exoplayer.hls.playlist.HlsPlaylistTracker.PlaylistStuckException -> "the live list stopped updating"
                is androidx.media3.exoplayer.hls.playlist.HlsPlaylistTracker.PlaylistResetException -> "the live list started over"
                else -> app.tiviate.data.Logs.clean(it.message ?: "${it.javaClass.name} at ${it.stackTrace.firstOrNull()}")
            }
        }.orEmpty()
        val what = "${app.tiviate.data.Logs.archiveForm(r.url)}: ${status?.let { "HTTP $it" } ?: error.errorCodeName} (${issue.name}), played=${r.played}$cause"
        // A stream Tiviate can't decode is Tiviate's to fix; dead channels and busy accounts are the provider's.
        if (issue == PlaybackIssue.UNSUPPORTED_FORMAT) app.tiviate.data.EventLog.problem("Player", what) else app.tiviate.data.EventLog.note("Player", what)
        reconnector.onIssue(issue, status?.let { "HTTP $it" } ?: error.errorCodeName, played = r.played)
    }

    override fun togglePause() {
        if (request == null) return
        val paused = pausedAtMs
        if (paused == null) {
            player.pause()
            pausedAtMs = SystemClock.elapsedRealtime()
            rewound = true // live TV picks up from here, behind the live picture
            _state.update { it.copy(isPaused = true) }
        } else {
            pausedAtMs = null
            _state.update { it.copy(isPaused = false) }
            when {
                isFilm() -> player.play() // a paused film carries on from the same place
                // Long pauses on live streams: rejoin the live edge with a fresh connection.
                SystemClock.elapsedRealtime() - paused > LIVE_REJOIN_MS -> { rewound = false; startCurrent() }
                else -> player.play()
            }
        }
    }

    /** A resync changed the playing channel's link (e.g. a rotated token): later reconnects use it. */
    fun updateUrl(channelKey: String, url: String) {
        val r = request ?: return
        if (r.channelKey != channelKey || r.originalUrl == url) return
        // Playing on the other format: follow the new link in that same format.
        val onFallback = r.url != r.originalUrl
        request = r.copy(url = if (onFallback) StreamFallback.otherFormat(url) ?: url else url, originalUrl = url, forcedMime = null)
    }

    /** Leaves a pause and rejoins the live edge with a fresh connection. */
    fun goLive() {
        if (request == null) return
        pausedAtMs = null
        rewound = false
        _state.update { it.copy(isPaused = false) }
        startCurrent()
    }

    override fun retryNow() {
        // "Try again" starts over from the best known link, with format guessing allowed again.
        if (GalileoShield.enabled && request == null) {
            request = shieldFailedRequest ?: return
            shieldFailedRequest = null
        }
        request = request?.let { r ->
            r.copy(url = workingUrl[r.channelKey] ?: r.originalUrl, forcedMime = null, triedOtherFormat = false, played = false)
        }
        reconnector.reset()
        _state.update { it.copy(error = null, issue = null, issueDetail = null, isBuffering = true) }
        startCurrent(keepPlace = true)
    }

    /**
     * The archived programme playing (start, stop), or null for live TV. Some providers hand catch-up as a
     * list the player reads as live — the duration it reports then covers the last few segments — so the
     * programme's own span is what the bar measures against.
     */
    @Volatile var archiveSpan: Pair<Long, Long>? = null

    /** The channel's live link while an archive plays: an archive form that is this link plus a query can be ignored. */
    @Volatile var archiveLive: String? = null

    /**
     * The same archive from a later start (epoch ms), as the caller's list of forms: a stream that can't seek (an Xtream or
     * Flussonic .ts archive) reopens at the place instead, since Media3 sends a seek in it back to its start (GitHub #105).
     */
    @Volatile var archiveFrom: ((startMs: Long) -> List<String>)? = null

    /** How far into the programme the archive link playing starts (it was reopened there). */
    private var archiveOffsetMs = 0L

    /** The archive playing can't seek (its timeline says so): jumps and reconnects reopen it at the place. */
    private var archiveUnseekable = false

    /**
     * Report 325: the archive comes as a live-style list that holds only what has played so far of a timeshift from the
     * programme (?utc=, EDEM-style servers): a jump past its end reopens the link there, as for a stream that can't seek.
     */
    private var archiveGrowing = false

    private fun noteArchiveSeekable(timeline: androidx.media3.common.Timeline) {
        if (archiveSpan == null || archiveUnseekable || timeline.isEmpty) return
        val w = timeline.getWindow(player.currentMediaItemIndex.coerceIn(0, timeline.windowCount - 1), androidx.media3.common.Timeline.Window())
        if (w.isPlaceholder) return
        if (w.isLive && w.isSeekable) {
            if (!archiveGrowing) app.tiviate.data.EventLog.note("Player", "${app.tiviate.data.Logs.archiveForm(request?.url.orEmpty())} is a growing list: a jump past its end reopens the archive there")
            archiveGrowing = true
            return
        }
        if (w.isSeekable) return
        archiveUnseekable = true
        app.tiviate.data.EventLog.note("Player", "${app.tiviate.data.Logs.archiveForm(request?.url.orEmpty())} can't seek: a jump reopens the archive at that place")
    }

    /**
     * The archive link of the form playing now, from [targetMs] into the programme; null when there's no list to make it from.
     * [forwardFromMs]: a jump forward from there, which must not land back before it.
     */
    private fun archiveLinkAt(r: Request, targetMs: Long, forwardFromMs: Long? = null): Request? {
        val span = archiveSpan ?: return null
        val from = archiveFrom ?: return null
        fun form(startMs: Long) = runCatching { from(startMs) }.getOrNull()?.let { sameArchiveForm(it, r.alternatives.size) }
        var start = archiveReopenStart(span.first, span.second, targetMs, minutes = false, forwardFromMs)
        var link = form(start) ?: return null
        if (MINUTE_ARCHIVE.containsMatchIn(link)) {
            start = archiveReopenStart(span.first, span.second, targetMs, minutes = true, forwardFromMs)
            link = form(start) ?: return null
        }
        val url = if (r.url != r.originalUrl) StreamFallback.otherFormat(link) ?: link else link
        archiveOffsetMs = start - span.first
        app.tiviate.data.EventLog.note("Player", "Archive reopened ${archiveOffsetMs / 1000}s in: ${app.tiviate.data.Logs.archiveForm(url)}")
        return r.copy(url = url, originalUrl = link, archiveChecked = true)
    }

    /**
     * How far the archive link playing has got from where it starts: a live-style list that slides on (a timeshift) counts
     * from its first piece, not from where its window starts now; any other link is its own position.
     */
    private fun archiveLinkPositionMs(p: Player): Long {
        val t = p.currentTimeline
        if (t.isEmpty) return p.currentPosition
        val w = t.getWindow(p.currentMediaItemIndex.coerceIn(0, t.windowCount - 1), androidx.media3.common.Timeline.Window())
        return (if (w.isPlaceholder) 0 else w.positionInFirstPeriodMs.coerceAtLeast(0)) + p.currentPosition
    }

    /** A jump waiting to reopen the archive (held arrows send several): where it lands, and where the first one began. */
    private var reopenAt: Pair<Long, Long>? = null

    private val reopenRunnable = Runnable {
        val (target, began) = reopenAt ?: return@Runnable
        reopenAt = null
        val moved = request?.let { archiveLinkAt(it, target, began.takeIf { target > it }) } ?: return@Runnable
        request = moved
        reconnector.reset()
        _state.update { it.copy(isBuffering = true, error = null, issue = null, issueDetail = null) }
        startCurrent()
    }

    /** The server answered every archive link with live TV (GitHub #31): the caller plays the channel live and says so. */
    var onArchiveIgnored: (() -> Unit)? = null

    /** A short message for the viewer (the caller shows it), such as a channel playing without its sound. */
    var onNotice: ((String) -> Unit)? = null

    /** This channel's sound can't be decoded by any decoder (report 293: AAC with 0 channels): it plays without it. */
    private var soundOff = false

    /**
     * Once an archive link's window is known (its timeline arrived): did the server ignore the archive query? Then the
     * next form, or the caller takes over. Checked once per link: a growing list (EDEM) changes its window all the time.
     */
    private fun checkArchiveWindow(timeline: androidx.media3.common.Timeline) {
        val r = request ?: return
        val span = archiveSpan ?: return
        if (r.archiveChecked || timeline.isEmpty) return
        val window = timeline.getWindow(player.currentMediaItemIndex.coerceIn(0, timeline.windowCount - 1), androidx.media3.common.Timeline.Window())
        if (window.durationMs == C.TIME_UNSET || window.durationMs <= 0) return // not known yet: the next update
        request = r.copy(archiveChecked = true)
        val now = System.currentTimeMillis()
        val form = app.tiviate.data.Logs.archiveForm(r.url)
        val list = archiveListNote(window.isLive, window.durationMs, window.windowStartTimeMs, span.first, now)
        if (!archiveIgnored(r.url, archiveLive, window.isLive, window.durationMs, window.windowStartTimeMs, span.first, span.second, now)) {
            app.tiviate.data.EventLog.note("Player", "$form: playing as the archive ($list)")
            return
        }
        // No clock in the list: a timeshift server (?utc=, ?offset=&utcstart=) answers with a live-style list that starts at
        // the programme, and one that ignored the query with its live list (#31): the live list itself tells them apart.
        val live = archiveLive
        val hls = player.currentManifest as? androidx.media3.exoplayer.hls.HlsManifest
        if (window.windowStartTimeMs == C.TIME_UNSET && hls != null && live != null) {
            val names = segmentNames(hls.mediaPlaylist.segments.map { it.url })
            val headers = r.headers + ("User-Agent" to r.userAgent)
            Thread {
                val liveNames = runCatching { liveSegmentNames(http, live, headers) }.getOrNull()
                main.post {
                    if (request?.url != r.url) return@post
                    when {
                        liveNames == null -> archiveIsLive(r, "$list; the live list didn't load to compare")
                        liveNames.none { it in names } -> app.tiviate.data.EventLog.note("Player", "$form: playing as the archive ($list, other segments than live TV: a timeshift from the programme)")
                        else -> archiveIsLive(r, "$list, the same segments as live TV")
                    }
                }
            }.start()
            return
        }
        archiveIsLive(r, list)
    }

    /** The server ignored the archive link: the next form, or the caller plays the channel live. */
    private fun archiveIsLive(r: Request, why: String) {
        val next = r.alternatives.firstOrNull()
        app.tiviate.data.EventLog.note("Player", "${app.tiviate.data.Logs.archiveForm(r.url)}: the server sent live TV, not the archive ($why)" + (next?.let { "; next: ${app.tiviate.data.Logs.archiveForm(it)}" } ?: ""))
        if (next != null) {
            request = r.copy(url = next, originalUrl = next, forcedMime = null, alternatives = r.alternatives.drop(1))
            startCurrent()
        } else {
            onArchiveIgnored?.invoke()
        }
    }

    override fun seekInfo(): SeekInfo? {
        val p = player
        // An archive knows its own span before the player has parsed anything: the bar is there from the
        // first moment of the stretch, so it does not blink away between one stretch and the next.
        archiveSpan?.let { span ->
            val total = (span.second - span.first).coerceAtLeast(1L)
            val at = reopenAt?.first ?: (archiveOffsetMs + archiveLinkPositionMs(p))
            return SeekInfo(at.coerceIn(0, total), total, live = false)
        }
        if (request == null || !p.isCurrentMediaItemSeekable) return null
        val duration = p.duration
        if (duration == C.TIME_UNSET || duration <= 0) return null
        val live = p.isCurrentMediaItemLive
        // A live list's last few segments aren't worth a bar; Tiviate's own buffer (Rewind live TV) has one from the start.
        val ownBuffer = bufferedLocal != null && bufferedLink == request?.url
        if (live && duration < MIN_REWIND_MS && !ownBuffer) return null
        return SeekInfo(p.currentPosition.coerceIn(0, duration), duration, live, rewound = live && rewound)
    }

    /** The viewer paused live TV or moved back in it: the bar's Live button and Options → Back to live show. */
    private var rewound = false

    override fun seekTo(positionMs: Long) {
        val info = seekInfo() ?: return
        val target = positionMs.coerceIn(0, info.durationMs)
        // GitHub #105 (RWKomov): something sends an archive back to its start seconds after a jump; the report names the caller.
        val caller = if (target < 1_000 && info.positionMs > 10_000) " from " + Throwable().stackTrace.drop(1).take(4).joinToString(" < ") { "${it.className}.${it.methodName}:${it.lineNumber}" } else ""
        if (archiveSpan != null) app.tiviate.data.EventLog.note("Player", "Archive seek ${info.positionMs / 1000}s → ${target / 1000}s of ${info.durationMs / 1000}s$caller")
        if (archiveSpan != null && (archiveUnseekable || archiveGrowing) && archiveFrom != null && request != null) {
            // A growing list: within what it holds, an ordinary seek (its window counts from where it now starts).
            val w = player.currentTimeline.takeUnless { it.isEmpty }?.getWindow(player.currentMediaItemIndex, androidx.media3.common.Timeline.Window())
            val held = w?.takeIf { !it.isPlaceholder && it.durationMs != C.TIME_UNSET }?.let { it.positionInFirstPeriodMs.coerceAtLeast(0) to it.durationMs }
            val local = target - archiveOffsetMs
            if (!archiveUnseekable && reopenAt == null && held != null && local in held.first..(held.first + held.second - 3_000)) {
                player.seekTo(local - held.first)
                return
            }
            reopenAt = target to (reopenAt?.second ?: info.positionMs)
            main.removeCallbacks(reopenRunnable)
            main.postDelayed(reopenRunnable, REOPEN_WAIT_MS)
            return
        }
        // Forward into the live end of a rewind window: back to the live edge (going back always goes back, even in a short window).
        val toEdge = info.live && target >= info.durationMs - LIVE_EDGE_MS && target > info.positionMs
        if (info.live) rewound = !toEdge
        if (toEdge) player.seekToDefaultPosition() else player.seekTo(target)
    }

    override fun seekBy(deltaMs: Long) {
        seekInfo()?.let { seekTo(it.positionMs + deltaMs) }
    }

    override fun setSpeed(speed: Float) = player.setPlaybackSpeed(speed)

    override val speed: Float get() = player.playbackParameters.speed

    override fun stop() {
        // Callers may arrive from a background coroutine (e.g. after a playlist sync): the player only runs on its own thread.
        if (Looper.myLooper() != player.applicationLooper) { main.post { stop() }; return }
        main.removeCallbacks(retryRunnable)
        main.removeCallbacks(reopenRunnable)
        reopenAt = null
        shieldFailedRequest = null
        request = null
        pausedAtMs = null
        handingOver = false
        player.stop()
        player.clearMediaItems()
        _state.value = PlaybackState()
        clearShieldVod()
        liveBuffer?.clear()
        bufferedLink = null
    }

    override fun release() {
        main.removeCallbacksAndMessages(null)
        clearShieldVod()
        liveBuffer?.clear()
        player.removeListener(listener)
        player.release()
    }

    override fun audioTracks(): List<TrackOption> = options(C.TRACK_TYPE_AUDIO)
    override fun textTracks(): List<TrackOption> = options(C.TRACK_TYPE_TEXT)
    override fun videoTracks(): List<TrackOption> = options(C.TRACK_TYPE_VIDEO)

    override fun selectVideo(option: TrackOption?) {
        val builder = player.trackSelectionParameters.buildUpon()
        if (option == null) {
            builder.clearOverridesOfType(C.TRACK_TYPE_VIDEO)
        } else {
            val (group, index) = findTrack(option, C.TRACK_TYPE_VIDEO) ?: return
            builder.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index))
        }
        player.trackSelectionParameters = builder.build()
        restartIfTunneled()
    }

    /** True unless the viewer picked a fixed quality for this channel. */
    fun isAutoQuality(): Boolean = player.trackSelectionParameters.overrides.values.none { it.type == C.TRACK_TYPE_VIDEO }

    override fun stats(): PlaybackStats {
        val v = player.videoFormat
        val a = player.audioFormat
        return PlaybackStats(
            videoCodec = v?.let { codecName(it) },
            width = v?.width?.takeIf { it > 0 } ?: 0,
            height = v?.height?.takeIf { it > 0 } ?: 0,
            frameRate = v?.frameRate?.takeIf { it > 0 } ?: _state.value.frameRate,
            videoBitrate = v?.bitrate?.takeIf { it > 0 },
            audioCodec = a?.let { codecName(it) },
            audioChannels = a?.channelCount?.takeIf { it > 0 } ?: 0,
            sampleRate = a?.sampleRate?.takeIf { it > 0 } ?: 0,
            bufferedMs = player.totalBufferedDuration,
            droppedFrames = player.videoDecoderCounters?.droppedBufferCount ?: 0,
            bandwidthKbps = androidx.media3.exoplayer.upstream.DefaultBandwidthMeter.getSingletonInstance(context).bitrateEstimate / 1000,
        )
    }

    private fun codecName(f: Format): String =
        (f.codecs?.substringBefore('.')?.takeIf { it.isNotBlank() } ?: f.sampleMimeType?.substringAfter('/') ?: "?").uppercase(Locale.ROOT)

    override fun selectAudio(option: TrackOption) {
        request?.channelKey?.let { audioPicks[it] = TextPick(option.language, option.label, option.formatKey) }
        app.tiviate.data.EventLog.note("Player", "Audio picked: ${option.label}")
        applyAudio(option)
    }

    /** GitHub #134 (zlxyc): the sound track picked on each channel, put back when it plays again, while Tiviate runs. */
    private val audioPicks = HashMap<String, TextPick>()
    private var audioChecked = false

    /** The channel's own sound choice, if it has one; false lets the defaults (surround first, language) decide. */
    private fun restoreAudio(): Boolean {
        val pick = request?.channelKey?.let { audioPicks[it] } ?: return false
        val options = options(C.TRACK_TYPE_AUDIO)
        if (options.isEmpty()) return true // its tracks aren't listed yet: again when they are
        audioChecked = true
        val match = options.firstOrNull { pick.formatKey.isNotEmpty() && it.formatKey == pick.formatKey }
            ?: options.firstOrNull { it.language == pick.language && it.label == pick.label }
            ?: options.firstOrNull { it.language == pick.language }
        if (match != null && !match.selected) applyAudio(match)
        return true
    }

    private fun applyAudio(option: TrackOption) {
        val (group, index) = findTrack(option, C.TRACK_TYPE_AUDIO) ?: return
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index))
            .build()
        restartIfTunneled()
    }

    /**
     * Tunneled playback can't swap one track in place on many TV chips: playback broke until the channel was changed
     * (Reddit). The stream restarts where it was, keeping the track just chosen (a channel change is what clears it).
     */
    private fun restartIfTunneled() {
        if (settings.useTunneling && request != null) main.post { startCurrent(keepPlace = true) }
    }

    override fun selectText(option: TrackOption?) {
        request?.channelKey?.let { textPicks[it] = option?.let { o -> TextPick(o.language, o.label, o.formatKey) } }
        // A manual pick wins: the automatic choice must not replace it as more tracks arrive.
        subtitlesChecked = true
        applyText(option)
    }

    /** GitHub #126 (zlxyc): the subtitles picked on each channel (null = off), put back when it plays again, while Tiviate runs. */
    private val textPicks = HashMap<String, TextPick?>()

    private data class TextPick(val language: String?, val label: String, val formatKey: String = "")

    /** The channel's own subtitle choice, if it has one; false lets the defaults decide. */
    private fun restoreSubtitles(): Boolean {
        val key = request?.channelKey ?: return false
        if (!textPicks.containsKey(key)) return false
        val pick = textPicks[key]
        if (pick == null) {
            subtitlesChecked = true
            applyText(null)
            return true
        }
        // Its tracks may be listed a moment after the video's (a TS stream starts with a synthetic CC
        // track): wait for the picked one instead of giving up on the first list that has any text.
        val options = options(C.TRACK_TYPE_TEXT)
        val match = options.firstOrNull { pick.formatKey.isNotEmpty() && it.formatKey == pick.formatKey }
            ?: options.firstOrNull { it.language == pick.language && it.label == pick.label }
            // A language-less pick (closed captions) must wait for its own track, not grab another
            // undetermined track that happened to be listed first.
            ?: options.firstOrNull { pick.language != null && it.language == pick.language }
            ?: return true
        subtitlesChecked = true
        applyText(match)
        return true
    }

    private fun applyText(option: TrackOption?) {
        val builder = player.trackSelectionParameters.buildUpon()
        if (option == null) {
            // Off is Off: a leftover override would come back the next time text is turned on.
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
        } else {
            val (group, index) = findTrack(option, C.TRACK_TYPE_TEXT) ?: return
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index))
        }
        player.trackSelectionParameters = builder.build()
    }

    override fun bindView(view: PlayerView) {
        boundView = view
        view.player = player
    }

    private fun options(type: Int): List<TrackOption> {
        val out = ArrayList<TrackOption>()
        player.currentTracks.groups.forEachIndexed { gi, group ->
            if (group.type != type) return@forEachIndexed
            for (ti in 0 until group.length) {
                if (!group.isTrackSupported(ti)) continue
                val f = group.getTrackFormat(ti)
                val name = f.label ?: if (isClosedCaptions(f)) "CC" else f.language?.let { Locale.forLanguageTag(it).displayLanguage.takeIf(String::isNotBlank) } ?: "Track ${out.size + 1}"
                val label = when (type) {
                    C.TRACK_TYPE_AUDIO -> listOfNotNull(name, audioBadge(f)).joinToString(" · ")
                    C.TRACK_TYPE_VIDEO -> listOfNotNull(
                        "${f.width} × ${f.height}".takeIf { f.width > 0 && f.height > 0 },
                        f.bitrate.takeIf { it > 0 }?.let { "%.1f Mbps".format(Locale.ROOT, it / 1_000_000f) },
                    ).joinToString(" · ").ifBlank { "Track ${out.size + 1}" }
                    else -> name
                }
                out += TrackOption(gi, ti, label, group.isTrackSelected(ti), f.language, trackKey(f))
            }
        }
        return out
    }

    /**
     * Resolve a picker entry against the *current* tracks. The entry may be old
     * (the list was read when the dialog opened, and tracks come and go as a
     * live stream is parsed), so the positional index is only trusted when it
     * still points at the same format; otherwise the format is searched for.
     */
    private fun findTrack(option: TrackOption, type: Int): Pair<Tracks.Group, Int>? {
        val groups = player.currentTracks.groups
        val direct = groups.getOrNull(option.groupIndex)
        if (direct != null && direct.type == type && option.trackIndex < direct.length &&
            trackKey(direct.getTrackFormat(option.trackIndex)) == option.formatKey
        ) {
            return direct to option.trackIndex
        }
        for (group in groups) {
            if (group.type != type) continue
            for (index in 0 until group.length) {
                if (trackKey(group.getTrackFormat(index)) == option.formatKey) return group to index
            }
        }
        return null
    }

    private fun Tracks.selectedFormat(type: Int): Format? {
        for (group in groups) {
            if (group.type != type) continue
            for (i in 0 until group.length) if (group.isTrackSelected(i)) return group.getTrackFormat(i)
        }
        return null
    }


    companion object {
        private const val LIVE_REJOIN_MS = 30_000L
        /** Live channels get a seek bar only when the provider keeps at least this much to rewind. */
        private const val MIN_REWIND_MS = 2 * 60_000L
        private const val LIVE_EDGE_MS = 10_000L
        /** Sound formats whose device decoders were seen to stall (report 318: Samsung's c2.dolby with Dolby Digital). */
        private val DEVICE_DECODED_SOUND = setOf(
            MimeTypes.AUDIO_AC3, MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_E_AC3_JOC, MimeTypes.AUDIO_AC4,
            MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_DTS_HD, MimeTypes.AUDIO_MPEG_L2,
        )
        private const val BUSY_NOTICE = "Your account is busy on another device — waiting for it to free up…"

        private const val TS_PAYLOAD_READER_FLAGS =
            DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS

        // Closed captions ride inside the video, and IPTV streams seldom announce them: offer them anyway, as
        // ExoPlayer once did (Reddit, 5 Dec 2026). A channel without any shows nothing when they are chosen.
        private val TS_SUBTITLE_FORMATS = listOf(Format.Builder().setSampleMimeType(MimeTypes.APPLICATION_CEA608).build())

        private val EXTRACTORS = DefaultExtractorsFactory()
            .setTsExtractorFlags(TS_PAYLOAD_READER_FLAGS)
            .setConstantBitrateSeekingEnabled(true)
            .setTsSubtitleFormats(TS_SUBTITLE_FORMATS)

        /** Plain MPEG-TS links get the same subtitle clock guard as HLS (see SubtitleClock.kt). */
        private val GUARDED_EXTRACTORS = SubtitleClockExtractorsFactory(EXTRACTORS, TS_PAYLOAD_READER_FLAGS, TS_SUBTITLE_FORMATS)

        fun audioBadge(f: Format): String? = listOfNotNull(audioCodec(f), audioChannels(f)).joinToString(" ").ifEmpty { null }

        fun audioCodec(f: Format): String? = when (f.sampleMimeType) {
            MimeTypes.AUDIO_AAC -> "AAC"
            MimeTypes.AUDIO_AC3 -> "Dolby Digital"
            MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_E_AC3_JOC -> "Dolby Digital+"
            MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_DTS_HD -> "DTS"
            MimeTypes.AUDIO_MPEG -> "MP3"
            MimeTypes.AUDIO_MPEG_L2 -> "MP2"
            MimeTypes.AUDIO_OPUS -> "Opus"
            else -> null
        }

        fun undecodedName(encoding: Int): String = when (encoding) {
            C.ENCODING_AC3 -> "Dolby Digital"
            C.ENCODING_E_AC3, C.ENCODING_E_AC3_JOC -> "Dolby Digital+"
            C.ENCODING_AC4 -> "AC-4"
            C.ENCODING_DTS, C.ENCODING_DTS_HD, C.ENCODING_DTS_UHD_P2 -> "DTS"
            C.ENCODING_DOLBY_TRUEHD -> "TrueHD"
            else -> "encoding $encoding"
        }

        fun audioChannels(f: Format): String? = when (f.channelCount) {
            1 -> "Mono"; 2 -> "Stereo"; 6 -> "5.1"; 8 -> "7.1"; Format.NO_VALUE -> null; else -> "${f.channelCount}ch"
        }
    }
}

/**
 * Audio sync: the picture follows the audio clock, so reporting the clock [offsetUs] ahead shows
 * pictures sooner, which makes the sound come later. Unknown positions pass through.
 */
/** The HLS playlist named tracks the stream doesn't carry (report #166): Media3 can't bind them. */
internal fun hlsTracksMismatch(error: PlaybackException): Boolean =
    generateSequence<Throwable>(error) { it.cause }.any { it.message?.contains("Unable to bind a sample queue to TrackGroup") == true }

/** A decoder of the sound (not the picture) failed to start or to decode (GitHub #88). */
internal fun audioDecoderFailed(error: PlaybackException): Boolean =
    error is androidx.media3.exoplayer.ExoPlaybackException && error.type == androidx.media3.exoplayer.ExoPlaybackException.TYPE_RENDERER &&
        error.rendererFormat?.sampleMimeType?.let(MimeTypes::isAudio) == true

internal fun shiftAudioClock(positionUs: Long, offsetUs: Long): Long =
    if (positionUs == AudioSink.CURRENT_POSITION_NOT_SET) positionUs else (positionUs + offsetUs).coerceAtLeast(0)

private fun isEnglish(language: String?) = language?.lowercase()?.let { it == "en" || it == "eng" || it.startsWith("en-") } == true

/** Of an archive's forms for a new start, the one in the place of the form playing now ([remaining] forms are still to try after it). */
internal fun sameArchiveForm(links: List<String>, remaining: Int): String? = links.getOrNull(links.size - 1 - remaining)

/** Xtream's archive links (/timeshift/…/Y-m-d:H-M/…, timeshift.php) start on whole minutes. */
private val MINUTE_ARCHIVE = Regex("""/timeshift/[^/?]+/[^/?]+/\d+/\d{4}-\d{2}-\d{2}:\d{2}-\d{2}/|/timeshift\.php\?""")

/** How long a jump in an archive that can't seek waits for the next one (a held arrow) before the archive reopens. */
private const val REOPEN_WAIT_MS = 700L

/**
 * Where a reopened archive starts (epoch ms), [targetMs] into the programme from [spanStart] to [spanEnd]: inside it, and on
 * a whole minute for links that name no seconds ([minutes]). A jump forward from [forwardFromMs] that a whole minute would
 * send back to or before that place goes on to the next minute.
 */
internal fun archiveReopenStart(spanStart: Long, spanEnd: Long, targetMs: Long, minutes: Boolean, forwardFromMs: Long?): Long {
    val last = maxOf(spanStart, spanEnd - 60_000)
    var start = (spanStart + targetMs.coerceAtLeast(0)).coerceIn(spanStart, last)
    if (minutes) {
        start = start / 60_000 * 60_000
        if (forwardFromMs != null && start <= spanStart + forwardFromMs) start += 60_000
    }
    return start.coerceIn(spanStart, last)
}

/** Subtitles on by default? Only for English sound, when the setting is on and "for all channels" is not deciding. */
/**
 * A server that ignores an archive's query (?utc=, playseek=) answers with its live window, so what plays is "now", not the
 * programme (GitHub #31, Markíza). Only the live link plus a query is judged: dedicated archive paths (timeshift_abs,
 * /timeshift/) can look live and are real archives. A growing list from the programme's start (EDEM) is long enough; a
 * sealed playseek answer comes as a "recording", then a fraction of the programme's length gives it away.
 */
internal fun archiveIgnored(
    formUrl: String, liveUrl: String?, isLive: Boolean, windowMs: Long, windowStartMs: Long, programmeStartMs: Long, programmeEndMs: Long, nowMs: Long,
): Boolean {
    if (liveUrl == null || formUrl == liveUrl || formUrl.substringBefore('?') != liveUrl.substringBefore('?')) return false
    val age = nowMs - programmeStartMs
    if (age < 10 * 60_000 || windowMs <= 0) return false
    // A list with a clock (EXT-X-PROGRAM-DATE-TIME, DASH): live TV when it starts nearer now than the programme. A
    // timeshift (Flussonic ?utc=) or a growing list (EDEM) starts at the programme, however short or live-style it is.
    if (isLive && windowStartMs != C.TIME_UNSET) return windowStartMs > programmeStartMs + age / 2
    if (isLive) return windowMs < age / 2
    // A recording much shorter than the programme: live TV only when Tiviate sealed the list (a playseek link,
    // SealCatchupInterceptor); any other short recording is a short archive and plays.
    val sealed = formUrl.substringBefore('?').endsWith(".m3u8", ignoreCase = true) && Regex("""[?&]playseek=""").containsMatchIn(formUrl)
    return sealed && windowMs < (programmeEndMs - programmeStartMs) / 4
}

/** For the log (D#99): what the archive link answered, "live-style list, 1 min, starts 4 min ago (the programme 277 min ago)". */
internal fun archiveListNote(isLive: Boolean, windowMs: Long, windowStartMs: Long, programmeStartMs: Long, nowMs: Long): String {
    fun min(ms: Long) = if (ms < 120_000) "${ms / 1000} s" else "${ms / 60_000} min"
    val kind = if (isLive) "live-style list" else "recording"
    val start = if (windowStartMs == C.TIME_UNSET) "no clock" else "starts ${min(nowMs - windowStartMs)} ago"
    return "$kind, ${min(windowMs)}, $start; the programme began ${min(nowMs - programmeStartMs)} ago"
}

/** A segment list's file names, without their queries (tokens change from one list to the next). */
internal fun segmentNames(urls: List<String>): Set<String> = urls.map { it.substringBefore('?').substringAfterLast('/') }.filter { it.isNotEmpty() }.toSet()

/** The segment names of the channel's live HLS list (its first variant when [url] is a master list); null when it isn't HLS. */
internal fun liveSegmentNames(http: OkHttpClient, url: String, headers: Map<String, String>): Set<String>? {
    val client = http.newBuilder().callTimeout(8, java.util.concurrent.TimeUnit.SECONDS).build()
    fun get(u: String): String = client.newCall(okhttp3.Request.Builder().url(u).apply { headers.forEach { (k, v) -> header(k, v) } }.build()).execute().use { it.body?.string().orEmpty() }
    fun lines(text: String) = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.toList()
    var text = get(url)
    if (!text.trimStart().startsWith("#EXTM3U")) return null
    if ("#EXT-X-STREAM-INF" in text) {
        val variant = lines(text).firstOrNull() ?: return null
        text = get(java.net.URI(url).resolve(variant).toString())
    }
    return segmentNames(lines(text))
}

/**
 * Report 319 (Pluto TV from a public list, stalling after a minute): such lists carry a fixed sid and deviceId that
 * everyone using the list shares, and Pluto builds each session's stream (with its adverts) by them. Each playback gets
 * its own sid, and this app run its own deviceId. Other hosts' links are left as they are.
 */
internal fun withOwnPlutoSession(url: String, sid: String, deviceId: String = PLUTO_DEVICE): String {
    val host = url.substringAfter("://", "").substringBefore('/').substringBefore(':').lowercase()
    if (!(host == "pluto.tv" || host.endsWith(".pluto.tv")) || '?' !in url) return url
    return url.replace(Regex("([?&]sid=)[^&#]*"), "\$1$sid").replace(Regex("([?&]deviceId=)[^&#]*"), "\$1$deviceId")
}

private val PLUTO_DEVICE = java.util.UUID.randomUUID().toString()

/** The player's buffer limit for a heap of [heapMax] bytes: a quarter of it, between 16 MB and Media3's own ~144 MB. */
internal fun bufferLimitBytes(heapMax: Long): Int = (heapMax / 4).coerceIn(16L shl 20, 144L shl 20).toInt()

/** The HTTP status behind a playback error, if the server gave one. */
internal fun httpStatus(error: Throwable): Int? {
    var t: Throwable? = error
    while (t != null) {
        if (t is androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) return t.responseCode
        // OkHttp turns a panel's 407 (its connection limit) into an error before there's a response: it read as "Can't
        // reach the stream" in 11 reports. As the code it is, it's "account in use elsewhere", with its longer retries.
        if (t is java.net.ProtocolException && t.message?.contains("HTTP_PROXY_AUTH (407)") == true) return 407
        t = t.cause
    }
    return null
}

/**
 * One log line on a channel's tracks: "*" on the ones playing, "(can't play)" on those this device can't decode. A report
 * then shows why a channel is silent or keeps one language (TOX3 reports, 5-6 Dec 2026).
 */
internal fun describeTracks(tracks: Tracks): String {
    fun of(type: Int): List<String> = tracks.groups.filter { it.type == type }.flatMap { g ->
        (0 until g.length).map { i ->
            val f = g.getTrackFormat(i)
            val mime = f.sampleMimeType?.substringAfter('/')?.uppercase(Locale.ROOT) ?: "?"
            val about = when (type) {
                C.TRACK_TYPE_VIDEO -> listOfNotNull(mime, "${f.width}×${f.height}".takeIf { f.width > 0 && f.height > 0 })
                C.TRACK_TYPE_AUDIO -> listOfNotNull(Media3Engine.audioCodec(f) ?: mime, Media3Engine.audioChannels(f), f.language)
                else -> listOf(f.language ?: mime)
            }
            // "Beyond specs": past what the decoder declares (level, size), yet it usually plays; Fire TV's HEVC said "can't play"
            // in every report while it played (reports 255–295).
            val support = when { g.isTrackSupported(i) -> null; g.isTrackSupported(i, true) -> "(beyond specs)"; else -> "(can't play)" }
            (about + listOfNotNull("*".takeIf { g.isTrackSelected(i) }, support)).joinToString(" ")
        }
    }
    val subtitles = of(C.TRACK_TYPE_TEXT)
    return listOfNotNull(
        "video " + of(C.TRACK_TYPE_VIDEO).joinToString(", ").ifEmpty { "none" },
        "audio " + of(C.TRACK_TYPE_AUDIO).joinToString(", ").ifEmpty { "none" },
        subtitles.takeIf { it.isNotEmpty() }?.let { "subtitles " + it.joinToString(", ") },
    ).joinToString("; ")
}

internal fun autoSubtitles(audioLanguage: String?, enabled: Boolean, forAll: Boolean): Boolean =
    enabled && !forAll && isEnglish(audioLanguage)

/** The playable tracks of one type. */
internal fun androidx.media3.common.Tracks.formats(type: Int): List<Format> =
    groups.filter { it.type == type }.flatMap { g -> (0 until g.length).filter(g::isTrackSupported).map(g::getTrackFormat) }

internal fun isClosedCaptions(f: Format): Boolean =
    listOf(f.sampleMimeType, f.codecs).any { it == MimeTypes.APPLICATION_CEA608 || it == MimeTypes.APPLICATION_CEA708 }

/**
 * Identity of a track format, used to re-find it after the track list changed. id (the TS PID for DVB)
 * and roleFlags tell apart two tracks of the same language (e.g. normal + hearing-impaired).
 */
internal fun trackKey(f: Format): String =
    listOf(f.sampleMimeType, f.codecs, f.language, f.label, f.id, f.roleFlags.toString()).joinToString("|") { it ?: "" }

/** Which subtitle track: English first, then one without a language; none otherwise. */
internal fun pickSubtitle(languages: List<String?>): Int? =
    languages.indexOfFirst(::isEnglish).takeIf { it >= 0 } ?: languages.indexOfFirst { it == null || it == "und" }.takeIf { it >= 0 }

/**
 * Media3 reads an HLS segment for only the codecs its playlist names: AAC sound in a playlist that names only the video is
 * left out (Raima's TOX3, reports #152 #153). For the second try on such a link, the segments are read for what they hold.
 * Used when the subtitle clock setting is off; with it on, [SubtitleClockHlsExtractorFactory] does the same and guards subtitles.
 */
private object HlsIgnoringPlaylistCodecs : androidx.media3.exoplayer.hls.HlsExtractorFactory by androidx.media3.exoplayer.hls.HlsExtractorFactory.DEFAULT {
    override fun createExtractor(
        uri: android.net.Uri, format: androidx.media3.common.Format, muxedCaptionFormats: List<androidx.media3.common.Format>?,
        timestampAdjuster: androidx.media3.common.util.TimestampAdjuster, responseHeaders: Map<String, List<String>>,
        sniffingExtractorInput: androidx.media3.extractor.ExtractorInput, playerId: androidx.media3.exoplayer.analytics.PlayerId,
    ) = androidx.media3.exoplayer.hls.HlsExtractorFactory.DEFAULT.createExtractor(
        uri, format.buildUpon().setCodecs(null).build(), muxedCaptionFormats, timestampAdjuster, responseHeaders, sniffingExtractorInput, playerId,
    )
}

/**
 * A live stream opened as it comes, its length unknown (report #234). With a length, Media3's TS reader jumps to the stream's
 * "end" to measure it: a second connection, which a live server answers with the stream from its start, and Media3 skips
 * through that until the watchdog starts over, every 20 s, with no error. VLC never asks for the end.
 */
@OptIn(UnstableApi::class)
private class LengthUnknown(private val upstream: androidx.media3.datasource.DataSource) : androidx.media3.datasource.DataSource by upstream {
    override fun open(dataSpec: androidx.media3.datasource.DataSpec): Long {
        upstream.open(dataSpec)
        return C.LENGTH_UNSET.toLong()
    }
}

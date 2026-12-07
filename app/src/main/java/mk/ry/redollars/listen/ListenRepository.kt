package mk.ry.redollars.listen

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import mk.ry.redollars.data.DisplaySettings
import mk.ry.redollars.di.ApplicationScope
import kotlinx.coroutines.CancellationException
import mk.ry.redollars.net.DollarsWs
import mk.ry.redollars.net.LISTEN_ACTION_SKIP
import mk.ry.redollars.net.ListenActionResult
import mk.ry.redollars.net.ListenClock
import mk.ry.redollars.net.ListenListenersDto
import mk.ry.redollars.net.ListenPlaybackDto
import mk.ry.redollars.net.ListenStateEventDto
import mk.ry.redollars.net.ListenTrackDto
import mk.ry.redollars.net.RestApi
import mk.ry.redollars.net.UploadApi
import mk.ry.redollars.net.WsEvent
import mk.ry.redollars.ui.render.AudioPlayer
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import javax.inject.Inject
import javax.inject.Singleton

data class ListenUiState(
    val playback: ListenPlaybackDto? = null,
    val listeners: ListenListenersDto = ListenListenersDto(),
    val history: List<ListenTrackDto> = emptyList(),
    val historyLoading: Boolean = false,
    val historyExhausted: Boolean = false,
    /** Local wall-clock at the moment [ListenPlaybackDto.serverNow] was captured. */
    val clockLocalAt: Long = 0L,
    /** User is in the room and we are trying to play in sync. */
    val listening: Boolean = false,
    val actionError: String? = null,
    val actionBusy: Boolean = false,
    val statusMessage: String? = null,
) {
    fun positionMs(atLocalMs: Long = System.currentTimeMillis()): Long {
        val state = playback ?: return 0L
        return ListenClock.positionMs(state.startedAtMs, state.serverNow, clockLocalAt, atLocalMs)
    }

    val current: ListenTrackDto? get() = playback?.current
    val youtubeCurrent: Boolean get() = current?.isYoutube == true
}

/**
 * Listen-together coordinator: REST snapshots, WebSocket updates, server-clock
 * sync, and local playback. Auth writes use the token supplied by [MessageRepository].
 */
@Singleton
class ListenRepository @Inject constructor(
    http: OkHttpClient,
    @param:ApplicationScope private val scope: CoroutineScope,
    @param:ApplicationContext private val context: Context,
    private val playback: ListenPlayback,
    private val chatAudio: AudioPlayer,
    private val youtube: ListenYoutubeController,
    private val displaySettings: DisplaySettings,
    private val bilibili: BilibiliDirectResolver,
) {
    private val rest = RestApi(http)
    private val uploads = UploadApi(http)

    private val _state = MutableStateFlow(ListenUiState())
    val state: StateFlow<ListenUiState> = _state.asStateFlow()

    val isListening: Boolean get() = _state.value.listening

    @Volatile private var authToken: String? = null
    @Volatile private var ws: DollarsWs? = null
    @Volatile private var started = false

    private var pollJob: Job? = null
    private var syncJob: Job? = null
    private var endRefreshJob: Job? = null
    private var endRefreshPendingKey: ListenPlaybackPolicy.EndRefreshKey? = null
    private var endRefreshFinishedKey: ListenPlaybackPolicy.EndRefreshKey? = null
    private var endRefreshFinishedAtMs: Long = 0L
    @Volatile private var listenSheetOpen: Boolean = false
    /** B站 direct resolution in flight, keyed by track id (one at a time). */
    @Volatile private var biliResolveTrackId: Long? = null
    private var biliResolveJob: Job? = null

    init {
        playback.onUserStop = { scope.launch(kotlinx.coroutines.Dispatchers.Main) { setListening(false) } }
        playback.onDirectStreamError = { trackId, url -> onDirectStreamFailed(trackId, url) }
        scope.launch {
            displaySettings.prefs.collect {
                if (_state.value.listening) applyLocalPlayback(_state.value)
                else youtube.unload()
            }
        }
    }

    /**
     * The sheet no longer hosts the player (YouTube is audio-only now), so this
     * only re-applies local playback when the sheet opens or closes.
     */
    fun setListenSheetOpen(open: Boolean) {
        if (listenSheetOpen == open) return
        listenSheetOpen = open
        if (_state.value.listening) applyLocalPlayback(_state.value)
    }

    fun setAuthToken(token: String?) {
        authToken = token
    }

    fun bindWebSocket(socket: DollarsWs) {
        ws = socket
        if (_state.value.listening) socket.setListenJoined(true)
    }

    fun start() {
        if (started) return
        started = true
        scope.launch { refresh() }
        pollJob?.cancel()
        pollJob = scope.launch {
            while (isActive) {
                delay(if (_state.value.listening) 12_000L else 20_000L)
                runCatching { refresh() }
            }
        }
    }

    fun onWsEvent(event: WsEvent) {
        when (event) {
            is WsEvent.Status -> {
                if (event.connected && _state.value.listening) {
                    ws?.setListenJoined(true)
                    scope.launch { refresh() }
                }
            }
            is WsEvent.ListenState -> applyPlayback(event.playback, event.event)
            is WsEvent.ListenListeners ->
                _state.update { it.copy(listeners = event.listeners) }
            else -> Unit
        }
    }

    suspend fun refresh() {
        try {
            val response = runCatching { rest.fetchListenState() }.getOrNull() ?: return
            if (response.status && response.state != null) {
                applyPlayback(response.state, event = null)
            }
            response.listeners?.let { listeners ->
                _state.update { it.copy(listeners = listeners) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // A poll/near-end refresh must never bring down the process.
        }
    }

    fun setListening(listening: Boolean) {
        if (_state.value.listening == listening) {
            if (listening) {
                // Explicit "listen" from the UI also undoes a user pause / focus loss.
                playback.resumeByUser()
                applyLocalPlayback(_state.value)
            }
            return
        }
        _state.update { it.copy(listening = listening, actionError = null) }
        val socket = ws
        if (listening) {
            socket?.setKeepAlive(true)
            socket?.setListenJoined(true)
            chatAudio.stop()
            playback.resumeByUser()
            // Start the foreground service only from applyLocalPlayback once we
            // know there is a playable stream — startForegroundService without
            // a following startForeground is killed by the system after 5-20s.
            applyLocalPlayback(_state.value)
            startSyncLoop()
            scope.launch { refresh() }
        } else {
            socket?.setListenJoined(false)
            socket?.setKeepAlive(false)
            stopSyncLoop()
            playback.stop()
            playback.stopService()
            youtube.unload()
        }
    }

    fun toggleListening() = setListening(!_state.value.listening)

    /**
     * App came back to the foreground: background polls may have been throttled
     * (Doze / app standby), so fetch a fresh snapshot and re-apply playback now.
     */
    fun onAppForeground() {
        if (!started) return
        scope.launch {
            refresh()
            if (_state.value.listening) applyLocalPlayback(_state.value)
        }
    }

    suspend fun loadHistory(reset: Boolean = false) {
        val current = _state.value
        if (current.historyLoading) return
        if (!reset && current.historyExhausted) return
        val offset = if (reset) 0 else current.history.size
        _state.update { it.copy(historyLoading = true, actionError = null) }
        val page = runCatching { rest.fetchListenHistory(offset = offset, limit = 20) }.getOrNull()
        _state.update { state ->
            if (page == null) {
                state.copy(historyLoading = false, actionError = "无法加载播放历史")
            } else {
                val merged = if (reset) page else state.history + page.filter { track ->
                    state.history.none { it.id == track.id }
                }
                state.copy(
                    history = merged,
                    historyLoading = false,
                    historyExhausted = page.isEmpty(),
                )
            }
        }
    }

    suspend fun queueInput(input: String, durationMs: Long? = null): Boolean {
        val token = authToken ?: return fail("需要登录才能点歌")
        when (val decision = ListenYoutubePolicy.decideQueueSubmit(input, durationMs)) {
            is ListenYoutubePolicy.QueueSubmitDecision.Reject -> return fail(decision.message)
            is ListenYoutubePolicy.QueueSubmitDecision.Submit -> {
                val request = decision.request
                val bilibili = ListenBilibiliPolicy.looksLikeQueueInput(request.input)
                if (bilibili) {
                    _state.update {
                        it.copy(statusMessage = ListenBilibiliPolicy.QUEUE_WAIT_MESSAGE)
                    }
                }
                return mutate {
                    rest.queueListenInput(
                        request.input,
                        token,
                        request.durationMs,
                        timeoutMs = if (bilibili) ListenBilibiliPolicy.QUEUE_TIMEOUT_MS else null,
                    )
                }
            }
        }
    }

    suspend fun queueUpload(uri: Uri, displayName: String?): Boolean {
        val token = authToken ?: return fail("需要登录才能点歌")
        _state.update { it.copy(actionBusy = true, actionError = null) }
        val bytes = runCatching {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        }.getOrNull()
        if (bytes == null || bytes.isEmpty()) return fail("无法读取音频文件")
        val name = displayName?.substringAfterLast('/')?.ifBlank { null } ?: "audio"
        val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
        val durationMs = durationOf(uri) ?: durationOfBytes(bytes)
        if (durationMs == null || durationMs <= 0L) return fail("无法读取音频时长")
        val uploaded = uploads.uploadFile(bytes.toRequestBody(mime.toMediaType()), name)
        val url = uploaded.url
        if (url.isNullOrBlank()) return fail(uploaded.error ?: "上传失败")
        val title = name.substringBeforeLast('.').ifBlank { name }
        return mutate { rest.queueListenUpload(url, title, durationMs, token) }
    }

    suspend fun removeTrack(id: Long): Boolean {
        val token = authToken ?: return fail("需要登录才能改队列")
        return mutate { rest.removeListenTrack(id, token) }
    }

    suspend fun scheduleTrack(id: Long, whenToPlay: String): Boolean {
        val token = authToken ?: return fail("需要登录才能改队列")
        return mutate { rest.scheduleListenTrack(id, whenToPlay, token) }
    }

    suspend fun skipCurrent(): Boolean {
        val token = authToken ?: return fail("需要登录才能切歌")
        val trackId = _state.value.current?.id
        return mutate { rest.listenControl(LISTEN_ACTION_SKIP, trackId, token) }
    }

    fun clearMessage() {
        _state.update { it.copy(actionError = null, statusMessage = null) }
    }

    private suspend fun mutate(block: suspend () -> ListenActionResult): Boolean {
        _state.update { it.copy(actionBusy = true, actionError = null) }
        val result = runCatching { block() }.getOrElse {
            return fail(it.message ?: "操作失败")
        }
        if (!result.ok) return fail(result.message ?: "操作失败")
        result.response?.state?.let { applyPlayback(it, event = null) }
        result.response?.listeners?.let { listeners ->
            _state.update { it.copy(listeners = listeners) }
        }
        scope.launch { refresh() }
        _state.update { it.copy(actionBusy = false, actionError = null, statusMessage = null) }
        return true
    }

    private fun fail(message: String): Boolean {
        _state.update { it.copy(actionBusy = false, actionError = message, statusMessage = null) }
        return false
    }

    private fun applyPlayback(playbackState: ListenPlaybackDto, event: ListenStateEventDto?) {
        val snapshotAt = System.currentTimeMillis()
        val status = event?.let(::describeEvent)
        _state.update {
            val (merged, clockAt) = ListenPlaybackPolicy.mergeClock(
                previous = it.playback,
                previousClockLocalAt = it.clockLocalAt,
                incoming = playbackState,
                nowLocalMs = snapshotAt,
            )
            it.copy(
                playback = merged,
                clockLocalAt = clockAt,
                statusMessage = status ?: it.statusMessage,
            )
        }
        if (_state.value.listening) applyLocalPlayback(_state.value)
        maybeRefreshNearEnd(_state.value)
    }

    private fun describeEvent(event: ListenStateEventDto): String? {
        val title = event.track?.title?.takeIf { it.isNotBlank() } ?: return null
        val who = event.by?.nickname?.takeIf { it.isNotBlank() }
        return when (event.kind) {
            "added" -> if (who != null) "$who 点了「$title」" else "队列新增「$title」"
            "advanced" -> "上一首「$title」已结束"
            "skipped" -> if (who != null) "$who 跳过了「$title」" else "已跳过「$title」"
            "removed" -> if (who != null) "$who 移除了「$title」" else "已移除「$title」"
            else -> null
        }
    }

    private fun applyLocalPlayback(ui: ListenUiState) {
        if (!ui.listening) {
            youtube.unload()
            return
        }
        val track = ui.current
        val position = ui.positionMs()
        val videoId = track?.let { ListenYoutubePolicy.videoId(it) }
        val createYoutube = ListenYoutubePolicy.shouldCreatePlayer(
            settingEnabled = displaySettings.prefs.value.youtubeVideoPlayback,
            listening = true,
            isYoutube = track?.isYoutube == true,
            videoId = videoId,
        )
        if (createYoutube && videoId != null) {
            // Official IFrame only: never extract a stream or play YouTube on ExoPlayer.
            // Keep the foreground service: the next non-YouTube track may come up
            // while we are in the background.
            playback.stop()
            chatAudio.stop()
            youtube.prepare(videoId, position)
            return
        }
        youtube.unload()
        val direct = bilibiliDirectEnabled(track)
        // Room clock already past the end of the loaded track: the server advances
        // ~0.8 s late. Keep player + foreground service and wait for it.
        if (ListenPlaybackPolicy.isWaitingForServerAdvance(track, position, playback.loadedTrackId())) {
            return
        }
        val canPlay = ListenPlaybackPolicy.canPlayLocally(track, position, bilibiliDirect = direct)
        if (!ListenPlaybackPolicy.shouldStartForegroundService(ui.listening, canPlay)) {
            // Between tracks / nothing playable: stop the player but keep the
            // foreground service while listening (it cannot be restarted from the
            // background on Android 12+). It goes away in setListening(false).
            playback.stop()
            return
        }
        if (track == null) return
        val url = playableUrlFor(track, direct) ?: return
        chatAudio.stop()
        playback.startService()
        playback.play(track, url, position, ui.playback?.startedAtMs ?: 0L)
    }

    private fun bilibiliDirectEnabled(track: ListenTrackDto?): Boolean =
        track != null && track.isBilibili &&
            displaySettings.prefs.value.bilibiliDirect &&
            !bilibili.hasFailed(track.id)

    /**
     * Stream URL for [track]. B站 in direct mode: the client-resolved CDN URL
     * (async; returns null and re-applies once resolved), or the server cache when
     * resolution fails. Everything else: [ListenTrackDto.playableUrl].
     */
    private fun playableUrlFor(track: ListenTrackDto, direct: Boolean): String? {
        val server = track.playableUrl()
        if (!direct) return server
        // Already playing this track directly: keep the same URL (no reload).
        val loadedUrl = playback.loadedUrl()
        if (loadedUrl != null && playback.loadedTrackId() == track.id &&
            BilibiliDirectPolicy.isCdnUrl(loadedUrl) && !bilibili.isExpired(loadedUrl)
        ) {
            return loadedUrl
        }
        bilibili.cached(track.sourceId)?.let { return it.url }
        if (biliResolveTrackId != track.id || biliResolveJob?.isActive != true) {
            biliResolveTrackId = track.id
            biliResolveJob?.cancel()
            biliResolveJob = scope.launch {
                val resolved = bilibili.resolve(track.sourceId)
                if (resolved == null) {
                    // No more direct attempts for this track: server cache from now on.
                    bilibili.markFailed(track.id)
                }
                if (biliResolveTrackId == track.id) biliResolveTrackId = null
                val ui = _state.value
                if (ui.listening && ui.current?.id == track.id) applyLocalPlayback(ui)
            }
        }
        return null
    }

    /** ExoPlayer error on a direct B站 URL. Expired → re-resolve; anything else → server cache. */
    private fun onDirectStreamFailed(trackId: Long, url: String): Boolean {
        val track = _state.value.current
        if (track == null || track.id != trackId) return false
        if (bilibili.isExpired(url) && !bilibili.hasFailed(trackId)) {
            bilibili.invalidate(track.sourceId)
        } else {
            bilibili.markFailed(trackId)
        }
        if (bilibili.hasFailed(trackId) && track.playableUrl() == null) {
            // No server copy either: let the player keep retrying the direct URL.
            return false
        }
        scope.launch(kotlinx.coroutines.Dispatchers.Main) {
            val ui = _state.value
            if (ui.listening) applyLocalPlayback(ui)
        }
        return true
    }

    private fun startSyncLoop() {
        if (syncJob?.isActive == true) return
        syncJob = scope.launch {
            while (isActive) {
                delay(3_000L)
                try {
                    val ui = _state.value
                    if (!ui.listening) break
                    val position = ui.positionMs()
                    val track = ui.current
                    val videoId = track?.let { ListenYoutubePolicy.videoId(it) }
                    val createYoutube = ListenYoutubePolicy.shouldCreatePlayer(
                        settingEnabled = displaySettings.prefs.value.youtubeVideoPlayback,
                        listening = true,
                        isYoutube = track?.isYoutube == true,
                        videoId = videoId,
                    )
                    if (createYoutube) {
                        youtube.syncTo(position)
                        maybeRefreshNearEnd(ui)
                        continue
                    }
                    if (!ListenPlaybackPolicy.canPlayLocally(
                            track,
                            position,
                            bilibiliDirect = bilibiliDirectEnabled(track),
                        )
                    ) {
                        maybeRefreshNearEnd(ui)
                        continue
                    }
                    playback.syncTo(position)
                    maybeRefreshNearEnd(ui)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun stopSyncLoop() {
        syncJob?.cancel()
        syncJob = null
    }

    private fun maybeRefreshNearEnd(ui: ListenUiState) {
        val track = ui.current ?: return
        val remaining = ListenClock.remainingMs(ui.positionMs(), track.durationMs)
        val key = ListenPlaybackPolicy.EndRefreshKey(
            trackId = track.id,
            startedAtMs = ui.playback?.startedAtMs ?: 0L,
        )
        val now = System.currentTimeMillis()
        if (!ListenPlaybackPolicy.shouldScheduleEndRefresh(
                key = key,
                remainingMs = remaining,
                pendingKey = endRefreshPendingKey,
                pendingJobActive = endRefreshJob?.isActive == true,
                lastFinishedKey = endRefreshFinishedKey,
                lastFinishedAtMs = endRefreshFinishedAtMs,
                nowMs = now,
            )
        ) {
            return
        }
        val wait = ListenPlaybackPolicy.endRefreshWaitMs(remaining) ?: return
        endRefreshJob?.cancel()
        endRefreshPendingKey = key
        endRefreshJob = scope.launch {
            try {
                delay(wait)
                refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            } finally {
                if (endRefreshPendingKey == key) {
                    endRefreshPendingKey = null
                    endRefreshFinishedKey = key
                    endRefreshFinishedAtMs = System.currentTimeMillis()
                }
            }
        }
    }

    private fun durationOf(uri: Uri): Long? = runCatching {
        MediaMetadataRetriever().use { retriever ->
            retriever.setDataSource(context, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
        }
    }.getOrNull()

    private fun durationOfBytes(bytes: ByteArray): Long? = runCatching {
        val tmp = java.io.File.createTempFile("listen-upload-", ".bin", context.cacheDir)
        try {
            tmp.writeBytes(bytes)
            MediaMetadataRetriever().use { retriever ->
                retriever.setDataSource(tmp.absolutePath)
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            }
        } finally {
            tmp.delete()
        }
    }.getOrNull()
}

private fun MediaMetadataRetriever.use(block: (MediaMetadataRetriever) -> Long?): Long? {
    try {
        return block(this)
    } finally {
        runCatching { release() }
    }
}

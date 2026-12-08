package com.example.musicplayer.ui

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.example.musicplayer.data.Playlist
import com.example.musicplayer.data.PlaylistRepository
import com.example.musicplayer.data.TrackOverrideStore
import com.example.musicplayer.model.Album
import com.example.musicplayer.model.Track
import com.example.musicplayer.playback.PlaybackService
import com.example.musicplayer.source.ImportedMusicSource
import com.example.musicplayer.source.LocalMusicSource
import com.example.musicplayer.source.MusicSource
import com.example.musicplayer.source.MusicSourceRegistry
import com.example.musicplayer.source.NeteaseCookieStore
import com.example.musicplayer.source.RemotePlaylist
import com.example.musicplayer.source.NeteaseMusicSource
import com.example.musicplayer.source.NeteaseQrLogin
import com.example.musicplayer.source.QqCookieStore
import com.example.musicplayer.source.QqMusicSource
import com.example.musicplayer.source.QrStatus
import com.example.musicplayer.update.UpdateChecker
import com.example.musicplayer.update.UpdateInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** 打开某张专辑时的弹窗内容。 */
data class AlbumDetail(
    val album: Album,
    val tracks: List<Track> = emptyList(),
    val isLoading: Boolean = false,
)

/** 用户选中待导入文件后，编辑弹窗用到的草稿。 */
data class ImportDraft(
    val uri: Uri,
    val suggestedTitle: String,
    val isVideo: Boolean,
)

/** 播放模式：顺序播放（整张列表循环）。 */
const val PLAY_MODE_SEQUENTIAL = 0

/** 播放模式：随机播放。 */
const val PLAY_MODE_SHUFFLE = 1

/** 播放模式：单曲循环。 */
const val PLAY_MODE_REPEAT_ONE = 2

data class PlayerUiState(
    val selectedTab: Int = 0,
    val query: String = "",
    val tracks: List<Track> = emptyList(),
    val albums: List<Album> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    /** 当前正在查看的歌单；为 null 时歌单页显示歌单列表。 */
    val openedPlaylistId: String? = null,
    val albumDetail: AlbumDetail? = null,
    /** 点了「添加」但还没选歌单的歌曲。 */
    val pendingAddTrack: Track? = null,
    /** 当前播放队列，与播放器里的媒体项一一对应。 */
    val queue: List<Track> = emptyList(),
    val queueIndex: Int = 0,
    val isLoading: Boolean = false,
    val currentTitle: String? = null,
    val currentArtist: String? = null,
    val isPlaying: Boolean = false,
    /** 当前播放位置，播放页的进度条用。 */
    val positionMs: Long = 0L,
    /** 当前歌曲总时长；播放器还没读出时用歌曲自带的时长兜底。 */
    val durationMs: Long = 0L,
    /** 播放模式：顺序 / 随机 / 单曲循环，见 [PLAY_MODE_SEQUENTIAL] 等常量。 */
    val playMode: Int = PLAY_MODE_SEQUENTIAL,
    val hasNeteaseCookie: Boolean = false,
    val neteaseNickname: String? = null,
    val cookieMessage: String = "",
    val neteaseQrContent: String? = null,
    val neteaseQrMessage: String = "",
    val hasQqCookie: Boolean = false,
    val qqLoggedIn: Boolean = false,
    val qqCookieMessage: String = "",
    /** 选好了文件、等待用户填写歌名/歌手/封面的草稿；为 null 时不显示编辑弹窗。 */
    val importDraft: ImportDraft? = null,
    /** 正在后台拷贝/转码，显示处理中弹窗。 */
    val importProcessing: Boolean = false,
    /** 导入完成后的提示（成功或失败），非 null 时显示结果弹窗。 */
    val importResult: String? = null,
    /** 「导入平台歌单」弹窗里，刚从平台拉到的歌单列表（还没导入）。 */
    val remotePlaylists: List<RemotePlaylist> = emptyList(),
    /** 正在拉取平台歌单列表。 */
    val remotePlaylistsLoading: Boolean = false,
    /** 拉取平台歌单失败的提示。 */
    val remotePlaylistsError: String? = null,
    /** 正在把选中的平台歌单导入到本地。 */
    val remotePlaylistImporting: Boolean = false,
    /** 平台歌单导入完成提示。 */
    val remotePlaylistImportResult: String? = null,
    /** 检查到的新版本；null 表示没有更新或不检查。 */
    val updateInfo: UpdateInfo? = null,
    /** 正在下载新版本 apk。 */
    val updateDownloading: Boolean = false,
    /** 更新失败提示。 */
    val updateMessage: String? = null,
) {
    val openedPlaylist: Playlist? get() = playlists.firstOrNull { it.id == openedPlaylistId }

    /** 当前播放的歌曲，队列为空时为 null。 */
    val currentTrack: Track? get() = queue.getOrNull(queueIndex)
}

class PlayerViewModel(application: Application) : AndroidViewModel(application) {

    /** 本地音源 + 在线音源，注册进全局表后播放服务也能解析。 */
    private val localSource = LocalMusicSource(application).also { MusicSourceRegistry.register(it) }
    private val neteaseSource = NeteaseMusicSource().also(MusicSourceRegistry::register)
    private val qqSource = QqMusicSource().also(MusicSourceRegistry::register)
    private val importedSource = ImportedMusicSource(application).also(MusicSourceRegistry::register)
    private val onlineSources = listOf(neteaseSource, qqSource)

    private val playlistRepository = PlaylistRepository(application)

    /** 本次运行已经重新检测过可播性的歌单，避免每次打开都重复请求。 */
    private val verifiedPlaylists = mutableSetOf<String>()

    /** 本地歌曲用户改过的歌名/歌手/封面。 */
    private val trackOverrides = TrackOverrideStore(application)

    private val _uiState = MutableStateFlow(PlayerUiState())
    val uiState: StateFlow<PlayerUiState> = _uiState.asStateFlow()

    private val controllerFuture = MediaController.Builder(
        application,
        SessionToken(application, ComponentName(application, PlaybackService::class.java)),
    ).buildAsync()

    private var controller: MediaController? = null

    private var searchJob: Job? = null

    private var qrJob: Job? = null

    /** 播放进度轮询任务。播放器不回调位置，界面靠它刷新。 */
    private var progressJob: Job? = null

    /** 封面预取任务：切歌时就开始下载，点开播放页不用再等网络。 */
    private var artworkJob: Job? = null

    /** 已经预取过的歌曲，避免同一首反复请求。 */
    private var prefetchedMediaId: String? = null

    private val qrLogin = NeteaseQrLogin()

    /** 连续失败计数：整轮都放不出来时停下来，避免无限跳歌。 */
    private var consecutiveErrors = 0

    /** 最近一次断流重试的歌曲，同一首只原地重试一次，再失败才跳歌。 */
    private var lastErrorMediaId: String? = null

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) {
                consecutiveErrors = 0
                lastErrorMediaId = null
            }
            updateNowPlaying()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            updateNowPlaying()
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            _uiState.update { it.copy(playMode = playModeOf(controller ?: return)) }
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            _uiState.update { it.copy(playMode = playModeOf(controller ?: return)) }
        }

        override fun onPlayerError(error: PlaybackException) {
            // 歌曲出错后播放器会回到 IDLE，必须重新 prepare 才会继续加载
            val mediaController = controller ?: return
            val failedId = mediaController.currentMediaItem?.mediaId
            // 播放中途断流（地址过期/网络抖动）时，清掉缓存地址、原地重试一次，用户基本无感知；
            // 同一首重试后仍然失败才按老逻辑跳下一首
            if (failedId != null && failedId != lastErrorMediaId) {
                lastErrorMediaId = failedId
                val parts = failedId.split("/")
                if (parts.size == 2) MusicSourceRegistry.evictCache(parts[0], parts[1])
                mediaController.seekTo(
                    mediaController.currentMediaItemIndex,
                    mediaController.currentPosition.coerceAtLeast(0L),
                )
                mediaController.prepare()
                mediaController.play()
                return
            }
            lastErrorMediaId = null
            consecutiveErrors++
            if (consecutiveErrors >= mediaController.mediaItemCount.coerceAtLeast(1)) {
                consecutiveErrors = 0
                mediaController.pause()
                return
            }
            if (mediaController.hasNextMediaItem()) {
                mediaController.seekToNextMediaItem()
                mediaController.prepare()
            } else {
                mediaController.pause()
            }
        }
    }

    init {
        NeteaseCookieStore.init(application)
        QqCookieStore.init(application)
        _uiState.update {
            it.copy(
                hasNeteaseCookie = NeteaseCookieStore.hasCookie,
                hasQqCookie = QqCookieStore.hasCookie,
                qqLoggedIn = QqCookieStore.isLoggedIn,
            )
        }
        if (NeteaseCookieStore.hasCookie) verifyNeteaseCookie()
        // 连接播放服务（异步），连上后才能控制播放
        controllerFuture.addListener(
            {
                runCatching { controllerFuture.get() }.onSuccess { mediaController ->
                    controller = mediaController
                    mediaController.addListener(playerListener)
                    startProgressTicker()
                    updateNowPlaying()
                }
            },
            ContextCompat.getMainExecutor(application),
        )
        // 歌单不依赖音乐权限，进页面就读出来
        viewModelScope.launch { refreshPlaylists() }
        // 启动时悄悄检查一次更新，有新版才弹窗
        checkForUpdate()
    }

    fun loadSongs() {
        if (_uiState.value.isLoading || _uiState.value.tracks.isNotEmpty()) return
        _uiState.update { it.copy(isLoading = true) }
        viewModelScope.launch {
            _uiState.update { it.copy(tracks = searchAll(""), isLoading = false) }
        }
    }

    // ===== 导入音乐 =====

    /** 用户从系统文件选择器挑了一个音频/视频，读出展示名并判断是不是视频。 */
    fun onFilePicked(uri: Uri) {
        viewModelScope.launch {
            val suggestedTitle = withContext(Dispatchers.IO) { importedSource.displayName(uri) }
            val isVideo = withContext(Dispatchers.IO) {
                getApplication<Application>().contentResolver.getType(uri)?.startsWith("video/") == true
            }
            _uiState.update {
                it.copy(importDraft = ImportDraft(uri, suggestedTitle, isVideo), importResult = null)
            }
        }
    }

    /** 编辑弹窗点「导入」：视频提取音轨，音频直接拷贝，全程在 IO 线程。 */
    fun confirmImport(title: String, artist: String, coverUri: Uri?) {
        val draft = _uiState.value.importDraft ?: return
        _uiState.update { it.copy(importProcessing = true, importResult = null, importDraft = null) }
        viewModelScope.launch {
            val outcome = runCatching {
                withContext(Dispatchers.IO) {
                    importedSource.import(draft.uri, title, artist, coverUri, draft.isVideo)
                }
            }
            outcome.onSuccess { track ->
                refreshLibrary()
                _uiState.update {
                    it.copy(importProcessing = false, importResult = "已导入：${track.title}")
                }
            }.onFailure { e ->
                _uiState.update {
                    it.copy(importProcessing = false, importResult = "导入失败：${e.message ?: "未知错误"}")
                }
            }
        }
    }

    fun dismissImport() {
        _uiState.update { it.copy(importDraft = null, importResult = null) }
    }

    /** 用当前关键词重新搜一遍，导入后让列表立刻看到新歌。 */
    private fun refreshLibrary() {
        viewModelScope.launch {
            val outcome = searchAllWithAlbums(_uiState.value.query)
            _uiState.update { it.copy(tracks = outcome.tracks, albums = outcome.albums) }
        }
    }

    /** 输入框变化时调用：稍等片刻再搜，避免每敲一个字就查一次媒体库和网络。 */
    fun onQueryChange(query: String) {
        _uiState.update { it.copy(query = query) }
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            delay(SEARCH_DEBOUNCE_MS)
            val outcome = searchAllWithAlbums(query)
            _uiState.update {
                it.copy(tracks = outcome.tracks, albums = outcome.albums)
            }
        }
    }

    private data class SearchOutcome(
        val tracks: List<Track> = emptyList(),
        val albums: List<Album> = emptyList(),
    )

    /**
     * 搜索结果分两部分：歌曲和专辑。
     * 专辑按专辑名搜索，点击后再现取曲目，避免一次请求拉一堆歌。
     */
    private suspend fun searchAllWithAlbums(query: String): SearchOutcome {
        val tracks = searchAll(query)
        if (query.isBlank()) return SearchOutcome(tracks = tracks)

        val albums = onlineSources.flatMap { source ->
            runCatching { source.searchAlbums(query) }.getOrElse { emptyList() }
        }
        return SearchOutcome(tracks, albums)
    }

    /** 空关键词只返回本地歌曲；有关键词时本地和在线结果混在一起，按相关度排序。 */
    private suspend fun searchAll(query: String): List<Track> {
        val localTracks = runCatching { localSource.search(query) }.getOrElse { emptyList() }
            .filterNot { trackOverrides.isHidden(it.mediaId) }
            .map { trackOverrides.apply(it) }
        val importedTracks = runCatching { importedSource.search(query) }.getOrElse { emptyList() }
        if (query.isBlank()) return localTracks + importedTracks
        val onlineTracks = onlineSources.flatMap { source ->
            runCatching { source.search(query) }.getOrElse { emptyList() }
        }
        // 结果不按平台分组：可播放的排在前面，再按与关键词的相似度，最后按热度
        return withContext(Dispatchers.Default) {
            (localTracks + importedTracks + onlineTracks)
                .map { track -> track to similarity(query, track) }
                .sortedWith(
                    compareByDescending<Pair<Track, Double>> { it.first.playable }
                        .thenByDescending { it.second }
                        .thenByDescending { it.first.popularity },
                )
                .map { it.first }
        }
    }

    /** 打开专辑：现取曲目，弹窗里可以整张播放或单曲添加。 */
    fun loadAlbum(album: Album) {
        _uiState.update { it.copy(albumDetail = AlbumDetail(album = album, isLoading = true)) }
        viewModelScope.launch {
            val tracks = withContext(Dispatchers.IO) {
                runCatching {
                    MusicSourceRegistry.get(album.platform)?.albumTracks(album.albumId)
                }.getOrNull().orEmpty()
            }
            _uiState.update { state ->
                // 期间可能已经换了专辑/关掉了弹窗，避免写回旧弹窗
                if (state.albumDetail?.album?.id != album.id) state
                else state.copy(albumDetail = AlbumDetail(album, tracks, isLoading = false))
            }
        }
    }

    fun closeAlbum() {
        _uiState.update { it.copy(albumDetail = null) }
    }

    /** 关键词与歌曲的相似度，0~1。歌名优先，歌手名命中稍降权，避免盖过歌名精确匹配。 */
    private fun similarity(query: String, track: Track): Double {
        val target = normalizeForSearch(query)
        if (target.isEmpty()) return 0.0
        return maxOf(
            matchScore(normalizeForSearch(track.title), target),
            matchScore(normalizeForSearch(track.artist), target) * ARTIST_WEIGHT,
        )
    }

    /** 去掉大小写、空格和常见标点，让「Shape of You」和「shapeofyou」算同一首。 */
    private fun normalizeForSearch(text: String): String = text.lowercase().replace(NON_WORD_REGEX, "")

    /** 精确 > 前缀 > 包含 > 拼写相近，四档分数不重叠，保证排序符合直觉。 */
    private fun matchScore(text: String, query: String): Double {
        if (text.isEmpty()) return 0.0
        val ratio = query.length.toDouble() / text.length
        return when {
            text == query -> EXACT_SCORE
            text.startsWith(query) -> PREFIX_BASE - PREFIX_RANGE * ratio
            text.contains(query) -> CONTAINS_BASE - CONTAINS_RANGE * ratio
            else -> {
                // 拼错一两个字符的歌名给个低分排在后面，而不是直接丢掉
                val distance = editDistance(text, query)
                val same = 1.0 - distance.toDouble() / maxOf(text.length, query.length)
                (same * FUZZY_WEIGHT).coerceIn(0.0, FUZZY_WEIGHT)
            }
        }
    }

    /** 标准编辑距离（动态规划），歌名不长，直接算不影响性能。 */
    private fun editDistance(a: String, b: String): Int {
        var previous = IntArray(b.length + 1) { it }
        var current = IntArray(b.length + 1)
        for (i in 1..a.length) {
            current[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = minOf(current[j - 1] + 1, previous[j] + 1, previous[j - 1] + cost)
            }
            val swap = previous
            previous = current
            current = swap
        }
        return previous[b.length]
    }

    fun selectTab(index: Int) {
        _uiState.update { it.copy(selectedTab = index) }
    }

    fun saveNeteaseCookie(raw: String) {
        NeteaseCookieStore.save(raw)
        val saved = NeteaseCookieStore.hasCookie
        _uiState.update {
            it.copy(
                hasNeteaseCookie = saved,
                neteaseNickname = null,
                cookieMessage = if (saved) "正在验证 Cookie…" else "",
            )
        }
        if (saved) verifyNeteaseCookie()
    }

    /** 保存后立刻问一次账号接口，确认这份 Cookie 真的还带着登录态。 */
    private fun verifyNeteaseCookie() {
        viewModelScope.launch {
            val nickname = withContext(Dispatchers.IO) {
                runCatching { neteaseSource.fetchNickname() }.getOrNull()
            }
            _uiState.update {
                it.copy(
                    neteaseNickname = nickname,
                    cookieMessage = if (nickname != null) {
                        "Cookie 有效，已登录：$nickname"
                    } else {
                        "Cookie 无效或已过期，会员曲目仍然不能播放，请重新复制"
                    },
                )
            }
        }
    }

    fun clearNeteaseCookie() {
        NeteaseCookieStore.clear()
        _uiState.update {
            it.copy(hasNeteaseCookie = false, neteaseNickname = null, cookieMessage = "")
        }
    }

    fun saveQqCookie(raw: String) {
        QqCookieStore.save(raw)
        val hasCookie = QqCookieStore.hasCookie
        val loggedIn = QqCookieStore.isLoggedIn
        _uiState.update {
            it.copy(
                hasQqCookie = hasCookie,
                qqLoggedIn = loggedIn,
                qqCookieMessage = when {
                    loggedIn -> "已登录 QQ 音乐（uin=${QqCookieStore.uin}），会员/已购曲目播放时生效"
                    hasCookie -> "Cookie 里没找到 uin/wxuin 或 qm_keyst，请复制 y.qq.com 的整段 Cookie"
                    else -> ""
                },
            )
        }
    }

    fun clearQqCookie() {
        QqCookieStore.clear()
        _uiState.update { it.copy(hasQqCookie = false, qqLoggedIn = false, qqCookieMessage = "") }
    }

    /** 申请二维码并开始轮询扫码结果，直到登录成功/过期/用户关掉弹窗。 */
    fun startNeteaseQrLogin() {
        qrJob?.cancel()
        _uiState.update { it.copy(neteaseQrContent = null, neteaseQrMessage = "正在获取二维码…") }
        qrJob = viewModelScope.launch {
            val key = runCatching {
                withContext(Dispatchers.IO) { qrLogin.requestKey() }
            }.getOrNull()
            if (key == null) {
                _uiState.update { it.copy(neteaseQrMessage = "获取二维码失败，请检查网络后点刷新") }
                return@launch
            }

            _uiState.update {
                it.copy(
                    neteaseQrContent = NeteaseQrLogin.qrContent(key),
                    neteaseQrMessage = "打开手机网易云，用「扫一扫」扫描二维码",
                )
            }

            while (isActive) {
                delay(POLL_INTERVAL_MS)
                val status = runCatching {
                    withContext(Dispatchers.IO) { qrLogin.poll(key) }
                }.getOrNull() ?: continue
                when (status) {
                    QrStatus.Waiting -> Unit

                    QrStatus.Scanned -> _uiState.update {
                        it.copy(neteaseQrMessage = "已扫码，请在手机上点「确认登录」")
                    }

                    QrStatus.Expired -> {
                        _uiState.update { it.copy(neteaseQrMessage = "二维码已过期，点「刷新二维码」重试") }
                        return@launch
                    }

                    is QrStatus.Success -> {
                        NeteaseCookieStore.save(status.cookie)
                        _uiState.update {
                            it.copy(
                                hasNeteaseCookie = true,
                                neteaseQrContent = null,
                                neteaseQrMessage = "登录成功，可以关闭窗口了",
                            )
                        }
                        return@launch
                    }

                    is QrStatus.Failed -> {
                        _uiState.update { it.copy(neteaseQrMessage = status.message) }
                        return@launch
                    }
                }
            }
        }
    }

    fun cancelNeteaseQrLogin() {
        qrJob?.cancel()
        qrJob = null
    }

    // ===== 多歌单 =====

    /** 点歌旁的「添加」：先记住这首歌，等用户选好歌单再写入。 */
    fun requestAdd(track: Track) {
        _uiState.update { it.copy(pendingAddTrack = track) }
    }

    fun dismissAdd() {
        _uiState.update { it.copy(pendingAddTrack = null) }
    }

    fun createPlaylist(name: String) {
        viewModelScope.launch {
            val pending = _uiState.value.pendingAddTrack
            val created = withContext(Dispatchers.IO) {
                val playlist = playlistRepository.create(name)
                if (pending != null) playlistRepository.addTrack(playlist.id, pending)
                playlist
            }
            refreshPlaylists()
            _uiState.update { state ->
                state.copy(
                    pendingAddTrack = null,
                    // 新建之后直接把用户带进这个歌单，方便确认歌曲已加入
                    openedPlaylistId = if (state.selectedTab == 1) created.id else state.openedPlaylistId,
                )
            }
        }
    }

    fun deletePlaylist(playlistId: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { playlistRepository.delete(playlistId) }
            refreshPlaylists()
            _uiState.update {
                if (it.openedPlaylistId == playlistId) it.copy(openedPlaylistId = null) else it
            }
        }
    }

    /** 改名 / 换封面。封面为 null 表示保持原样。 */
    fun updatePlaylist(playlistId: String, name: String, coverUri: String?) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                playlistRepository.rename(playlistId, name)
                if (coverUri != null) playlistRepository.updateCover(playlistId, coverUri)
            }
            refreshPlaylists()
        }
    }

    /**
     * 编辑本地/导入歌曲的歌名、歌手、封面。
     * 导入的歌曲直接改它的记录；本地歌曲存一份覆盖。歌单里的副本一起同步。
     */
    fun updateTrackMetadata(track: Track, title: String, artist: String, coverUri: String?) {
        viewModelScope.launch {
            val newArtwork = withContext(Dispatchers.IO) {
                when (track.platform) {
                    Track.PLATFORM_IMPORTED -> importedSource.updateMetadata(
                        platformId = track.platformId,
                        title = title,
                        artist = artist,
                        coverUri = coverUri?.let(Uri::parse),
                    )?.artworkUrl

                    Track.PLATFORM_LOCAL -> {
                        trackOverrides.save(track.mediaId, title, artist, coverUri)
                        coverUri ?: track.artworkUrl
                    }

                    else -> track.artworkUrl
                }
            }
            evictTrackArtwork(track.mediaId)
            withContext(Dispatchers.IO) {
                playlistRepository.updateTrackInfo(track.mediaId, title, artist, newArtwork)
            }
            refreshPlaylists()
            refreshLibrary()
        }
    }

    /**
     * 删除歌曲：导入的歌曲连文件一起删；
     * 本地歌曲只从 App 列表移除，不动手机里的文件。歌单里的引用一并清掉。
     */
    fun deleteTrack(track: Track) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                when (track.platform) {
                    Track.PLATFORM_IMPORTED -> importedSource.delete(track.platformId)
                    Track.PLATFORM_LOCAL -> trackOverrides.hide(track.mediaId)
                }
                playlistRepository.removeTrackEverywhere(track.mediaId)
            }
            evictTrackArtwork(track.mediaId)
            refreshPlaylists()
            refreshLibrary()
        }
    }

    fun openPlaylist(playlistId: String) {
        _uiState.update { it.copy(openedPlaylistId = playlistId) }
        verifyPlaylistPlayability(playlistId)
    }

    /**
     * 打开导入的 QQ 歌单时在后台重新检测一遍可播性。
     * 导入时的标记可能不准（有的版本 pay_play=0 但接口实际返回无权限），
     * 检测完刷新列表，不能播的会显示成灰色。
     */
    private fun verifyPlaylistPlayability(playlistId: String) {
        val playlist = _uiState.value.playlists.firstOrNull { it.id == playlistId } ?: return
        if (playlist.sourcePlatform != Track.PLATFORM_QQ) return
        if (playlist.tracks.isEmpty() || !verifiedPlaylists.add(playlistId)) return

        viewModelScope.launch {
            val result = runCatching {
                sourceForPlatform(Track.PLATFORM_QQ).checkPlayability(playlist.tracks)
            }.getOrElse {
                verifiedPlaylists.remove(playlistId)
                return@launch
            }
            if (result.isEmpty()) return@launch

            val playableByMediaId = playlist.tracks.associate { track ->
                track.mediaId to (result[track.platformId] ?: track.playable)
            }
            withContext(Dispatchers.IO) {
                playlistRepository.updatePlayable(playlistId, playableByMediaId)
            }
            refreshPlaylists()
        }
    }

    fun closePlaylist() {
        _uiState.update { it.copy(openedPlaylistId = null) }
    }

    /** 选定歌单后真正写入，并关闭选择弹窗。 */
    fun addToPlaylist(playlistId: String, track: Track) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { playlistRepository.addTrack(playlistId, track) }
            refreshPlaylists()
            _uiState.update { it.copy(pendingAddTrack = null) }
        }
    }

    fun removeFromPlaylist(playlistId: String, mediaId: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { playlistRepository.removeTrack(playlistId, mediaId) }
            refreshPlaylists()
        }
    }

    // ===== 导入平台歌单 =====

    /** 拉取指定平台当前账号的歌单列表，供用户挑选要导入哪些。 */
    fun loadRemotePlaylists(platform: String) {
        _uiState.update {
            it.copy(
                remotePlaylists = emptyList(),
                remotePlaylistsLoading = true,
                remotePlaylistsError = null,
                remotePlaylistImportResult = null,
            )
        }
        viewModelScope.launch {
            val source = sourceForPlatform(platform)
            val outcome = runCatching { source.fetchUserPlaylists() }
            outcome.onSuccess { list ->
                _uiState.update { it.copy(remotePlaylists = list, remotePlaylistsLoading = false) }
            }.onFailure { e ->
                _uiState.update {
                    it.copy(
                        remotePlaylistsLoading = false,
                        remotePlaylistsError = "拉取失败：${e.message ?: "未知错误"}",
                    )
                }
            }
        }
    }

    /** 把选中的平台歌单逐个建成本地歌单并拷入曲目。某个歌单失败不影响其余。 */
    fun importRemotePlaylists(platform: String, ids: List<String>) {
        if (ids.isEmpty()) return
        val available = _uiState.value.remotePlaylists.associateBy { it.id }
        _uiState.update { it.copy(remotePlaylistImporting = true, remotePlaylistImportResult = null) }
        viewModelScope.launch {
            val source = sourceForPlatform(platform)
            var importedPlaylists = 0
            var importedTracks = 0
            for (id in ids) {
                val remote = available[id] ?: continue
                runCatching {
                    val tracks = withContext(Dispatchers.IO) { source.fetchPlaylistTracks(id) }
                    val added = withContext(Dispatchers.IO) {
                        val created = playlistRepository.create(remote.name, platform, remote.id)
                        playlistRepository.addTracks(created.id, tracks)
                    }
                    importedPlaylists++
                    importedTracks += added
                }
            }
            refreshPlaylists()
            _uiState.update {
                it.copy(
                    remotePlaylistImporting = false,
                    remotePlaylistImportResult = "已导入 $importedPlaylists 个歌单，共 $importedTracks 首",
                )
            }
        }
    }

    fun dismissRemotePlaylistPicker() {
        _uiState.update {
            it.copy(
                remotePlaylists = emptyList(),
                remotePlaylistsLoading = false,
                remotePlaylistsError = null,
                remotePlaylistImporting = false,
                remotePlaylistImportResult = null,
            )
        }
    }

    // ===== 应用内更新 =====

    /** 检查 GitHub Releases 是否有新版本，有才更新状态触发弹窗。 */
    fun checkForUpdate() {
        viewModelScope.launch {
            val info = UpdateChecker.check() ?: return@launch
            _uiState.update { it.copy(updateInfo = info) }
        }
    }

    fun dismissUpdate() {
        _uiState.update { it.copy(updateInfo = null, updateMessage = null) }
    }

    /** 下载新版本并调起系统安装器。 */
    fun downloadAndInstallUpdate() {
        val info = _uiState.value.updateInfo ?: return
        if (_uiState.value.updateDownloading) return
        _uiState.update { it.copy(updateDownloading = true, updateMessage = null) }
        viewModelScope.launch {
            val outcome = runCatching {
                val app = getApplication<Application>()
                val file = UpdateChecker.download(
                    apkUrl = info.apkUrl,
                    destFile = File(app.cacheDir, "updates/app-update.apk"),
                )
                installApk(app, file)
            }
            _uiState.update {
                it.copy(
                    updateDownloading = false,
                    updateMessage = outcome.exceptionOrNull()?.let { e ->
                        "更新失败：${e.message ?: "未知错误"}"
                    },
                )
            }
        }
    }

    private fun installApk(context: Application, file: File) {
        // Android 8+ 需要用户允许「安装未知应用」，没开就先把设置页打开
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                    .setData(Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            throw IllegalStateException("请先允许「安装未知应用」，再点一次更新")
        }
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file,
        )
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    private fun sourceForPlatform(platform: String): MusicSource = when (platform) {
        Track.PLATFORM_NETEASE -> neteaseSource
        Track.PLATFORM_QQ -> qqSource
        else -> throw IllegalArgumentException("不支持的平台：$platform")
    }

    private suspend fun refreshPlaylists() {
        val playlists = withContext(Dispatchers.IO) { playlistRepository.load() }
        _uiState.update { state ->
            state.copy(
                playlists = playlists,
                // 歌单被删掉后自动退回歌单列表
                openedPlaylistId = state.openedPlaylistId?.takeIf { id ->
                    playlists.any { it.id == id }
                },
            )
        }
    }

    // ===== 播放与队列 =====

    /** 搜索页点歌：只放这一首，队列里也就只有它。 */
    fun playSingle(track: Track) {
        play(listOf(track), 0)
    }

    fun play(tracks: List<Track>, index: Int) {
        val mediaController = controller ?: return
        if (tracks.isEmpty() || index !in tracks.indices) return

        // 沿用用户当前选择的播放模式（顺序/随机/单曲循环）
        applyPlayMode(mediaController, _uiState.value.playMode)

        // 把曲目信息交给音源：QQ 上有些版本取不到地址，音源会按歌名找可播版本
        tracks.forEach { MusicSourceRegistry.get(it.platform)?.rememberTrack(it) }

        // 整张列表一次性交给播放器，这样一首放完会自动接下一首（顺序连播）
        val items = tracks.map { it.toMediaItem() }
        mediaController.setMediaItems(items, index, 0L)
        mediaController.prepare()
        mediaController.play()
        _uiState.update {
            it.copy(
                queue = tracks,
                queueIndex = mediaController.currentMediaItemIndex.coerceAtLeast(0),
                playMode = playModeOf(mediaController),
            )
        }
    }

    /** 播放队列面板里点某一首：直接跳过去播。 */
    fun selectQueueItem(index: Int) {
        val mediaController = controller ?: return
        if (index !in 0 until mediaController.mediaItemCount) return
        mediaController.seekTo(index, 0L)
        if (mediaController.playbackState == Player.STATE_IDLE) mediaController.prepare()
        mediaController.play()
        _uiState.update { it.copy(queueIndex = index) }
    }

    /** 进度条拖动结束后跳转到指定位置。 */
    fun seekTo(positionMs: Long) {
        val mediaController = controller ?: return
        val target = positionMs.coerceAtLeast(0L)
        mediaController.seekTo(target)
        _uiState.update { it.copy(positionMs = target) }
    }

    /**
     * 上一首：已经播了一会儿就先回到本首开头（和常见音乐播放器一致），
     * 刚开头才真正切到上一首。
     */
    fun playPrevious() {
        val mediaController = controller ?: return
        if (mediaController.currentPosition > PREVIOUS_RESTART_MS ||
            !mediaController.hasPreviousMediaItem()
        ) {
            mediaController.seekTo(0L)
        } else {
            mediaController.seekToPreviousMediaItem()
        }
        if (mediaController.playbackState == Player.STATE_IDLE) mediaController.prepare()
        updateProgress(mediaController)
    }

    /** 播放队列面板里点某一首右边的 ×：只从队列里移除，不影响歌单本身。 */
    fun removeFromQueue(index: Int) {
        val mediaController = controller ?: return
        if (index !in 0 until mediaController.mediaItemCount) return
        mediaController.removeMediaItem(index)
        _uiState.update { state ->
            state.copy(
                queue = state.queue.filterIndexed { i, _ -> i != index },
                queueIndex = mediaController.currentMediaItemIndex.coerceAtLeast(0),
            )
        }
    }

    private fun Track.toMediaItem(): MediaItem = MediaItem.Builder()
        .setMediaId(mediaId)
        // 这里只放虚拟地址，真实地址由播放服务在加载时解析
        .setUri(aggregatorUri)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(artist)
                .setAlbumTitle(album)
                .setDurationMs(durationMs)
                .setArtworkUri(artworkUrl?.let(Uri::parse))
                .build(),
        )
        .build()

    fun togglePlayPause() {
        val mediaController = controller ?: return
        if (mediaController.isPlaying) {
            mediaController.pause()
        } else {
            if (mediaController.playbackState == Player.STATE_IDLE) {
                mediaController.prepare()
            }
            mediaController.play()
        }
    }

    fun playNext() {
        controller?.seekToNextMediaItem()
    }

    /** 按「顺序 → 随机 → 单曲循环」轮换播放模式。 */
    fun cyclePlayMode() {
        val mediaController = controller ?: return
        val next = when (_uiState.value.playMode) {
            PLAY_MODE_SEQUENTIAL -> PLAY_MODE_SHUFFLE
            PLAY_MODE_SHUFFLE -> PLAY_MODE_REPEAT_ONE
            else -> PLAY_MODE_SEQUENTIAL
        }
        applyPlayMode(mediaController, next)
        _uiState.update { it.copy(playMode = next) }
    }

    /** 把三种播放模式翻译成播放器实际的 shuffle / repeat 设置。 */
    private fun applyPlayMode(mediaController: Player, mode: Int) {
        when (mode) {
            PLAY_MODE_SHUFFLE -> {
                mediaController.shuffleModeEnabled = true
                mediaController.repeatMode = Player.REPEAT_MODE_ALL
            }
            PLAY_MODE_REPEAT_ONE -> {
                mediaController.shuffleModeEnabled = false
                mediaController.repeatMode = Player.REPEAT_MODE_ONE
            }
            else -> {
                mediaController.shuffleModeEnabled = false
                mediaController.repeatMode = Player.REPEAT_MODE_ALL
            }
        }
    }

    /** 反过来从播放器状态推断当前模式。 */
    private fun playModeOf(mediaController: Player): Int = when {
        mediaController.repeatMode == Player.REPEAT_MODE_ONE -> PLAY_MODE_REPEAT_ONE
        mediaController.shuffleModeEnabled -> PLAY_MODE_SHUFFLE
        else -> PLAY_MODE_SEQUENTIAL
    }

    private fun updateNowPlaying() {
        val mediaController = controller ?: return
        val metadata = mediaController.currentMediaItem?.mediaMetadata
        _uiState.update {
            it.copy(
                currentTitle = metadata?.title?.toString(),
                currentArtist = metadata?.artist?.toString(),
                isPlaying = mediaController.isPlaying,
                queueIndex = mediaController.currentMediaItemIndex.coerceAtLeast(0),
                playMode = playModeOf(mediaController),
            )
        }
        updateProgress(mediaController)
        prefetchArtwork()
    }

    /**
     * 当前歌曲的封面提前下载到内存缓存。
     * 歌单里的老条目没有封面地址，这时候还要现查一次接口，预取能把这部分耗时藏起来。
     */
    private fun prefetchArtwork() {
        val track = _uiState.value.currentTrack ?: return
        if (track.mediaId == prefetchedMediaId) return
        prefetchedMediaId = track.mediaId
        artworkJob?.cancel()
        artworkJob = viewModelScope.launch(Dispatchers.IO) {
            loadArtwork(getApplication(), track)
        }
    }

    /** 定时读播放器状态。播放页收起后也继续跑，保证底部播放条的状态一致。 */
    private fun startProgressTicker() {
        progressJob?.cancel()
        progressJob = viewModelScope.launch {
            while (isActive) {
                val mediaController = controller ?: break
                updateProgress(mediaController)
                delay(PROGRESS_INTERVAL_MS)
            }
        }
    }

    private fun updateProgress(mediaController: MediaController) {
        val duration = mediaController.duration.takeIf { it > 0L }
            ?: _uiState.value.currentTrack?.durationMs
            ?: 0L
        _uiState.update {
            it.copy(
                positionMs = mediaController.currentPosition.coerceAtLeast(0L),
                durationMs = duration,
            )
        }
    }

    override fun onCleared() {
        progressJob?.cancel()
        artworkJob?.cancel()
        controller?.removeListener(playerListener)
        controller = null
        MediaController.releaseFuture(controllerFuture)
        super.onCleared()
    }

    companion object {
        private const val SEARCH_DEBOUNCE_MS = 300L
        private const val POLL_INTERVAL_MS = 2_000L
        private const val PROGRESS_INTERVAL_MS = 500L

        /** 播了 3 秒以上按「上一首」回到本首开头，刚开头才真的切歌。 */
        private const val PREVIOUS_RESTART_MS = 3_000L
        /** 歌手名命中的权重，比歌名低一点。 */
        private const val ARTIST_WEIGHT = 0.9
        private const val EXACT_SCORE = 1.0
        private const val PREFIX_BASE = 0.95
        private const val PREFIX_RANGE = 0.05
        private const val CONTAINS_BASE = 0.80
        private const val CONTAINS_RANGE = 0.05
        private const val FUZZY_WEIGHT = 0.6

        private val NON_WORD_REGEX = Regex("[\\s\\-_/\\\\()（）\\[\\]【】·.,'\"!?&+]")
    }
}

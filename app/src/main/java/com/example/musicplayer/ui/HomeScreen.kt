package com.example.musicplayer.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.musicplayer.data.Playlist
import com.example.musicplayer.model.Album
import com.example.musicplayer.model.Track
import com.example.musicplayer.source.RemotePlaylist
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter

@Composable
fun HomeScreen(viewModel: PlayerViewModel = viewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var hasAudioPermission by remember { mutableStateOf(hasAudioPermission(context)) }
    var showCookieDialog by remember { mutableStateOf(false) }
    var showQqDialog by remember { mutableStateOf(false) }
    var showImportPlaylists by remember { mutableStateOf(false) }
    // 是否正在显示网易云的 App 内网页登录
    var showWebLogin by remember { mutableStateOf(false) }
    // 底部播放条的「列表」按钮，展开当前播放队列
    var showQueue by remember { mutableStateOf(false) }
    // 点底部播放条展开的全屏播放页
    var showPlayer by remember { mutableStateOf(false) }
    // 正在编辑（改名/换封面）的歌单
    var editingPlaylist by remember { mutableStateOf<Playlist?>(null) }
    // 正在编辑（歌名/歌手/封面）的本地或导入歌曲
    var editingTrack by remember { mutableStateOf<Track?>(null) }

    // 播放器里没有歌了（队列被清空）就自动收起播放页
    LaunchedEffect(state.currentTitle) {
        if (state.currentTitle == null) showPlayer = false
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        hasAudioPermission = hasAudioPermission(context)
    }

    // 挑一个音频或视频文件导入；挑完交给 ViewModel 读出展示名并弹编辑窗
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.onFilePicked(uri)
    }

    LaunchedEffect(Unit) {
        if (!hasAudioPermission) {
            permissionLauncher.launch(requiredPermissions())
        }
    }

    LaunchedEffect(hasAudioPermission) {
        if (hasAudioPermission) {
            viewModel.loadSongs()
        }
    }

    Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "我的音乐库",
                        style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { showCookieDialog = true }) {
                        Text(
                            when {
                                state.neteaseNickname != null -> "网易云：${state.neteaseNickname}"
                                state.hasNeteaseCookie -> "网易云（Cookie 无效）"
                                else -> "网易云登录"
                            },
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                    TextButton(onClick = { showQqDialog = true }) {
                        Text(
                            when {
                                state.qqLoggedIn -> "QQ音乐：已登录"
                                state.hasQqCookie -> "QQ音乐（Cookie 无效）"
                                else -> "QQ音乐登录"
                            },
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
                PrimaryTabRow(selectedTabIndex = state.selectedTab) {
                    Tab(
                        selected = state.selectedTab == 0,
                        onClick = { viewModel.selectTab(0) },
                        text = { Text("音乐库") },
                    )
                    Tab(
                        selected = state.selectedTab == 1,
                        onClick = { viewModel.selectTab(1) },
                        text = { Text("我的歌单 (${state.playlists.size})") },
                    )
                }

                Box(modifier = Modifier.weight(1f)) {
                    if (state.selectedTab == 0) {
                        LibraryTab(
                            state = state,
                            hasAudioPermission = hasAudioPermission,
                            onQueryChange = viewModel::onQueryChange,
                            onRequestPermission = { permissionLauncher.launch(requiredPermissions()) },
                            onPlay = viewModel::playSingle,
                            onAdd = viewModel::requestAdd,
                            onEditTrack = { editingTrack = it },
                            onOpenAlbum = viewModel::loadAlbum,
                            onImport = { filePicker.launch(arrayOf("audio/*", "video/*")) },
                        )
                    } else {
                        PlaylistTab(
                            state = state,
                            onOpenPlaylist = viewModel::openPlaylist,
                            onClosePlaylist = viewModel::closePlaylist,
                            onCreatePlaylist = viewModel::createPlaylist,
                            onDeletePlaylist = viewModel::deletePlaylist,
                            onEditPlaylist = { editingPlaylist = it },
                            onPlay = { tracks, index -> viewModel.play(tracks, index) },
                            onRemove = viewModel::removeFromPlaylist,
                            onImportPlaylists = { showImportPlaylists = true },
                        )
                    }
                }

                NowPlayingBar(
                    state = state,
                    onTogglePlayPause = viewModel::togglePlayPause,
                    onNext = viewModel::playNext,
                    onCyclePlayMode = viewModel::cyclePlayMode,
                    onShowQueue = { showQueue = true },
                    onOpenPlayer = { showPlayer = true },
                )
            }

            AnimatedVisibility(
                visible = showPlayer && state.currentTitle != null,
                enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
                exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(),
            ) {
                PlayerScreen(
                    state = state,
                    onClose = { showPlayer = false },
                    onTogglePlayPause = viewModel::togglePlayPause,
                    onPrevious = viewModel::playPrevious,
                    onNext = viewModel::playNext,
                    onCyclePlayMode = viewModel::cyclePlayMode,
                    onSeek = viewModel::seekTo,
                    onShowQueue = { showQueue = true },
                )
            }
        }
    }

    if (showCookieDialog) {
        NeteaseLoginDialog(
            hasCookie = state.hasNeteaseCookie,
            cookieMessage = state.cookieMessage,
            qrContent = state.neteaseQrContent,
            qrMessage = state.neteaseQrMessage,
            onStartQr = viewModel::startNeteaseQrLogin,
            onCancelQr = viewModel::cancelNeteaseQrLogin,
            onSave = viewModel::saveNeteaseCookie,
            onClear = viewModel::clearNeteaseCookie,
            onWebLogin = {
                showCookieDialog = false
                showWebLogin = true
            },
            onDismiss = { showCookieDialog = false },
        )
    }

    if (showQqDialog) {
        QqLoginDialog(
            hasCookie = state.hasQqCookie,
            cookieMessage = state.qqCookieMessage,
            onSave = viewModel::saveQqCookie,
            onClear = viewModel::clearQqCookie,
            onDismiss = { showQqDialog = false },
        )
    }

    if (showWebLogin) {
        WebLoginDialog(
            title = "登录网易云音乐",
            // 桌面版在窄视口里内容区会被脚本判成空白，用移动版登录页
            url = "https://y.music.163.com/m/login",
            cookieUrls = listOf("https://music.163.com", "https://y.music.163.com"),
            desktopUserAgent = false,
            requiredCookieKey = "MUSIC_U",
            onDone = { cookie ->
                viewModel.saveNeteaseCookie(cookie)
                showWebLogin = false
                // 回到原来的登录弹窗看校验结果
                showCookieDialog = true
            },
            onDismiss = {
                showWebLogin = false
                showCookieDialog = true
            },
        )
    }

    // 选歌单：把刚才点「添加」的那首歌放进指定歌单，也可以现建一个
    state.pendingAddTrack?.let { track ->
        AddToPlaylistDialog(
            track = track,
            playlists = state.playlists,
            onPick = { playlistId -> viewModel.addToPlaylist(playlistId, track) },
            onCreateAndAdd = { name -> viewModel.createPlaylist(name) },
            onDismiss = viewModel::dismissAdd,
        )
    }

    // 专辑曲目：整张播放或单曲添加
    state.albumDetail?.let { detail ->
        AlbumDetailSheet(
            detail = detail,
            onPlayAll = { index -> viewModel.play(detail.tracks, index) },
            onAdd = viewModel::requestAdd,
            onDismiss = viewModel::closeAlbum,
        )
    }

    // 导入音乐：选完文件后编辑元数据，处理中/完成显示结果
    state.importDraft?.let { draft ->
        ImportEditDialog(
            draft = draft,
            onConfirm = viewModel::confirmImport,
            onDismiss = viewModel::dismissImport,
        )
    }
    if (state.importProcessing || state.importResult != null) {
        ImportResultDialog(
            processing = state.importProcessing,
            result = state.importResult,
            onDismiss = viewModel::dismissImport,
        )
    }

    if (showImportPlaylists) {
        ImportPlaylistsDialog(
            state = state,
            onDismiss = {
                showImportPlaylists = false
                viewModel.dismissRemotePlaylistPicker()
            },
            onLoad = viewModel::loadRemotePlaylists,
            onImport = viewModel::importRemotePlaylists,
            onOpenNeteaseLogin = {
                showImportPlaylists = false
                showCookieDialog = true
            },
            onOpenQqLogin = {
                showImportPlaylists = false
                showQqDialog = true
            },
        )
    }

    editingPlaylist?.let { playlist ->
        EditPlaylistDialog(
            playlist = playlist,
            onSave = { name, coverUri ->
                viewModel.updatePlaylist(playlist.id, name, coverUri)
                editingPlaylist = null
            },
            onDismiss = { editingPlaylist = null },
        )
    }

    editingTrack?.let { track ->
        EditTrackDialog(
            track = track,
            onSave = { title, artist, coverUri ->
                viewModel.updateTrackMetadata(track, title, artist, coverUri)
                editingTrack = null
            },
            onDelete = {
                viewModel.deleteTrack(track)
                editingTrack = null
            },
            onDismiss = { editingTrack = null },
        )
    }

    state.updateInfo?.let { info ->
        UpdateDialog(
            versionName = info.versionName,
            notes = info.notes,
            downloading = state.updateDownloading,
            message = state.updateMessage,
            onUpdate = viewModel::downloadAndInstallUpdate,
            onDismiss = viewModel::dismissUpdate,
        )
    }

    if (showQueue) {
        QueueSheet(
            state = state,
            onSelect = { index ->
                viewModel.selectQueueItem(index)
                showQueue = false
            },
            onRemove = viewModel::removeFromQueue,
            onDismiss = { showQueue = false },
        )
    }
}

/** QQ 音乐登录：QQ 的网页登录只支持扫码且限制内嵌浏览器，所以只能手动粘贴 Cookie。 */
@Composable
private fun QqLoginDialog(
    hasCookie: Boolean,
    cookieMessage: String,
    onSave: (String) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("QQ 音乐登录") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    style = MaterialTheme.typography.bodySmall,
                    text = "1. 电脑浏览器打开 y.qq.com，扫码登录（QQ/微信都行）\n" +
                        "2. F12 → Network → F5 刷新 → 点第一条请求\n" +
                        "3. 右侧 Headers → Request Headers → 右键 Cookie 那一行「Copy value」\n" +
                        "4. 复制到下面（手机输入框里长按可直接粘贴整段）\n" +
                        "Cookie 里要有 qm_keyst；QQ 登录有 uin，微信登录有 wxuin。\n" +
                        "登录后按你账号的会员/单曲购买权益取地址；没会员时免费曲目照常播放。",
                )
                Spacer(modifier = Modifier.height(8.dp))
                if (cookieMessage.isNotEmpty()) {
                    Text(
                        text = cookieMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (cookieMessage.startsWith("已登录")) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 100.dp),
                    placeholder = { Text("uin=o0123456789; qm_keyst=...") },
                    maxLines = 5,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(text)
                    onDismiss()
                },
                enabled = text.isNotBlank(),
            ) {
                Text("保存 Cookie")
            }
        },
        dismissButton = {
            Row {
                if (hasCookie) {
                    TextButton(
                        onClick = {
                            onClear()
                            onDismiss()
                        },
                    ) {
                        Text("退出登录")
                    }
                }
                TextButton(onClick = onDismiss) { Text("关闭") }
            }
        },
    )
}

@Composable
private fun NeteaseLoginDialog(
    hasCookie: Boolean,
    cookieMessage: String,
    qrContent: String?,
    qrMessage: String,
    onStartQr: () -> Unit,
    onCancelQr: () -> Unit,
    onSave: (String) -> Unit,
    onClear: () -> Unit,
    onWebLogin: () -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf("") }
    var showManual by remember { mutableStateOf(false) }
    val qrBitmap = remember(qrContent) { qrContent?.let { generateQrBitmap(it) } }

    LaunchedEffect(Unit) { onStartQr() }
    DisposableEffect(Unit) {
        onDispose { onCancelQr() }
    }

    AlertDialog(
        onDismissRequest = {
            onCancelQr()
            onDismiss()
        },
        title = { Text("网易云登录") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Button(
                    onClick = onWebLogin,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("在 App 内登录（推荐）")
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    style = MaterialTheme.typography.bodySmall,
                    text = "网页登录就在这个 App 里进行，登录态与电脑浏览器完全独立，" +
                        "电脑退出登录不会影响它。\n" +
                        "下面的扫码和粘贴只在网页登录被拦时用。",
                )
                Spacer(modifier = Modifier.height(8.dp))
                qrBitmap?.let { bitmap ->
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = "网易云登录二维码",
                        modifier = Modifier
                            .size(220.dp)
                            .align(Alignment.CenterHorizontally),
                    )
                }
                Text(
                    text = qrMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (cookieMessage.isNotEmpty()) {
                    Text(
                        text = cookieMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (cookieMessage.startsWith("Cookie 有效")) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                    )
                }
                TextButton(onClick = onStartQr) { Text("刷新二维码") }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                TextButton(onClick = { showManual = !showManual }) {
                    Text(if (showManual) "收起手动粘贴" else "扫码不方便？手动粘贴 Cookie")
                }
                if (showManual) {
                    Text(
                        style = MaterialTheme.typography.bodySmall,
                        text = "1. 电脑浏览器（Chrome/Edge）打开 music.163.com\n" +
                            "2. 点「登录」→「二维码登录」，用手机网易云 App 扫码确认\n" +
                            "3. 登录后按 F12 → Application → Cookies → music.163.com " +
                            "→ 复制 MUSIC_U 的值（或整段 Cookie）粘到这里",
                    )
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 80.dp),
                        placeholder = { Text("MUSIC_U=...") },
                        maxLines = 4,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(text)
                    onDismiss()
                },
                enabled = text.isNotBlank(),
            ) {
                Text("保存粘贴的 Cookie")
            }
        },
        dismissButton = {
            Row {
                if (hasCookie) {
                    TextButton(
                        onClick = {
                            onClear()
                            onDismiss()
                        },
                    ) {
                        Text("退出登录")
                    }
                }
                TextButton(
                    onClick = {
                        onCancelQr()
                        onDismiss()
                    },
                ) {
                    Text("关闭")
                }
            }
        },
    )
}

/** 用 ZXing 把登录链接画成二维码位图，交给 Compose 的 Image 显示。 */
private fun generateQrBitmap(content: String, size: Int = 512): Bitmap {
    val hints = mapOf(
        EncodeHintType.CHARACTER_SET to "UTF-8",
        EncodeHintType.MARGIN to 1,
    )
    val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size, hints)
    val pixels = IntArray(size * size)
    for (y in 0 until size) {
        for (x in 0 until size) {
            pixels[y * size + x] = if (matrix[x, y]) AndroidColor.BLACK else AndroidColor.WHITE
        }
    }
    return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
}

@Composable
private fun LibraryTab(
    state: PlayerUiState,
    hasAudioPermission: Boolean,
    onQueryChange: (String) -> Unit,
    onRequestPermission: () -> Unit,
    onPlay: (Track) -> Unit,
    onAdd: (Track) -> Unit,
    onEditTrack: (Track) -> Unit,
    onOpenAlbum: (Album) -> Unit,
    onImport: () -> Unit,
) {
    val listState = rememberLazyListState()
    // 专辑默认折叠成一行标题，点标题才展开
    var albumsExpanded by remember { mutableStateOf(false) }
    // 列表按 key 保持滚动位置，专辑到达或展开时内容插到顶部，需要主动回到顶部才看得到
    LaunchedEffect(state.albums, albumsExpanded) {
        if (state.albums.isNotEmpty()) listState.scrollToItem(0)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "共 ${state.tracks.size} 首",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Button(onClick = onImport) { Text("导入") }
        }
        OutlinedTextField(
            value = state.query,
            onValueChange = onQueryChange,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            placeholder = { Text("搜索歌曲、歌手、专辑") },
            trailingIcon = {
                if (state.query.isNotEmpty()) {
                    TextButton(onClick = { onQueryChange("") }) {
                        Text("清除")
                    }
                }
            },
            singleLine = true,
        )
        Spacer(modifier = Modifier.height(8.dp))

        Box(modifier = Modifier.weight(1f)) {
            when {
                !hasAudioPermission -> PermissionHint(onRequest = onRequestPermission)

                state.isLoading -> CircularProgressIndicator(
                    modifier = Modifier.align(Alignment.Center),
                )

                state.tracks.isEmpty() && state.albums.isEmpty() ->
                    EmptyHint(query = state.query)

                else -> LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                    // 专辑折叠块放在最上面，展开后点进去看曲目
                    if (state.albums.isNotEmpty()) {
                        item(key = "album-header") {
                            SectionHeader(
                                text = "专辑（${state.albums.size}）",
                                action = if (albumsExpanded) "收起" else "展开",
                                onClick = { albumsExpanded = !albumsExpanded },
                            )
                        }
                        if (albumsExpanded) {
                            items(state.albums, key = { "album-${it.id}" }) { album ->
                                AlbumRow(album = album, onClick = { onOpenAlbum(album) })
                                HorizontalDivider(
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                    color = MaterialTheme.colorScheme.outlineVariant,
                                )
                            }
                        }
                    }
                    if (state.tracks.isNotEmpty()) {
                        item(key = "track-header") {
                            SectionHeader("歌曲（${state.tracks.size}）")
                        }
                        items(state.tracks, key = { "track-${it.mediaId}" }) { track ->
                            TrackRow(
                                track = track,
                                onClick = { onPlay(track) },
                                trailing = {
                                    // 本地和导入的歌曲可以自己改名/歌手/封面
                                    if (track.platform == Track.PLATFORM_LOCAL ||
                                        track.platform == Track.PLATFORM_IMPORTED
                                    ) {
                                        TextButton(onClick = { onEditTrack(track) }) {
                                            Text("编辑")
                                        }
                                    }
                                    TextButton(onClick = { onAdd(track) }) {
                                        Text("+", style = MaterialTheme.typography.titleLarge)
                                    }
                                },
                            )
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 16.dp),
                                color = MaterialTheme.colorScheme.outlineVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(
    text: String,
    action: String? = null,
    onClick: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f),
        )
        if (action != null) {
            Text(
                text = action,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun AlbumRow(album: Album, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = album.name,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${platformLabel(album.platform)}${album.artist} · " +
                    "${album.songCount} 首",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        TextButton(onClick = onClick) { Text("查看") }
    }
}

/** 歌单 Tab：没打开歌单时显示歌单列表，打开后显示歌单里的歌曲。 */
@Composable
private fun PlaylistTab(
    state: PlayerUiState,
    onOpenPlaylist: (String) -> Unit,
    onClosePlaylist: () -> Unit,
    onCreatePlaylist: (String) -> Unit,
    onDeletePlaylist: (String) -> Unit,
    onEditPlaylist: (Playlist) -> Unit,
    onPlay: (List<Track>, Int) -> Unit,
    onRemove: (String, String) -> Unit,
    onImportPlaylists: () -> Unit,
) {
    val opened = state.openedPlaylist
    if (opened == null) {
        PlaylistList(
            playlists = state.playlists,
            onOpen = onOpenPlaylist,
            onCreate = onCreatePlaylist,
            onDelete = onDeletePlaylist,
            onEdit = onEditPlaylist,
            onImport = onImportPlaylists,
        )
    } else {
        PlaylistDetail(
            playlist = opened,
            onBack = onClosePlaylist,
            onPlay = onPlay,
            onRemove = { track -> onRemove(opened.id, track.mediaId) },
            onDelete = { onDeletePlaylist(opened.id) },
        )
    }
}

@Composable
private fun PlaylistList(
    playlists: List<Playlist>,
    onOpen: (String) -> Unit,
    onCreate: (String) -> Unit,
    onDelete: (String) -> Unit,
    onEdit: (Playlist) -> Unit,
    onImport: () -> Unit,
) {
    var showCreate by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "共 ${playlists.size} 个歌单",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Button(onClick = { showCreate = true }) { Text("新建歌单") }
            TextButton(onClick = onImport, modifier = Modifier.padding(start = 4.dp)) { Text("导入歌单") }
        }

        if (playlists.isEmpty()) {
            EmptyPlaylistHint()
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(playlists, key = { it.id }) { playlist ->
                    PlaylistRow(
                        playlist = playlist,
                        onOpen = { onOpen(playlist.id) },
                        onEdit = { onEdit(playlist) },
                        onDelete = { onDelete(playlist.id) },
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = MaterialTheme.colorScheme.outlineVariant,
                    )
                }
            }
        }
    }

    if (showCreate) {
        AlertDialog(
            onDismissRequest = {
                showCreate = false
                name = ""
            },
            title = { Text("新建歌单") },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("歌单名字") },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onCreate(name)
                        showCreate = false
                        name = ""
                    },
                    enabled = name.isNotBlank(),
                ) {
                    Text("创建")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showCreate = false
                        name = ""
                    },
                ) {
                    Text("取消")
                }
            },
        )
    }
}

/**
 * 导入平台歌单弹窗：先选平台（没登录就引导去登录），拉到歌单后可多选，
 * 确认后把选中的歌单逐个建成本地歌单并拷入曲目。
 */
@Composable
private fun ImportPlaylistsDialog(
    state: PlayerUiState,
    onDismiss: () -> Unit,
    onLoad: (String) -> Unit,
    onImport: (String, List<String>) -> Unit,
    onOpenNeteaseLogin: () -> Unit,
    onOpenQqLogin: () -> Unit,
) {
    // 切平台或重新打开时，选择状态会跟着重置
    var selectedIds by remember(state.remotePlaylists.firstOrNull()?.platform) {
        mutableStateOf(setOf<String>())
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("导入平台歌单") },
        text = {
            when {
                state.remotePlaylistImporting -> {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        CircularProgressIndicator()
                        Spacer(Modifier.height(12.dp))
                        Text("正在导入，请稍候…")
                    }
                }
                state.remotePlaylistImportResult != null -> {
                    Text(state.remotePlaylistImportResult!!)
                }
                state.remotePlaylistsLoading -> {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        CircularProgressIndicator()
                        Spacer(Modifier.height(12.dp))
                        Text("正在拉取歌单…")
                    }
                }
                state.remotePlaylistsError != null -> {
                    Text(state.remotePlaylistsError!!)
                }
                state.remotePlaylists.isNotEmpty() -> {
                    // 已经导入过的平台歌单，在列表里置灰、不可再选
                    val currentPlatform = state.remotePlaylists.first().platform
                    val importedIds = state.playlists
                        .filter { it.sourcePlatform == currentPlatform }
                        .mapNotNull { it.sourceId }
                        .toSet()
                    Column {
                        Text(
                            "已选 ${selectedIds.size} / ${state.remotePlaylists.size}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                            items(state.remotePlaylists, key = { it.id }) { pl ->
                                val imported = importedIds.contains(pl.id)
                                val checked = imported || selectedIds.contains(pl.id)
                                val toggle = {
                                    if (!imported) {
                                        selectedIds =
                                            if (selectedIds.contains(pl.id)) selectedIds - pl.id
                                            else selectedIds + pl.id
                                    }
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = !imported, onClick = toggle)
                                        .padding(vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Checkbox(
                                        checked = checked,
                                        onCheckedChange = if (imported) null else { _ -> toggle() },
                                        enabled = !imported,
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            pl.name,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            color = if (imported) {
                                                MaterialTheme.colorScheme.outline
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            },
                                        )
                                        Text(
                                            if (imported) {
                                                "已导入"
                                            } else {
                                                "${pl.trackCount} 首 · " +
                                                    if (pl.isCollected) "收藏" else "创建"
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (imported) {
                                                MaterialTheme.colorScheme.outline
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                else -> {
                    Column {
                        PlatformImportRow(
                            name = "网易云音乐",
                            loggedIn = state.hasNeteaseCookie,
                            onLogin = onOpenNeteaseLogin,
                            onLoad = { onLoad(Track.PLATFORM_NETEASE) },
                        )
                        PlatformImportRow(
                            name = "QQ 音乐",
                            loggedIn = state.qqLoggedIn,
                            onLogin = onOpenQqLogin,
                            onLoad = { onLoad(Track.PLATFORM_QQ) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            when {
                state.remotePlaylistImportResult != null -> TextButton(onClick = onDismiss) { Text("完成") }
                state.remotePlaylists.isNotEmpty() -> {
                    TextButton(
                        onClick = {
                            val platform = state.remotePlaylists.first().platform
                            onImport(platform, selectedIds.toList())
                        },
                        enabled = selectedIds.isNotEmpty() && !state.remotePlaylistImporting,
                    ) { Text("导入选中") }
                }
                else -> TextButton(onClick = onDismiss) { Text("取消") }
            }
        },
        dismissButton = {
            if (state.remotePlaylists.isNotEmpty() &&
                state.remotePlaylistImportResult == null &&
                !state.remotePlaylistImporting
            ) {
                TextButton(onClick = onDismiss) { Text("返回") }
            }
        },
    )
}

@Composable
private fun PlatformImportRow(
    name: String,
    loggedIn: Boolean,
    onLogin: () -> Unit,
    onLoad: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(name)
            Text(
                if (loggedIn) "已登录" else "未登录",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (loggedIn) {
            Button(onClick = onLoad) { Text("选择") }
        } else {
            TextButton(onClick = onLogin) { Text("去登录") }
        }
    }
}

@Composable
private fun PlaylistRow(
    playlist: Playlist,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlaylistCover(uri = playlist.coverUri, name = playlist.name, size = 44.dp)
        Spacer(Modifier.size(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = playlist.name,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${playlist.tracks.size} 首",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton(onClick = onEdit) { Text("编辑") }
        TextButton(onClick = onDelete) { Text("删除") }
    }
}

/** 编辑歌单：改名、重新选封面。 */
@Composable
private fun EditPlaylistDialog(
    playlist: Playlist,
    onSave: (String, String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember(playlist.id) { mutableStateOf(playlist.name) }
    var coverUri by remember(playlist.id) { mutableStateOf(playlist.coverUri) }
    val context = LocalContext.current
    // 选图后就申请持久化读取权限，重启后封面还在
    val coverPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            coverUri = uri.toString()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑歌单") },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PlaylistCover(uri = coverUri, name = name, size = 64.dp)
                    Spacer(Modifier.size(16.dp))
                    TextButton(onClick = { coverPicker.launch(arrayOf("image/*")) }) {
                        Text("选择封面")
                    }
                }
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("歌单名") },
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(name.trim(), coverUri) },
                enabled = name.isNotBlank(),
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

@Composable
private fun PlaylistDetail(
    playlist: Playlist,
    onBack: () -> Unit,
    onPlay: (List<Track>, Int) -> Unit,
    onRemove: (Track) -> Unit,
    onDelete: () -> Unit,
) {
    var confirmDelete by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack) { Text("← 返回") }
            Text(
                text = playlist.name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 4.dp),
            )
            TextButton(
                onClick = { onPlay(playlist.tracks, 0) },
                enabled = playlist.tracks.isNotEmpty(),
            ) {
                Text("播放全部")
            }
            TextButton(onClick = { confirmDelete = true }) { Text("删除") }
        }

        if (playlist.tracks.isEmpty()) {
            EmptyPlaylistHint()
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                itemsIndexed(playlist.tracks, key = { _, track -> track.mediaId }) { index, track ->
                    TrackRow(
                        track = track,
                        onClick = { onPlay(playlist.tracks, index) },
                        trailing = {
                            TextButton(onClick = { onRemove(track) }) {
                                Text("移除")
                            }
                        },
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = MaterialTheme.colorScheme.outlineVariant,
                    )
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除歌单") },
            text = { Text("删除「${playlist.name}」后，里面的歌曲不会从其他歌单消失。确认删除？") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = false
                        onDelete()
                    },
                ) {
                    Text("删除")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun TrackRow(
    track: Track,
    onClick: () -> Unit,
    highlight: Boolean = false,
    trailing: @Composable () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 当前账号播不了的歌（无版权、无会员/未购买）整体置灰
        val muted = !track.playable
        TrackArtwork(track = track, size = 44.dp)
        Spacer(modifier = Modifier.size(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.bodyLarge,
                color = when {
                    muted -> MaterialTheme.colorScheme.outline
                    highlight -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.onSurface
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${vipLabel(track.isVip)}${platformLabel(track.platform)}${track.artist} · ${track.album}",
                style = MaterialTheme.typography.bodySmall,
                color = if (muted) {
                    MaterialTheme.colorScheme.outline
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = formatDuration(track.durationMs),
            style = MaterialTheme.typography.labelMedium,
            color = if (muted) {
                MaterialTheme.colorScheme.outline
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
        trailing()
    }
}

private fun vipLabel(isVip: Boolean): String = if (isVip) "VIP · " else ""

private fun platformLabel(platform: String): String = when (platform) {
    Track.PLATFORM_NETEASE -> "网易云 · "
    Track.PLATFORM_QQ -> "QQ音乐 · "
    else -> ""
}

/** 编辑本地/导入歌曲：歌名、歌手、封面，也可以删除。 */
@Composable
private fun EditTrackDialog(
    track: Track,
    onSave: (String, String, String?) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    var title by remember(track.mediaId) { mutableStateOf(track.title) }
    var artist by remember(track.mediaId) { mutableStateOf(track.artist) }
    var coverUri by remember(track.mediaId) { mutableStateOf(track.artworkUrl) }
    var confirmDelete by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val coverPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            coverUri = uri.toString()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑歌曲") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PlaylistCover(uri = coverUri, name = title, size = 64.dp)
                    Spacer(Modifier.size(16.dp))
                    TextButton(onClick = { coverPicker.launch(arrayOf("image/*")) }) {
                        Text("选择封面")
                    }
                }
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("歌名") },
                    singleLine = true,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = artist,
                    onValueChange = { artist = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("歌手") },
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(title.trim(), artist.trim(), coverUri) },
                enabled = title.isNotBlank(),
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { confirmDelete = true }) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        },
    )

    if (confirmDelete) {
        val imported = track.platform == Track.PLATFORM_IMPORTED
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除歌曲") },
            text = {
                Text(
                    if (imported) {
                        "删除导入的歌曲「${track.title}」？音频和封面文件会一起删除，无法恢复。"
                    } else {
                        "从本地歌曲列表移除「${track.title}」？不会删除手机里的文件。"
                    },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = false
                        onDelete()
                    },
                ) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("取消") }
            },
        )
    }
}

/** 发现新版本弹窗：下载新 apk 并交给系统安装。 */
@Composable
private fun UpdateDialog(
    versionName: String,
    notes: String,
    downloading: Boolean,
    message: String?,
    onUpdate: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!downloading) onDismiss() },
        title = { Text("发现新版本 $versionName") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(notes, style = MaterialTheme.typography.bodyMedium)
                if (message != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (downloading) {
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                        )
                        Spacer(Modifier.size(12.dp))
                        Text("正在下载更新…", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onUpdate, enabled = !downloading) {
                Text(if (downloading) "下载中…" else "立即更新")
            }
        },
        dismissButton = {
            if (!downloading) {
                TextButton(onClick = onDismiss) { Text("以后再说") }
            }
        },
    )
}

/** 选歌单弹窗：把待添加的歌曲放进指定歌单，也可以现建一个。 */
@Composable
private fun AddToPlaylistDialog(
    track: Track,
    playlists: List<Playlist>,
    onPick: (String) -> Unit,
    onCreateAndAdd: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var showCreate by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("添加到歌单") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(8.dp))
                if (playlists.isEmpty()) {
                    Text(
                        text = "还没有歌单，先新建一个",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                playlists.forEach { playlist ->
                    val added = playlist.mediaIds.contains(track.mediaId)
                    TextButton(
                        onClick = { onPick(playlist.id) },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !added,
                    ) {
                        Text(
                            if (added) {
                                "${playlist.name}（已添加）"
                            } else {
                                "${playlist.name}（${playlist.tracks.size} 首）"
                            },
                        )
                    }
                }
                if (showCreate) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("新歌单名字") },
                        singleLine = true,
                    )
                } else {
                    TextButton(
                        onClick = { showCreate = true },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("+ 新建歌单")
                    }
                }
            }
        },
        confirmButton = {
            if (showCreate) {
                TextButton(
                    onClick = { onCreateAndAdd(name) },
                    enabled = name.isNotBlank(),
                ) {
                    Text("新建并添加")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

/** 专辑曲目面板：可以整张播放，也可以把单曲加入歌单。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AlbumDetailSheet(
    detail: AlbumDetail,
    onPlayAll: (Int) -> Unit,
    onAdd: (Track) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
        ) {
            Text(text = detail.album.name, style = MaterialTheme.typography.titleMedium)
            Text(
                text = "${platformLabel(detail.album.platform)}${detail.album.artist} · " +
                    "${detail.album.songCount} 首",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(
                onClick = { onPlayAll(0) },
                enabled = detail.tracks.isNotEmpty(),
            ) {
                Text("播放整张专辑")
            }

            when {
                detail.isLoading -> Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(160.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }

                detail.tracks.isEmpty() -> Text(
                    text = "没有取到这张专辑的曲目",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(vertical = 24.dp),
                )

                else -> LazyColumn(modifier = Modifier.heightIn(max = 480.dp)) {
                    itemsIndexed(detail.tracks, key = { _, track -> track.mediaId }) { index, track ->
                        TrackRow(
                            track = track,
                            onClick = { onPlayAll(index) },
                            trailing = {
                                TextButton(onClick = { onAdd(track) }) {
                                    Text("+", style = MaterialTheme.typography.titleLarge)
                                }
                            },
                        )
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            color = MaterialTheme.colorScheme.outlineVariant,
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

/** 播放列表面板：点某首直接跳播，右侧 × 从队列里移除。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QueueSheet(
    state: PlayerUiState,
    onSelect: (Int) -> Unit,
    onRemove: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
        ) {
            Text(
                text = "播放列表（${state.queue.size} 首）",
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(modifier = Modifier.height(8.dp))
            if (state.queue.isEmpty()) {
                Text(
                    text = "播放列表是空的",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(vertical = 24.dp),
                )
            } else {
                LazyColumn(modifier = Modifier.heightIn(max = 480.dp)) {
                    itemsIndexed(state.queue, key = { index, _ -> index }) { index, track ->
                        TrackRow(
                            track = track,
                            onClick = { onSelect(index) },
                            highlight = index == state.queueIndex,
                            trailing = {
                                TextButton(onClick = { onRemove(index) }) {
                                    Text("×")
                                }
                            },
                        )
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            color = MaterialTheme.colorScheme.outlineVariant,
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun NowPlayingBar(
    state: PlayerUiState,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    onCyclePlayMode: () -> Unit,
    onShowQueue: () -> Unit,
    onOpenPlayer: () -> Unit,
) {
    val title = state.currentTitle ?: return
    Surface(
        tonalElevation = 3.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenPlayer)
                .padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            TrackArtwork(track = state.currentTrack, size = 40.dp)
            Spacer(modifier = Modifier.size(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = state.currentArtist.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            // 图标按钮比文字按钮窄得多，窄屏上歌名也能显示出来
            IconButton(onClick = onCyclePlayMode) {
                GlyphIcon(
                    glyph = playModeGlyph(state.playMode),
                    tint = if (state.playMode == PLAY_MODE_SEQUENTIAL) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    iconSize = 22.dp,
                )
            }
            IconButton(onClick = onTogglePlayPause) {
                GlyphIcon(
                    glyph = if (state.isPlaying) Glyph.Pause else Glyph.Play,
                    tint = MaterialTheme.colorScheme.onSurface,
                    iconSize = 24.dp,
                )
            }
            IconButton(onClick = onNext) {
                GlyphIcon(Glyph.Next, MaterialTheme.colorScheme.onSurface, 24.dp)
            }
            IconButton(onClick = onShowQueue) {
                GlyphIcon(Glyph.Queue, MaterialTheme.colorScheme.onSurfaceVariant, 22.dp)
            }
        }
    }
}

@Composable
private fun PermissionHint(onRequest: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(text = "需要读取音频文件的权限", style = MaterialTheme.typography.bodyLarge)
        Spacer(modifier = Modifier.height(12.dp))
        Button(onClick = onRequest) {
            Text("去授权")
        }
    }
}

@Composable
private fun EmptyHint(query: String) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = if (query.isBlank()) "没有找到音乐" else "没有找到「$query」",
                style = MaterialTheme.typography.bodyLarge,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = if (query.isBlank()) {
                    "把音频文件放进手机的音乐目录后再试"
                } else {
                    "换个歌名或歌手试试"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun EmptyPlaylistHint() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(text = "歌单还是空的", style = MaterialTheme.typography.bodyLarge)
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "去「音乐库」搜索，点右侧「+」并选择歌单",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

internal fun formatDuration(durationMs: Long): String {
    val totalSeconds = durationMs / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "%d:%02d".format(minutes, seconds)
}

private fun requiredPermissions(): Array<String> {
    val permissions = mutableListOf<String>()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        permissions += Manifest.permission.READ_MEDIA_AUDIO
        permissions += Manifest.permission.POST_NOTIFICATIONS
    } else {
        permissions += Manifest.permission.READ_EXTERNAL_STORAGE
    }
    return permissions.toTypedArray()
}

private fun hasAudioPermission(context: Context): Boolean {
    val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_AUDIO
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }
    return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}

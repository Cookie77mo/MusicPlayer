package com.example.musicplayer.ui

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.musicplayer.data.PlaylistRepository
import com.example.musicplayer.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/** 播放页大图的解码上限。 */
internal const val ARTWORK_LARGE_SIZE = 640

/** 列表缩略图的解码上限，小得多，免得整页列表把内存撑满。 */
internal const val ARTWORK_THUMB_SIZE = 200

/** 封面内存缓存，按「歌曲身份 + 解码尺寸」存，切歌来回听不用反复下载。 */
private val artworkCache = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
}

private fun cacheKey(mediaId: String, maxSize: Int): String = "$mediaId@$maxSize"

/** 歌曲封面被改后清掉内存缓存，下次显示时重新加载新图。 */
internal fun evictTrackArtwork(mediaId: String) {
    artworkCache.remove(cacheKey(mediaId, ARTWORK_LARGE_SIZE))
    artworkCache.remove(cacheKey(mediaId, ARTWORK_THUMB_SIZE))
}

/** 按歌曲身份异步取封面，取不到返回 null。解码在 IO 线程，界面线程只管显示。 */
@Composable
internal fun rememberArtwork(track: Track?, maxSize: Int = ARTWORK_LARGE_SIZE): ImageBitmap? {
    val context = LocalContext.current
    return produceState<ImageBitmap?>(null, track?.mediaId, maxSize) {
        value = null
        if (track != null) {
            value = withContext(Dispatchers.IO) {
                loadArtwork(context, track, maxSize)?.asImageBitmap()
            }
        }
    }.value
}

/** 列表行和底部播放条用的小封面方块，没有封面时显示专辑首字。 */
@Composable
internal fun TrackArtwork(
    track: Track?,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    val artwork = rememberArtwork(track, ARTWORK_THUMB_SIZE)
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        if (artwork != null) {
            Image(
                bitmap = artwork,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                text = (track?.album ?: track?.title).orEmpty().take(1),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * 歌单封面：用户自选的图片（content:// 地址），没设置时显示歌单名首字。
 */
@Composable
internal fun PlaylistCover(uri: String?, name: String, size: Dp) {
    val context = LocalContext.current
    val bitmap = produceState<ImageBitmap?>(null, uri) {
        value = if (uri.isNullOrBlank()) {
            null
        } else {
            withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(Uri.parse(uri))
                        ?.use { decodeSampled(it, ARTWORK_THUMB_SIZE) }
                        ?.asImageBitmap()
                }.getOrNull()
            }
        }
    }.value
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap!!,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                text = name.take(1),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * 取封面的完整流程：内存缓存 → 歌单里存的地址 → 按平台现查地址 → 本地内嵌封面。
 * 旧歌单没存地址，现查到的地址会回写歌单，下次启动就不用再查接口。
 */internal fun loadArtwork(
    context: Context,
    track: Track,
    maxSize: Int = ARTWORK_LARGE_SIZE,
): Bitmap? {
    artworkCache.get(cacheKey(track.mediaId, maxSize))?.let { return it }

    val savedUrl = track.artworkUrl?.takeIf { it.isNotBlank() }
    val url = savedUrl ?: fetchArtworkUrl(track.platform, track.platformId)
    val bitmap = loadBitmapFromUrl(context, url, maxSize)
        ?: loadEmbeddedPicture(context, track)
        ?: return null

    artworkCache.put(cacheKey(track.mediaId, maxSize), bitmap)
    if (savedUrl == null && url != null) {
        runCatching {
            PlaylistRepository(context.applicationContext).updateArtworkUrl(track.mediaId, url)
        }
    }
    return bitmap
}

/** 网络封面优先，其次 content:// 地址；本地歌曲的 albumart 地址在 Android 10 之后经常失效。 */
private fun loadBitmapFromUrl(context: Context, url: String?, maxSize: Int): Bitmap? {
    if (url.isNullOrBlank()) return null
    // 网易云有些封面还是 http，先试 https，避免被系统明文流量限制拦住
    val candidates = if (url.startsWith("http://")) {
        listOf(url.replaceFirst("http://", "https://"), url)
    } else {
        listOf(url)
    }
    for (candidate in candidates) {
        val bitmap = runCatching {
            if (candidate.startsWith("http")) {
                downloadBitmap(candidate, maxSize)
            } else {
                context.contentResolver.openInputStream(Uri.parse(candidate))
                    ?.use { decodeSampled(it, maxSize) }
            }
        }.getOrNull()
        if (bitmap != null) return bitmap
    }
    return null
}

private fun downloadBitmap(url: String, maxSize: Int): Bitmap? {
    val connection = URL(url).openConnection() as HttpURLConnection
    return try {
        connection.connectTimeout = 6_000
        connection.readTimeout = 6_000
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("User-Agent", "Mozilla/5.0")
        connection.inputStream.use { decodeSampled(it, maxSize) }
    } finally {
        connection.disconnect()
    }
}

private fun decodeSampled(stream: InputStream, maxSize: Int): Bitmap? {
    val bytes = stream.readBytes()
    if (bytes.isEmpty()) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= maxSize || bounds.outHeight / (sample * 2) >= maxSize) {
        sample *= 2
    }
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
}

/** 本地歌曲退回去读音频文件里内嵌的封面（ID3 里的图）。 */
private fun loadEmbeddedPicture(context: Context, track: Track): Bitmap? {
    if (track.platform != Track.PLATFORM_LOCAL) return null
    val id = track.platformId.toLongOrNull() ?: return null
    val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
    } else {
        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
    }
    val uri = ContentUris.withAppendedId(collection, id)
    return runCatching {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            val bytes = retriever.embeddedPicture ?: return null
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } finally {
            retriever.release()
        }
    }.getOrNull()
}

/** 歌单是旧版本存的、没存封面地址时，按平台和歌曲 ID 现查一次。 */
private fun fetchArtworkUrl(platform: String, platformId: String): String? = when (platform) {
    Track.PLATFORM_NETEASE -> fetchNeteaseArtwork(platformId)
    Track.PLATFORM_QQ -> fetchQqArtwork(platformId)
    else -> null
}

/** 网易云歌曲详情接口里，封面在 album.picUrl（老字段是 al.picUrl）。 */
private fun fetchNeteaseArtwork(platformId: String): String? = runCatching {
    val json = JSONObject(
        requestText(
            url = "https://music.163.com/api/song/detail?ids=[$platformId]",
            referer = "https://music.163.com/",
        ),
    )
    val song = json.optJSONArray("songs")?.optJSONObject(0) ?: return null
    song.optJSONObject("album")?.optString("picUrl")?.takeIf { it.isNotBlank() }
        ?: song.optJSONObject("al")?.optString("picUrl")?.takeIf { it.isNotBlank() }
}.getOrNull()

/** QQ 的详情接口只给专辑 mid，封面地址按固定规则拼出来。 */
private fun fetchQqArtwork(platformId: String): String? = runCatching {
    val body = JSONObject().put(
        "req",
        JSONObject()
            .put("module", "music.pf_song_detail_svr")
            .put("method", "get_song_detail")
            .put("param", JSONObject().put("song_mid", platformId)),
    ).toString()
    val json = JSONObject(
        requestText(
            url = "https://u.y.qq.com/cgi-bin/musicu.fcg",
            postBody = body,
            referer = "https://y.qq.com/",
        ),
    )
    val album = json.optJSONObject("req")
        ?.optJSONObject("data")
        ?.optJSONObject("track_info")
        ?.optJSONObject("album") ?: return null
    album.optString("picUrl").takeIf { it.isNotBlank() }
        ?: album.optString("mid").takeIf { it.isNotBlank() }
            ?.let { "https://y.qq.com/music/photo_new/T002R500x500M000$it.jpg" }
}.getOrNull()

private fun requestText(url: String, referer: String, postBody: String? = null): String {
    val connection = URL(url).openConnection() as HttpURLConnection
    return try {
        connection.connectTimeout = 6_000
        connection.readTimeout = 6_000
        connection.setRequestProperty("User-Agent", "Mozilla/5.0")
        connection.setRequestProperty("Referer", referer)
        if (postBody != null) {
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(postBody.toByteArray()) }
        }
        connection.inputStream.bufferedReader().use { it.readText() }
    } finally {
        connection.disconnect()
    }
}

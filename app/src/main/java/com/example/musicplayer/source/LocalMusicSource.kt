package com.example.musicplayer.source

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.example.musicplayer.data.LocalMusicRepository
import com.example.musicplayer.model.Track

/**
 * 本地音源：扫描手机媒体库，播放地址就是具体音频文件的 content:// 地址。
 * 搜索不区分大小写，匹配歌名或歌手。
 */
class LocalMusicSource(private val context: Context) : MusicSource {

    override val platform: String = Track.PLATFORM_LOCAL

    private val repository = LocalMusicRepository(context)

    /** 本地媒体库扫描一次就缓存下来，后续搜索只在内存里过滤，输入时不卡顿。 */
    private var cachedTracks: List<Track>? = null

    override suspend fun search(query: String): List<Track> {
        val all = cachedTracks ?: repository.loadTracks().also { cachedTracks = it }
        val keyword = query.trim()
        if (keyword.isEmpty()) return all
        return all.filter {
            it.title.contains(keyword, ignoreCase = true) ||
                it.artist.contains(keyword, ignoreCase = true)
        }
    }

    override fun resolve(platformId: String): ResolvedAudio {
        val id = platformId.toLongOrNull()
            ?: throw IllegalArgumentException("非法的本地歌曲 ID: $platformId")
        return ResolvedAudio(ContentUris.withAppendedId(mediaCollection(), id))
    }

    private fun mediaCollection(): Uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
    } else {
        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
    }
}

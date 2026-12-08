package com.example.musicplayer.source

import android.content.Context
import android.net.Uri
import com.example.musicplayer.data.ImportedEntry
import com.example.musicplayer.data.ImportedRepository
import com.example.musicplayer.model.Track
import java.io.IOException

/**
 * 「导入音乐」音源：用户从手机里挑的视频/音频，转存到 App 私有目录后统一管理。
 *
 * 和扫描系统媒体库的 [LocalMusicSource] 不同，这里只收录用户主动导入的文件，
 * 并且歌名/歌手/封面都可以自定义。注册进 [MusicSourceRegistry] 后，搜索、歌单、
 * 播放链路都不需要改动，和其他平台走同一套 aggregator:// 地址解析。
 */
class ImportedMusicSource(context: Context) : MusicSource {

    override val platform: String = Track.PLATFORM_IMPORTED

    private val repository = ImportedRepository(context)

    @Volatile
    private var cached: List<ImportedEntry>? = null

    private fun entries(): List<ImportedEntry> {
        cached?.let { return it }
        val loaded = repository.loadAll()
        cached = loaded
        return loaded
    }

    /** 导入/删除后调用，让下次 search / resolve 看到最新数据。 */
    fun reload() {
        cached = repository.loadAll()
    }

    /** 选中文件的展示名，用来给编辑弹窗预填歌名。 */
    fun displayName(uri: Uri): String = repository.displayName(uri)

    override suspend fun search(query: String): List<Track> {
        val all = entries().map { it.track }
        val keyword = query.trim()
        if (keyword.isEmpty()) return all
        return all.filter {
            it.title.contains(keyword, ignoreCase = true) ||
                it.artist.contains(keyword, ignoreCase = true)
        }
    }

    override fun resolve(platformId: String): ResolvedAudio {
        val entry = entries().firstOrNull { it.track.platformId == platformId }
            ?: throw IOException("导入的歌曲不存在或已被删除: $platformId")
        return ResolvedAudio(Uri.fromFile(entry.audioFile))
    }

    /** 导入一个文件，完成后刷新缓存。视频走音轨提取，音频直接拷贝。 */
    suspend fun import(
        sourceUri: Uri,
        title: String,
        artist: String,
        coverUri: Uri?,
        isVideo: Boolean,
    ): Track {
        val entry = repository.import(sourceUri, title, artist, coverUri, isVideo)
        reload()
        return entry.track
    }

    /** 修改已导入歌曲的歌名/歌手/封面，成功后刷新缓存。 */
    fun updateMetadata(platformId: String, title: String, artist: String, coverUri: Uri?): Track? {
        val entry = repository.updateMetadata(platformId, title, artist, coverUri) ?: return null
        reload()
        return entry.track
    }

    /** 删除导入的歌曲（连同私有目录里的音频和封面文件）。 */
    fun delete(platformId: String): Boolean {
        val deleted = repository.delete(platformId)
        if (deleted) reload()
        return deleted
    }
}

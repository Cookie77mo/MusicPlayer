package com.example.musicplayer.source

import android.net.Uri
import com.example.musicplayer.model.Album
import com.example.musicplayer.model.Track

/**
 * 一个音源解析出来的临时播放地址。
 * headers 给需要防盗链/Referer 的在线平台预留；本地音源为空。
 */
data class ResolvedAudio(
    val uri: Uri,
    val headers: Map<String, String> = emptyMap(),
)

/**
 * 平台侧的一个歌单（还没导入到本地）。
 * 只带展示用的元信息；真正的曲目在用户确认导入时才由 [MusicSource.fetchPlaylistTracks] 拉取。
 */
data class RemotePlaylist(
    val platform: String,
    val id: String,
    val name: String,
    val coverUrl: String? = null,
    val trackCount: Int = 0,
    /** true = 收藏的别人的歌单；false = 自己创建的。仅用于展示标签。 */
    val isCollected: Boolean = false,
)

/**
 * 可插拔音源。新增一个平台只要实现这个接口并注册进 [MusicSourceRegistry]，
 * 播放链路不需要任何改动。
 */
interface MusicSource {

    /** 平台标识，与 [Track.platform] 对应。 */
    val platform: String

    /** 在该平台内搜索歌曲。 */
    suspend fun search(query: String): List<Track>

    /** 按专辑名搜索专辑。音源不支持时返回空列表。 */
    suspend fun searchAlbums(query: String): List<Album> = emptyList()

    /** 取某张专辑的全部曲目。音源不支持时返回空列表。 */
    suspend fun albumTracks(albumId: String): List<Track> = emptyList()

    /** 拉取当前登录账号「创建 / 收藏」的歌单列表。未登录或不支持时返回空。 */
    suspend fun fetchUserPlaylists(): List<RemotePlaylist> = emptyList()

    /** 拉取某个平台歌单里的全部曲目。 */
    suspend fun fetchPlaylistTracks(playlistId: String): List<Track> = emptyList()

    /**
     * 播放前把曲目信息交给音源。
     * 在线平台某些版本的曲目取不到播放地址时，音源可以据此按歌名/歌手找替代版本。
     * 默认忽略。
     */
    fun rememberTrack(track: Track) {}

    /**
     * 批量检测这些曲目在当前账号下能不能真的播。
     * 返回 platformId -> 是否可播；默认不检测，返回空表示沿用曲目自带标记。
     */
    suspend fun checkPlayability(tracks: List<Track>): Map<String, Boolean> = emptyMap()

    /**
     * 把平台内歌曲 ID 解析成当前可用的播放地址。
     * 会在播放器的加载线程上同步调用，所以不能有长耗时逻辑，
     * 在线音源应当缓存搜索结果里拿到的临时地址。
     */
    fun resolve(platformId: String): ResolvedAudio

    /** 清掉某首歌的缓存地址，播放断流重试时强制重新取址。默认无缓存可清。 */
    fun evictCache(platformId: String) {}
}

package com.example.musicplayer.model

import android.net.Uri

/**
 * 统一的歌曲模型（跨平台）。
 *
 * 歌单里只保存「平台 + 平台内音乐 ID」这一对身份信息，绝不保存播放地址：
 * 在线平台的播放地址通常带签名、几分钟就失效，保存下来没有意义。
 * 真正的播放地址在播放那一刻由对应的 MusicSource 现取。
 */
data class Track(
    val platform: String,
    val platformId: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val artworkUrl: String? = null,
    /** 在线音源里标为会员/付费的歌曲，未登录时通常拿不到播放地址。 */
    val isVip: Boolean = false,
    /**
     * 当前账号能不能播：平台无版权、或需要会员/购买而账号没有权限时为 false。
     * 搜索结果里这类歌曲会置灰并排到可播放的后面。
     */
    val playable: Boolean = true,
    /**
     * 热度，仅用于搜索结果排序时的同分次序。
     * 平台的搜索接口不返回播放量，这里用「该平台自己的搜索排名」折算：越靠前数值越大。
     */
    val popularity: Int = 0,
) {
    /** 全局唯一标识，用于歌单持久化和队列去重。 */
    val mediaId: String get() = "$platform/$platformId"

    /**
     * 交给播放器的虚拟地址，格式 aggregator://<平台>/<平台内ID>。
     * 播放服务会在真正开始加载前把它换成平台解析出来的真实地址。
     */
    val aggregatorUri: Uri get() = Uri.parse("$AGGREGATOR_SCHEME://$platform/$platformId")

    companion object {
        const val AGGREGATOR_SCHEME = "aggregator"
        const val PLATFORM_LOCAL = "local"
        const val PLATFORM_IMPORTED = "imported"
        const val PLATFORM_NETEASE = "netease"
        const val PLATFORM_QQ = "qq"

        fun isAggregatorUri(uri: Uri): Boolean = uri.scheme == AGGREGATOR_SCHEME
    }
}

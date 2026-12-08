package com.example.musicplayer.source

import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * 全进程共享的音源注册表。
 * 界面层用它搜索、播放服务用它解析播放地址，两边看到的是同一批音源实例。
 */
object MusicSourceRegistry {

    private val sources = ConcurrentHashMap<String, MusicSource>()

    fun register(source: MusicSource) {
        sources[source.platform] = source
    }

    /** 界面层调用：按平台取音源，用于专辑曲目等扩展能力。 */
    fun get(platform: String): MusicSource? = sources[platform]

    /** 播放服务调用：按 aggregator 地址里的平台与 ID 换取真实地址。 */
    fun resolve(platform: String, platformId: String): ResolvedAudio {
        val source = sources[platform] ?: throw IOException("未注册的音源: $platform")
        return source.resolve(platformId)
    }

    /** 清掉某首歌的缓存地址，断流重试时强制重新取址。 */
    fun evictCache(platform: String, platformId: String) {
        sources[platform]?.evictCache(platformId)
    }
}

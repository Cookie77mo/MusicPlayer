package com.example.musicplayer.model

/**
 * 搜索到的专辑。只保存「平台 + 专辑 ID」，曲目在打开专辑时现取，不落盘。
 */
data class Album(
    val platform: String,
    val albumId: String,
    val name: String,
    val artist: String,
    val songCount: Int = 0,
) {
    /** 唯一标识，用作列表 key 和弹窗状态。 */
    val id: String get() = "$platform/$albumId"
}

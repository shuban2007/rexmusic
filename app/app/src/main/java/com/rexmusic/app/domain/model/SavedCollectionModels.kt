package com.rexmusic.app.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class OnlineCollectionKind {
    PLAYLIST,
    ALBUM,
    ARTIST
}

@Serializable
data class SavedOnlineCollection(
    val key: String,
    val kind: OnlineCollectionKind,
    val browseId: String,
    val title: String,
    val subtitle: String = "",
    val artworkUrl: String? = null,
    val playlistId: String? = null,
    val savedAtMs: Long = System.currentTimeMillis()
) {
    fun toCatalogCard(): OnlineCatalogCard = OnlineCatalogCard(
        itemType = when (kind) {
            OnlineCollectionKind.PLAYLIST -> OnlineItemType.PLAYLIST
            OnlineCollectionKind.ALBUM -> OnlineItemType.ALBUM
            OnlineCollectionKind.ARTIST -> OnlineItemType.ARTIST
        },
        title = title,
        subtitle = subtitle,
        artworkUrl = artworkUrl,
        browseId = browseId,
        playlistId = playlistId
    )
}

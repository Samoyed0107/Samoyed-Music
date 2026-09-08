package com.wenking.samoyedmusic.feature.library.components

enum class CollectionSelectionActionId {
    Play,
    PlayNext,
    Download,
    AddTo,
    RemoveFavorite,
    RemoveRecent,
    RemoveLocal,
    DeleteDownload,
    RemoveFromPlaylist,
}

data class CollectionSelectionActionDefinition(
    val id: CollectionSelectionActionId,
    val label: String,
    val destructive: Boolean = false,
    val available: Boolean = true,
) {
    fun isEnabled(selectedCount: Int): Boolean = available && selectedCount > 0
}

data class CollectionSelectionActionPolicy(
    val id: String,
    val actions: List<CollectionSelectionActionDefinition>,
) {
    init {
        require(actions.map { it.id }.distinct().size == actions.size) {
            "A selection policy cannot contain duplicate action identities."
        }
    }
}

object CollectionSelectionPolicies {
    val favorites = CollectionSelectionActionPolicy(
        id = "favorites_songs",
        actions = listOf(
            action(CollectionSelectionActionId.PlayNext, "下一首播放"),
            action(CollectionSelectionActionId.Download, "下载"),
            action(CollectionSelectionActionId.AddTo, "添加到"),
            action(CollectionSelectionActionId.RemoveFavorite, "移出收藏", destructive = true),
        ),
    )

    val recent = CollectionSelectionActionPolicy(
        id = "recent_songs",
        actions = listOf(
            action(CollectionSelectionActionId.PlayNext, "下一首播放"),
            action(CollectionSelectionActionId.Download, "下载"),
            action(CollectionSelectionActionId.AddTo, "添加到"),
            action(CollectionSelectionActionId.RemoveRecent, "从最近播放移除", destructive = true),
        ),
    )

    val local = CollectionSelectionActionPolicy(
        id = "local_songs",
        actions = listOf(
            action(CollectionSelectionActionId.Play, "播放"),
            action(CollectionSelectionActionId.PlayNext, "下一首播放"),
            action(CollectionSelectionActionId.AddTo, "添加到"),
            action(CollectionSelectionActionId.RemoveLocal, "移除", destructive = true),
        ),
    )

    val download = CollectionSelectionActionPolicy(
        id = "download_songs",
        actions = listOf(
            action(CollectionSelectionActionId.Play, "播放"),
            action(CollectionSelectionActionId.PlayNext, "下一首播放"),
            action(CollectionSelectionActionId.AddTo, "添加到"),
            action(CollectionSelectionActionId.DeleteDownload, "删除下载", destructive = true),
        ),
    )

    val playlist = CollectionSelectionActionPolicy(
        id = "playlist_detail_songs",
        actions = listOf(
            action(CollectionSelectionActionId.PlayNext, "下一首播放"),
            action(CollectionSelectionActionId.Download, "下载"),
            action(CollectionSelectionActionId.AddTo, "添加到"),
            action(CollectionSelectionActionId.RemoveFromPlaylist, "从此歌单移除", destructive = true),
        ),
    )

    val readOnlyDetail = CollectionSelectionActionPolicy(
        id = "read_only_collection_detail",
        actions = listOf(
            action(CollectionSelectionActionId.PlayNext, "下一首播放"),
            action(CollectionSelectionActionId.Download, "下载"),
            action(CollectionSelectionActionId.AddTo, "添加"),
        ),
    )

    val cloud = CollectionSelectionActionPolicy(
        id = "private_music_cloud",
        actions = listOf(
            action(CollectionSelectionActionId.PlayNext, "下一首播放"),
            action(CollectionSelectionActionId.AddTo, "添加到歌单"),
        ),
    )

    private fun action(
        id: CollectionSelectionActionId,
        label: String,
        destructive: Boolean = false,
    ) = CollectionSelectionActionDefinition(id, label, destructive)
}

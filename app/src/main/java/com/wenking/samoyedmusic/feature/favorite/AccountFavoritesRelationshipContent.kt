package com.wenking.samoyedmusic.feature.favorite

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import coil3.compose.AsyncImage
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.entitydetail.remote.KugouArtistDetailEvidence
import com.wenking.samoyedmusic.feature.entitydetail.remote.KugouArtistDetailRemoteDataSource
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouArtistDetailRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpClient
import com.wenking.samoyedmusic.feature.search.SearchVideoResult
import com.wenking.samoyedmusic.feature.search.defaultSearchVideoRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.BuildConfig
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.artist.ArtistFollowSnapshotResult
import com.wenking.samoyedmusic.feature.account.artist.KugouArtistFollowReadRepository
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.library.AccountSavedResourceKind
import com.wenking.samoyedmusic.feature.account.library.presentation.AccountPlaylistPresentation
import com.wenking.samoyedmusic.feature.account.mvcollect.KugouMvCollectReadRepository
import com.wenking.samoyedmusic.feature.account.mvcollect.MvCollectBackendProfile
import com.wenking.samoyedmusic.feature.account.mvcollect.MvCollectProviderGate
import com.wenking.samoyedmusic.feature.account.mvcollect.MvCollectRowSubtype
import com.wenking.samoyedmusic.feature.account.mvcollect.MvCollectSnapshotResult

internal enum class AccountFavoriteCategory(val title: String) {
    Songs("歌曲"),
    Artists("歌手"),
    Mvs("MV"),
    Albums("专辑"),
}

@Composable
internal fun AccountFavoriteCategoryTabs(
    selected: AccountFavoriteCategory,
    onSelected: (AccountFavoriteCategory) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        AccountFavoriteCategory.entries.forEach { category ->
            TextButton(onClick = { onSelected(category) }) {
                Text(
                    category.title,
                    color = if (selected == category) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Read-only, source-backed personal collections. No fake favorites or cold MV playback links. */
@Composable
internal fun AccountFavoritesRelationshipContent(
    selected: AccountFavoriteCategory,
    backend: KugouBackend,
    context: AuthenticatedRequestContext?,
    savedPlaylists: List<AccountPlaylistPresentation>,
    onArtistClick: (RemoteCatalogRef) -> Unit,
    onAlbumClick: (String) -> Unit = {},
    onMvClick: (SearchVideoResult) -> Unit = {},
    rootReady: Boolean = true,
) {
    val currentContext by rememberUpdatedState(context)
    val authorityKey = context?.let {
        "${it.accountIdentity}:${it.sessionGeneration}:${it.sessionNamespace}"
    } ?: "none"
    var artistResult by remember(authorityKey) { mutableStateOf<ArtistFollowSnapshotResult?>(null) }
    var mvResult by remember(authorityKey) { mutableStateOf<MvCollectSnapshotResult?>(null) }
    var artistDetails by remember(authorityKey) { mutableStateOf<Map<Long, KugouArtistDetailEvidence>>(emptyMap()) }
    var artistDetailsReady by remember(authorityKey) { mutableStateOf(false) }
    var mvDetails by remember(authorityKey) { mutableStateOf<Map<Long, SearchVideoResult>>(emptyMap()) }
    var reload by remember(authorityKey) { mutableStateOf(0) }
    LaunchedEffect(selected, backend, authorityKey, reload) {
        val captured = context ?: return@LaunchedEffect
        // Lite has a separate authenticated Artist/MV read profile.
        // Do not reject the whole Favorites page before a Provider request.
        val isCurrent: (AuthenticatedRequestContext) -> Boolean = { candidate ->
            val latest = currentContext
            latest != null && candidate.accountIdentity == latest.accountIdentity &&
                candidate.sessionGeneration == latest.sessionGeneration &&
                candidate.sessionNamespace == latest.sessionNamespace
        }
        when (selected) {
            AccountFavoriteCategory.Artists -> {
                if (artistResult == null) {
                    val result = KugouArtistFollowReadRepository(isCurrent, backend).readAll(captured)
                    if (isCurrent(captured)) artistResult = result
                }
            }
            AccountFavoriteCategory.Mvs -> {
                if (mvResult != null) return@LaunchedEffect
                val selectedProfile = when (backend) {
                    KugouBackend.STANDARD -> MvCollectBackendProfile.Standard1005_20489
                    KugouBackend.LITE -> MvCollectBackendProfile.Lite3116_11440
                }
                val allowed = if (BuildConfig.DEBUG) setOf(selectedProfile)
                else emptySet()
                val repository = KugouMvCollectReadRepository(
                    profile = selectedProfile,
                    gate = MvCollectProviderGate(readAccepted = allowed),
                    isContextCurrent = isCurrent,
                )
                val result = repository.readCompleteSnapshot(captured)
                if (isCurrent(captured)) mvResult = result
            }
            else -> Unit
        }
    }

    // Only enrich matching relation identities with independent provider metadata.
    val completedArtists = artistResult as? ArtistFollowSnapshotResult.Complete
    val completedMvs = mvResult as? MvCollectSnapshotResult.Complete
    LaunchedEffect(authorityKey, selected, completedArtists, reload) {
        if (selected != AccountFavoriteCategory.Artists || completedArtists == null) return@LaunchedEffect
        val captured = context ?: return@LaunchedEffect
        val source = KugouArtistDetailRemoteDataSource(
            KugouHttpClient(), KugouArtistDetailRequestFactory(KugouAnonymousContext()),
        )
        val gate = Semaphore(4)
        val verified = coroutineScope {
            completedArtists.snapshot.followedArtists.map { target ->
                async {
                    gate.withPermit {
                        val detail = try {
                            (source.fetch(target.providerSingerId.toString()) as? RemoteDataResult.Success)
                                ?.value
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) { null }
                        detail?.takeIf { it.nativeId == target.providerSingerId.toString() }
                            ?.let { target.providerSingerId to it }
                    }
                }
            }.awaitAll().filterNotNull().toMap()
        }
        val latest = currentContext
        if (latest != null && captured.accountIdentity == latest.accountIdentity &&
            captured.sessionGeneration == latest.sessionGeneration &&
            captured.sessionNamespace == latest.sessionNamespace
        ) {
            artistDetails = verified
            artistDetailsReady = true
        }
    }
    LaunchedEffect(authorityKey, selected, completedMvs, reload) {
        if (selected != AccountFavoriteCategory.Mvs || completedMvs == null || !BuildConfig.DEBUG) return@LaunchedEffect
        val captured = context ?: return@LaunchedEffect
        val repository = defaultSearchVideoRepository()
        val verified = linkedMapOf<Long, SearchVideoResult>()
        for (mv in completedMvs.snapshot.rows.filter { it.subtype == MvCollectRowSubtype.Mv }) {
            val search = try {
                repository.searchVideos(mv.videoName)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) { null }
            val exact = (search as? RemoteDataResult.Success)
                ?.value?.videos
                ?.singleOrNull { it.video.remoteRef.nativeId == mv.providerMvId.toString() }
            if (exact != null) verified[mv.providerMvId] = exact
        }
        val latest = currentContext
        if (latest != null && captured.accountIdentity == latest.accountIdentity &&
            captured.sessionGeneration == latest.sessionGeneration &&
            captured.sessionNamespace == latest.sessionNamespace
        ) mvDetails = verified.toMap()
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp)) {
        if (context == null) {
            Text("需要有效账号会话才能读取这类收藏。")
            return@Column
        }
        when (selected) {
            AccountFavoriteCategory.Artists -> {
                Text("已关注歌手 · ${completedArtists?.snapshot?.followedArtists?.size ?: "—"} 位", style = MaterialTheme.typography.titleMedium)
                when (val result = artistResult) {
                    null -> Text("正在读取真实关注列表。")
                    ArtistFollowSnapshotResult.Incomplete -> RetryNotice(
                        "关注列表无法完整验证，不能显示为零关注。"
                    ) {
                        artistResult = null
                        artistDetails = emptyMap()
                        artistDetailsReady = false
                        reload++
                    }
                    is ArtistFollowSnapshotResult.Complete -> {
                        val artists = result.snapshot.followedArtists.sortedBy { it.providerSingerId }
                        if (artists.isEmpty()) Text("当前没有已关注歌手。")
                        else LazyColumn {
                            items(artists, key = { it.providerSingerId }) { artist ->
                                val detail = artistDetails[artist.providerSingerId]
                                val name = detail?.name?.takeIf(String::isNotBlank)
                                    ?: result.snapshot.displayNamesBySingerId[artist.providerSingerId]
                                    ?: if (artistDetailsReady) "歌手 ID ${artist.providerSingerId}"
                                    else "歌手资料加载中…"
                                Row(
                                    Modifier.fillMaxWidth()
                                        .clickable { onArtistClick(artist.catalogRef) }
                                        .padding(vertical = 11.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    ProviderArtwork(detail?.artworkUrl, name, circular = true)
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                                        Text(
                                            detail?.followerCount?.let { "${it} 粉丝" }
                                                ?: "已关注 · 点按查看详情",
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                    }
                                }
                                HorizontalDivider()
                            }
                        }
                    }
                }
            }
            AccountFavoriteCategory.Mvs -> {
                Text("已收藏 MV · ${completedMvs?.snapshot?.rows?.count { it.subtype == MvCollectRowSubtype.Mv } ?: "—"} 个", style = MaterialTheme.typography.titleMedium)
                if (!BuildConfig.DEBUG) {
                    Text("MV 收藏列表尚未通过 Release Provider 验收。")
                } else when (val result = mvResult) {
                    null -> Text("正在读取真实 MV 收藏列表。")
                    MvCollectSnapshotResult.Incomplete -> RetryNotice(
                        "MV 收藏列表未能完成验证，不能当作空列表。"
                    ) {
                        mvResult = null
                        mvDetails = emptyMap()
                        reload++
                    }
                    is MvCollectSnapshotResult.Complete -> {
                        val rows = result.snapshot.rows.filter { it.subtype == MvCollectRowSubtype.Mv }
                        if (rows.isEmpty()) Text("当前没有已收藏 MV。")
                        else LazyColumn {
                            items(rows, key = { it.providerMvId }) { mv ->
                                val matched = mvDetails[mv.providerMvId]
                                Row(
                                    Modifier.fillMaxWidth()
                                        .then(if (matched != null) Modifier.clickable { onMvClick(matched) } else Modifier)
                                        .padding(vertical = 11.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    ProviderArtwork(matched?.relationArtworkUrl, "MV", circular = false)
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(matched?.video?.title ?: mv.videoName, style = MaterialTheme.typography.titleMedium)
                                        Text(
                                            matched?.video?.artistDisplayNames?.joinToString("、")
                                                ?.takeIf(String::isNotBlank)
                                                ?: "已收藏 MV · 来源信息待核实",
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                    }
                                }
                                HorizontalDivider()
                            }
                        }
                    }
                }
            }
            AccountFavoriteCategory.Albums -> {
                Text("已收藏专辑", style = MaterialTheme.typography.titleMedium)
                val rows = savedPlaylists.filter {
                    it.membership.savedResourceKind == AccountSavedResourceKind.Album &&
                        it.membership.providerType == 1 &&
                        it.membership.providerSource == 2
                }
                if (!rootReady) Text("正在读取账号 Root，暂无法确认专辑收藏。")
                else if (rows.isEmpty()) Text("账号 Root 暂无专辑收藏记录。")
                else LazyColumn {
                    items(rows, key = { it.routeRef.providerListId }) { row ->
                        val originalAlbumId = row.membership.creator?.providerListId
                            ?.toLongOrNull()?.takeIf { it > 0L }?.toString()
                        Row(
                            Modifier.fillMaxWidth()
                                .then(if (originalAlbumId != null) Modifier.clickable {
                                    onAlbumClick(originalAlbumId)
                                } else Modifier)
                                .padding(vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            ProviderArtwork(row.artworkUrl, "专辑", circular = false)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(row.summary.title, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "已收藏专辑 · 来源身份尚待核实",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
            AccountFavoriteCategory.Songs -> Unit
        }
    }
}

@Composable
private fun ProviderArtwork(url: String?, placeholder: String, circular: Boolean) {
    val shape = if (circular) CircleShape else RoundedCornerShape(12.dp)
    val box = Modifier.size(66.dp).clip(shape)
    if (!url.isNullOrBlank()) {
        AsyncImage(
            model = url,
            contentDescription = placeholder,
            modifier = box,
            contentScale = ContentScale.Crop,
        )
    } else {
        Box(
            box.background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                placeholder,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun RetryNotice(message: String, onRetry: () -> Unit) {
    Column {
        Text(message)
        TextButton(onClick = onRetry) { Text("重新读取") }
    }
}

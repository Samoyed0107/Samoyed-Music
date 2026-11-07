package com.wenking.samoyedmusic.feature.favorite

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.wenking.samoyedmusic.BuildConfig
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouArtistDetailRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpClient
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
import com.wenking.samoyedmusic.feature.entitydetail.remote.KugouArtistDetailEvidence
import com.wenking.samoyedmusic.feature.entitydetail.remote.KugouArtistDetailRemoteDataSource
import com.wenking.samoyedmusic.feature.library.components.LibraryDensity
import com.wenking.samoyedmusic.feature.library.components.LibraryEmptyState
import com.wenking.samoyedmusic.feature.library.components.LibraryIcon
import com.wenking.samoyedmusic.feature.library.components.LibraryIconGraphic
import com.wenking.samoyedmusic.feature.search.SearchVideoResult
import com.wenking.samoyedmusic.feature.search.defaultSearchVideoRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal enum class AccountFavoriteCategory(val title: String) {
    Songs("歌曲"),
    Playlists("歌单"),
    Albums("专辑"),
    Artists("歌手"),
    Mvs("视频"),
}

internal enum class AccountPurchasedCategory(val title: String) {
    Albums("数字专辑"),
    Songs("付费单曲"),
}

/**
 * Pad Header Bar for Favorites and Purchased screens matching Figma 50:2 / 51:9.
 */
@Composable
internal fun PadFavoritesHeader(
    selectedCollection: FavoriteCollectionSegment,
    onCollectionSelected: (FavoriteCollectionSegment) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(56.dp)
            .padding(horizontal = 24.dp),
    ) {
        // Left: Circular Back Button (Figma Btn_Back)
        Box(
            modifier = Modifier
                .size(44.dp)
                .align(Alignment.CenterStart)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.85f))
                .border(1.dp, Color(0xFFE2E8F0).copy(alpha = 0.8f), CircleShape)
                .clickable(role = Role.Button, onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            LibraryIcon(
                graphic = LibraryIconGraphic.Back,
                tint = Color(0xFF111827),
                modifier = Modifier.size(20.dp),
            )
        }

        // Center: Segmented Control (Figma Segmented_Control_Instance)
        Row(
            modifier = Modifier
                .align(Alignment.Center)
                .height(44.dp)
                .clip(RoundedCornerShape(100.dp))
                .background(Color(0xFFF8FCFF).copy(alpha = 0.85f))
                .border(1.dp, Color(0xFFEAF8FF), RoundedCornerShape(100.dp))
                .padding(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FavoriteCollectionSegment.entries.forEach { segment ->
                val active = segment == selectedCollection
                Box(
                    modifier = Modifier
                        .height(36.dp)
                        .clip(RoundedCornerShape(100.dp))
                        .background(
                            if (active) Color.White.copy(alpha = 0.96f)
                            else Color.Transparent,
                        )
                        .then(
                            if (active) Modifier.border(
                                1.dp,
                                Color(0xFF00A8FF).copy(alpha = 0.26f),
                                RoundedCornerShape(100.dp),
                            ) else Modifier,
                        )
                        .clickable { onCollectionSelected(segment) }
                        .padding(horizontal = 24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = segment.label,
                        fontSize = 15.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        color = if (active) Color(0xFF00A8FF) else Color(0xFF64748B),
                    )
                }
            }
        }

        // Right: Right_Spacer
        Spacer(
            modifier = Modifier
                .size(44.dp)
                .align(Alignment.CenterEnd),
        )
    }
}

/**
 * Secondary Tabs for Favorites: [歌曲, 歌单, 专辑, 歌手, 视频] (Figma 1358:9177)
 */
@Composable
internal fun AccountFavoriteCategoryTabs(
    selected: AccountFavoriteCategory,
    onSelected: (AccountFavoriteCategory) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(LibraryDensity.categoryTabsHeight)
            .padding(horizontal = 48.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AccountFavoriteCategory.entries.forEach { category ->
            val active = category == selected
            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onSelected(category) }
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = category.title,
                    fontSize = 15.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    color = if (active) Color(0xFF00A8FF) else Color(0xFF64748B),
                )
                Box(
                    modifier = Modifier
                        .width(28.dp)
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(
                            if (active) Color(0xFF00A8FF)
                            else Color.Transparent,
                        ),
                )
            }
        }
    }
}

/**
 * Secondary Tabs for Purchased: [数字专辑, 付费单曲] (Figma 1354:8819)
 */
@Composable
internal fun AccountPurchasedCategoryTabs(
    selected: AccountPurchasedCategory,
    onSelected: (AccountPurchasedCategory) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(LibraryDensity.categoryTabsHeight)
            .padding(horizontal = 120.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AccountPurchasedCategory.entries.forEachIndexed { index, category ->
            if (index > 0) Spacer(Modifier.width(56.dp))
            val active = category == selected
            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onSelected(category) }
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = category.title,
                    fontSize = 15.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    color = if (active) Color(0xFF00A8FF) else Color(0xFF64748B),
                )
                Box(
                    modifier = Modifier
                        .width(28.dp)
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(
                            if (active) Color(0xFF00A8FF)
                            else Color.Transparent,
                        ),
                )
            }
        }
    }
}

/**
 * Card for F01 Playlist Grid (Figma 1354:8907)
 */
@Composable
internal fun PlaylistGridCard(
    title: String,
    subtitle: String,
    artworkUrl: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White.copy(alpha = 0.85f)),
        border = BorderStroke(1.dp, Color(0xFFE0EBF5).copy(alpha = 0.9f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(9.dp))
                    .background(Color(0xFFE2E8F0)),
                contentAlignment = Alignment.Center,
            ) {
                if (!artworkUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = artworkUrl,
                        contentDescription = title,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    Text(
                        text = title.take(1),
                        style = MaterialTheme.typography.titleLarge,
                        color = Color(0xFF64748B),
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF111827),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF73859E),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Card for F02 Album Grid (Figma 1354:9009)
 */
@Composable
internal fun AlbumGridCard(
    title: String,
    subtitle: String,
    artworkUrl: String?,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White.copy(alpha = 0.85f)),
        border = BorderStroke(1.dp, Color(0xFFE0EBF5).copy(alpha = 0.9f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFFE2E8F0)),
                contentAlignment = Alignment.Center,
            ) {
                if (!artworkUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = artworkUrl,
                        contentDescription = title,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    LibraryIcon(
                        graphic = LibraryIconGraphic.EmptyCollection,
                        tint = Color(0xFF64748B),
                        modifier = Modifier.size(36.dp),
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF111827),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF73859E),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Card for F03 Artist Grid (Figma 1354:9062)
 */
@Composable
internal fun ArtistGridCard(
    name: String,
    subtitle: String,
    artworkUrl: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White.copy(alpha = 0.85f)),
        border = BorderStroke(1.dp, Color(0xFFE0EBF5).copy(alpha = 0.9f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 18.dp, horizontal = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.72f)
                    .aspectRatio(1f)
                    .clip(CircleShape)
                    .background(Color(0xFFE2E8F0)),
                contentAlignment = Alignment.Center,
            ) {
                if (!artworkUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = artworkUrl,
                        contentDescription = name,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    LibraryIcon(
                        graphic = LibraryIconGraphic.EmptyCollection,
                        tint = Color(0xFF64748B),
                        modifier = Modifier.size(36.dp),
                    )
                }
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF111827),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF73859E),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Card for F04 Video MV Grid (Figma 1354:9115)
 */
@Composable
internal fun MvGridCard(
    title: String,
    subtitle: String,
    durationText: String?,
    artworkUrl: String?,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White.copy(alpha = 0.85f)),
        border = BorderStroke(1.dp, Color(0xFFE0EBF5).copy(alpha = 0.9f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF1E293B)),
                contentAlignment = Alignment.Center,
            ) {
                if (!artworkUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = artworkUrl,
                        contentDescription = title,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    LibraryIcon(
                        graphic = LibraryIconGraphic.EmptyCollection,
                        tint = Color(0xFF94A3B8),
                        modifier = Modifier.size(32.dp),
                    )
                }
                if (!durationText.isNullOrBlank()) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(8.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color.Black.copy(alpha = 0.72f))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    ) {
                        Text(
                            text = durationText,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                        )
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF111827),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF73859E),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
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
    onPlaylistClick: (String) -> Unit = {},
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

    Column(Modifier.fillMaxSize()) {
        if (context == null) {
            Text("需要有效账号会话才能读取这类收藏。", modifier = Modifier.padding(20.dp))
            return@Column
        }
        when (selected) {
            AccountFavoriteCategory.Playlists -> {
                val playlists = savedPlaylists.filter {
                    it.membership.savedResourceKind == AccountSavedResourceKind.Playlist &&
                        it.membership.providerType == 1 &&
                        it.membership.providerSource == 1
                }
                if (!rootReady) {
                    LibraryEmptyState(
                        title = "正在读取账号歌单",
                        message = "正在确认账号收藏的公开歌单…",
                        modifier = Modifier.fillMaxWidth().padding(top = 48.dp),
                    )
                } else if (playlists.isEmpty()) {
                    LibraryEmptyState(
                        title = "暂无收藏的歌单",
                        message = "在歌单详情页收藏歌单后会显示在这里",
                        modifier = Modifier.fillMaxWidth().padding(top = 48.dp),
                    )
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(5),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        items(playlists, key = { it.routeRef.providerListId }) { item ->
                            PlaylistGridCard(
                                title = item.summary.title,
                                subtitle = listOfNotNull(
                                    item.creator?.displayName ?: "酷狗歌单",
                                    item.summary.songCount?.let { "${it} 首歌曲" },
                                ).joinToString(" · "),
                                artworkUrl = item.artworkUrl,
                                onClick = { onPlaylistClick(item.summary.id) },
                            )
                        }
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Spacer(Modifier.height(84.dp))
                        }
                    }
                }
            }
                        AccountFavoriteCategory.Artists -> {
                when (val result = artistResult) {
                    null -> {
                        LibraryEmptyState(
                            title = "正在读取关注歌手",
                            message = "正在确认真实关注列表…",
                            modifier = Modifier.fillMaxWidth().padding(top = 48.dp),
                        )
                    }
                    ArtistFollowSnapshotResult.Incomplete -> {
                        RetryNotice("关注列表无法完整验证，不能显示为零关注。") {
                            artistResult = null
                            artistDetails = emptyMap()
                            artistDetailsReady = false
                            reload++
                        }
                    }
                    is ArtistFollowSnapshotResult.Complete -> {
                        val artists = result.snapshot.followedArtists.sortedBy { it.providerSingerId }
                        if (artists.isEmpty()) {
                            LibraryEmptyState(
                                title = "暂无关注的歌手",
                                message = "关注歌手后会显示在这里",
                                modifier = Modifier.fillMaxWidth().padding(top = 48.dp),
                            )
                        } else {
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(5),
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                                verticalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                items(artists, key = { it.providerSingerId }) { artist ->
                                    val detail = artistDetails[artist.providerSingerId]
                                    val name = detail?.name?.takeIf(String::isNotBlank)
                                        ?: result.snapshot.displayNamesBySingerId[artist.providerSingerId]
                                        ?: if (artistDetailsReady) "歌手 ID ${artist.providerSingerId}"
                                        else "歌手资料加载中…"
                                    val subtitle = detail?.followerCount?.let { "${it} 粉丝" }
                                        ?: "已关注歌手"
                                    ArtistGridCard(
                                        name = name,
                                        subtitle = subtitle,
                                        artworkUrl = detail?.artworkUrl,
                                        onClick = { onArtistClick(artist.catalogRef) },
                                    )
                                }
                                item(span = { GridItemSpan(maxLineSpan) }) {
                                    Spacer(Modifier.height(84.dp))
                                }
                            }
                        }
                    }
                }
            }
            AccountFavoriteCategory.Mvs -> {
                if (!BuildConfig.DEBUG) {
                    LibraryEmptyState(
                        title = "视频收藏未就绪",
                        message = "MV 收藏列表尚未通过 Release Provider 验收。",
                        modifier = Modifier.fillMaxWidth().padding(top = 48.dp),
                    )
                } else when (val result = mvResult) {
                    null -> {
                        LibraryEmptyState(
                            title = "正在读取收藏 MV",
                            message = "正在确认真实 MV 收藏列表…",
                            modifier = Modifier.fillMaxWidth().padding(top = 48.dp),
                        )
                    }
                    MvCollectSnapshotResult.Incomplete -> {
                        RetryNotice("MV 收藏列表未能完成验证，不能当作空列表。") {
                            mvResult = null
                            mvDetails = emptyMap()
                            reload++
                        }
                    }
                    is MvCollectSnapshotResult.Complete -> {
                        val rows = result.snapshot.rows.filter { it.subtype == MvCollectRowSubtype.Mv }
                        if (rows.isEmpty()) {
                            LibraryEmptyState(
                                title = "暂无收藏的 MV",
                                message = "收藏 MV 后会显示在这里",
                                modifier = Modifier.fillMaxWidth().padding(top = 48.dp),
                            )
                        } else {
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(4),
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                                verticalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                items(rows, key = { it.providerMvId }) { mv ->
                                    val matched = mvDetails[mv.providerMvId]
                                    val durationText = matched?.video?.durationMs?.let { ms ->
                                        val seconds = ms / 1000L
                                        String.format("%02d:%02d", seconds / 60, seconds % 60)
                                    }
                                    val subtitle = matched?.video?.artistDisplayNames?.joinToString(" / ")
                                        ?.takeIf(String::isNotBlank)
                                        ?: "已收藏 MV"
                                    MvGridCard(
                                        title = matched?.video?.title ?: mv.videoName,
                                        subtitle = subtitle,
                                        durationText = durationText,
                                        artworkUrl = matched?.relationArtworkUrl,
                                        onClick = matched?.let { m -> { onMvClick(m) } },
                                    )
                                }
                                item(span = { GridItemSpan(maxLineSpan) }) {
                                    Spacer(Modifier.height(84.dp))
                                }
                            }
                        }
                    }
                }
            }
            AccountFavoriteCategory.Albums -> {
                val rows = savedPlaylists.filter {
                    it.membership.savedResourceKind == AccountSavedResourceKind.Album &&
                        it.membership.providerType == 1 &&
                        it.membership.providerSource == 2
                }
                if (!rootReady) {
                    LibraryEmptyState(
                        title = "正在读取账号专辑",
                        message = "正在确认账号收藏的专辑…",
                        modifier = Modifier.fillMaxWidth().padding(top = 48.dp),
                    )
                } else if (rows.isEmpty()) {
                    LibraryEmptyState(
                        title = "暂无收藏的专辑",
                        message = "在专辑详情页收藏专辑后会显示在这里",
                        modifier = Modifier.fillMaxWidth().padding(top = 48.dp),
                    )
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(5),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        items(rows, key = { it.routeRef.providerListId }) { row ->
                            val originalAlbumId = row.membership.creator?.providerListId
                                ?.toLongOrNull()?.takeIf { it > 0L }?.toString()
                            AlbumGridCard(
                                title = row.summary.title,
                                subtitle = row.creator?.displayName ?: "已收藏专辑",
                                artworkUrl = row.artworkUrl,
                                onClick = originalAlbumId?.let { id -> { onAlbumClick(id) } },
                            )
                        }
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Spacer(Modifier.height(84.dp))
                        }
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

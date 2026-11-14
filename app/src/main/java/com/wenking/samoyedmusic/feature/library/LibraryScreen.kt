package com.wenking.samoyedmusic.feature.library

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wenking.samoyedmusic.R
import com.wenking.samoyedmusic.core.common.CompactPageVisualPolicy
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.GlassLevel
import com.wenking.samoyedmusic.core.design.KcpContentLane
import com.wenking.samoyedmusic.core.design.KcpDimensions
import com.wenking.samoyedmusic.core.design.KcpGlassSurface
import com.wenking.samoyedmusic.core.design.KcpIcon
import com.wenking.samoyedmusic.core.design.KcpIconGraphic
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.core.model.PlaylistWriteOwnership
import com.wenking.samoyedmusic.core.navigation.AppDestination
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.library.presentation.AccountLibraryPresentationState
import com.wenking.samoyedmusic.feature.account.session.AccountSessionState
import com.wenking.samoyedmusic.feature.account.session.LoginRequest
import com.wenking.samoyedmusic.feature.account.write.AccountWriteState
import com.wenking.samoyedmusic.feature.library.components.CollectionSortOption
import com.wenking.samoyedmusic.feature.library.components.CollectionSortState
import com.wenking.samoyedmusic.feature.library.components.LibrarySortPicker
import com.wenking.samoyedmusic.feature.library.components.collectionPickerPresentation
import com.wenking.samoyedmusic.feature.playlist.OwnedPlaylistSort
import com.wenking.samoyedmusic.feature.profile.provider.ProfileProviderSnapshot
import com.wenking.samoyedmusic.feature.profile.ProfileBackgroundLayer
import coil3.compose.AsyncImage
import com.wenking.samoyedmusic.feature.metadata.metadataArtworkModel

// Frozen G02: 740dp content lane has four cards, with space for three gaps.
private val FourColumnBreakpoint = 740.dp
private val TwoColumnBreakpoint = 520.dp

data class MyPlaylistSections(
    val owned: List<PlaylistSummary>,
    val saved: List<PlaylistSummary>,
)

fun myPlaylistSections(
    ownedPlaylists: List<PlaylistSummary>,
    savedPlaylists: List<PlaylistSummary>,
): MyPlaylistSections = MyPlaylistSections(
    owned = ownedPlaylists.filter { it.writeOwnership == PlaylistWriteOwnership.OwnedWritable },
    saved = savedPlaylists.filter { it.writeOwnership != PlaylistWriteOwnership.OwnedWritable },
)

internal fun myOwnedPlaylistSortOptions(): List<CollectionSortOption<PlaylistSummary>> =
    OwnedPlaylistSort.entries.map { sort ->
        CollectionSortOption(
            id = sort.optionId,
            label = sort.label,
            comparator = compareBy(PlaylistSummary::id),
        )
    }

internal object MyDensity {
    val PageTopPadding = 4.dp
    val PageBottomPadding = 28.dp
    val SectionGap = 16.dp
    val HeadingToContentGap = 10.dp
    val PlaylistHeadingToContentGap = 10.dp
    val LoggedInIdentityHeight = 54.dp
    val LoggedOutIdentityHeight = 64.dp
    val IdentityAvatarSize = 44.dp
    val ExpandedMusicCardHeight = 116.dp
    val StackedMusicCardHeight = 104.dp
    val CardContentPadding = 14.dp
    val ListeningRankHeight = 48.dp
    val ListeningRankIconSize = 32.dp
    val PlaylistRowHeight = 52.dp
    val PlaylistArtworkSize = 36.dp
    val LoggedOutPlaylistGateHeight = 104.dp
    val LoggedOutPlaylistGateIconSize = 40.dp
}

@Composable
fun LibraryScreen(
    sessionState: AccountSessionState,
    accountIdentity: AccountIdentity?,
    profileSnapshot: ProfileProviderSnapshot? = null,
    musicSummary: MyMusicSummaryProjection,
    capabilityAccess: (MyCapability) -> MyCapabilityAccess = { resolveMyCapability(sessionState, it) },
    accountStatusMessage: String? = null,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    onProfileClick: () -> Unit = {},
    onMusicEntryClick: (AppDestination) -> Unit = {},
    onListeningRankClick: () -> Unit = {},
    onPlaylistClick: (PlaylistSummary) -> Unit = {},
    ownedPlaylists: List<PlaylistSummary> = emptyList(),
    savedPlaylists: List<PlaylistSummary> = emptyList(),
    accountLibraryPresentation: AccountLibraryPresentationState? = null,
    allowOwnedPlaylistCreate: Boolean = true,
    allowOwnedPlaylistSort: Boolean = true,
    ownedPlaylistSort: OwnedPlaylistSort = OwnedPlaylistSort.RecentlyUpdated,
    onOwnedPlaylistSortSelected: (OwnedPlaylistSort) -> Unit = {},
    selectedAccountBackend: KugouBackend = KugouBackend.STANDARD,
    accountWritePending: Boolean = false,
    accountWriteState: AccountWriteState = AccountWriteState.Idle,
    onDeleteOwnedPlaylists: (List<String>) -> Unit = {},
    onRenameOwnedPlaylist: (String, String) -> Unit = { _, _ -> },
    onCreatePlaylist: () -> Unit = {},
    onRefreshPlaylists: () -> Unit = {},
    onLoginRequested: (LoginRequest) -> Unit = {},
    showProfileBackground: Boolean = true,
) {
    var managementOpen by remember(accountIdentity, selectedAccountBackend) { mutableStateOf(false) }
    val managementAuthority = "${selectedAccountBackend.name}:${accountIdentity?.provider}:${accountIdentity?.nativeUserId}"
    val sortOptions = remember { myOwnedPlaylistSortOptions() }
    val sortState = remember(ownedPlaylistSort) {
        CollectionSortState.create(sortOptions, ownedPlaylistSort.optionId)
    }
    val pickerPresentation = collectionPickerPresentation(LocalConfiguration.current.screenWidthDp)
    val appContext = LocalContext.current.applicationContext
    val orderStore = remember(appContext) { OwnedPlaylistLocalOrder(appContext) }
    var orderRevision by remember(managementAuthority) { mutableStateOf(0) }
    val contentForOrder = accountLibraryPresentation as? AccountLibraryPresentationState.Content
    val ownedSource = manageableOwnedPlaylists(contentForOrder)
    val ownedIds = ownedSource.map { it.routeRef.providerListId }
    val persistedOrder = remember(managementAuthority, orderRevision, ownedIds) {
        orderedOwnedIds(ownedIds, orderStore.read(managementAuthority))
    }
    val orderedSummaries = persistedOrder.mapNotNull { id ->
        ownedSource.firstOrNull { it.routeRef.providerListId == id }?.summary
    } + ownedPlaylists.filterNot { summary -> ownedSource.any { it.summary.id == summary.id } }
    val sections = myPlaylistSections(orderedSummaries, savedPlaylists)
    val accountPlaylistStatusMessage = when (accountLibraryPresentation) {
        null,
        AccountLibraryPresentationState.Empty,
        -> null
        is AccountLibraryPresentationState.Content -> when {
            accountLibraryPresentation.refreshFailure != null -> "账号歌单刷新失败，正在显示上次内容"
            accountLibraryPresentation.isRefreshing -> "正在刷新账号歌单"
            else -> null
        }
        AccountLibraryPresentationState.Idle,
        AccountLibraryPresentationState.Loading,
        -> "正在加载账号歌单"
        is AccountLibraryPresentationState.Error,
        AccountLibraryPresentationState.InvalidSnapshot,
        -> "账号歌单暂时无法加载"
    }
    Box(modifier = modifier.fillMaxSize()) {
        MyAmbientBackground()

        KcpPage(
            contentLane = KcpContentLane.Library,
            compactHorizontalPadding = CompactPageVisualPolicy.PhoneHorizontalPadding,
        ) {
            val screenWidth = LocalConfiguration.current.screenWidthDp.dp
            val isPhone = screenWidth < 600.dp
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxSize(),
                contentPadding = PaddingValues(
                    top = MyDensity.PageTopPadding,
                    bottom = if (isPhone) {
                        CompactPageVisualPolicy.PhoneBottomContentInset
                    } else {
                        MyDensity.PageBottomPadding
                    },
                ),
            ) {
                if (sessionState == AccountSessionState.LoggedIn) {
                    item(key = "my-identity") {
                        val verifiedAccountIdentity = checkNotNull(accountIdentity) {
                            "LoggedIn account projection requires a verified provider identity."
                        }
                        MyIdentityHeader(
                            identity = verifiedMyIdentity(
                                verifiedAccountIdentity,
                                profileSnapshot?.takeIf { it.accountIdentity == verifiedAccountIdentity },
                            ),
                            avatarUrl = profileSnapshot
                                ?.takeIf { it.accountIdentity == verifiedAccountIdentity }
                                ?.avatarUrl,
                            backgroundUrl = profileSnapshot
                                ?.takeIf { it.accountIdentity == verifiedAccountIdentity }
                                ?.backgroundUrl,
                            staticBackgroundUrl = profileSnapshot
                                ?.takeIf { it.accountIdentity == verifiedAccountIdentity }
                                ?.staticBackgroundUrl,
                            showProfileBackground = showProfileBackground,
                            onClick = onProfileClick,
                        )
                    }
                    item(key = "my-music-heading") {
                        Spacer(modifier = Modifier.height(MyDensity.SectionGap))
                        MySectionHeading(title = "我的音乐")
                        Spacer(modifier = Modifier.height(MyDensity.HeadingToContentGap))
                    }
                    item(key = "my-music-entries") {
                        MyMusicEntries(
                            entries = musicSummary.entries,
                            artworkUrlsBySource = musicSummary.artworkUrlsBySource,
                            onEntryClick = { entry ->
                                val access = capabilityAccess(entry.capability())
                                access.loginRequestOrNull()?.let(onLoginRequested)
                                    ?: if (access == MyCapabilityAccess.Available) {
                                        onMusicEntryClick(entry.destination())
                                    } else Unit
                            },
                            isEntryEnabled = { entry ->
                                val access = capabilityAccess(entry.capability())
                                access == MyCapabilityAccess.Available || access.loginRequestOrNull() != null
                            },
                            detailLabel = { entry -> capabilityAccess(entry.capability()).presentationLabel() },
                        )
                    }
                    item(key = "listening-rank") {
                        val access = capabilityAccess(MyCapability.ListeningRank)
                        Spacer(modifier = Modifier.height(MyDensity.SectionGap))
                        ListeningRankEntry(
                            title = FakeMyData.listeningRank.title,
                            detail = access.presentationLabel() ?: FakeMyData.listeningRank.summary,
                            onClick = {
                                access.loginRequestOrNull()?.let(onLoginRequested)
                                    ?: if (access == MyCapabilityAccess.Available) onListeningRankClick() else Unit
                            },
                            enabled = access == MyCapabilityAccess.Available || access.loginRequestOrNull() != null,
                        )
                    }
                    val playlistAccess = capabilityAccess(MyCapability.SyncedPlaylists)
                    if (playlistAccess != MyCapabilityAccess.Available) {
                        item(key = "account-playlists-capability") {
                            Spacer(modifier = Modifier.height(MyDensity.SectionGap))
                            MySectionHeading(title = "我的歌单")
                            Spacer(modifier = Modifier.height(MyDensity.HeadingToContentGap))
                            Text(
                                text = playlistAccess.presentationLabel() ?: "账号歌单暂不可用",
                                style = MaterialTheme.typography.bodyMedium,
                                color = KcpTheme.colors.textSecondary,
                            )
                        }
                    } else if (accountPlaylistStatusMessage != null) {
                        item(key = "account-playlists-status") {
                            Spacer(modifier = Modifier.height(MyDensity.SectionGap))
                            MySectionHeading(title = "我的歌单", actions = {
                                PlaylistAction("刷新", MyGraphic.Refresh, onRefreshPlaylists)
                            })
                            Spacer(modifier = Modifier.height(MyDensity.HeadingToContentGap))
                            Text(
                                text = accountPlaylistStatusMessage,
                                style = MaterialTheme.typography.bodyMedium,
                                color = KcpTheme.colors.textSecondary,
                            )
                        }
                    } else {
                        item(key = "owned-playlists-heading") {
                            Spacer(modifier = Modifier.height(MyDensity.SectionGap))
                            MySectionHeading(
                                title = "我创建的歌单",
                                actions = {
                                    PlaylistAction(
                                        label = "刷新",
                                        graphic = MyGraphic.Refresh,
                                        onClick = onRefreshPlaylists,
                                    )
                                    if (allowOwnedPlaylistCreate) {
                                        PlaylistAction(
                                            label = "新建歌单",
                                            graphic = MyGraphic.Add,
                                            onClick = onCreatePlaylist,
                                        )
                                    }
                                    if (allowOwnedPlaylistSort) {
                                        PlaylistAction(
                                            label = "管理",
                                            graphic = MyGraphic.Sort,
                                            onClick = { managementOpen = true },
                                        )
                                    }
                                },
                            )
                            Spacer(modifier = Modifier.height(MyDensity.PlaylistHeadingToContentGap))
                        }
                        item(key = "owned-playlists") {
                            PlaylistList(
                                playlists = sections.owned,
                                onPlaylistClick = onPlaylistClick,
                                emptyMessage = "还没有创建歌单",
                            )
                        }
                        item(key = "saved-playlists-heading") {
                            Spacer(modifier = Modifier.height(MyDensity.SectionGap))
                            MySectionHeading(title = "我收藏的歌单")
                            Spacer(modifier = Modifier.height(MyDensity.PlaylistHeadingToContentGap))
                        }
                        item(key = "saved-playlists") {
                            PlaylistList(
                                playlists = sections.saved,
                                onPlaylistClick = onPlaylistClick,
                                emptyMessage = "还没有收藏歌单",
                            )
                        }
                    }
                } else {
                    if (accountStatusMessage != null) {
                        item(key = "my-account-status") {
                            Text(
                                text = accountStatusMessage,
                                style = MaterialTheme.typography.bodyMedium,
                                color = KcpTheme.colors.textSecondary,
                            )
                            Spacer(modifier = Modifier.height(MyDensity.SectionGap))
                        }
                    }
                    loggedOutLibraryItems(
                        musicEntries = musicSummary.entries,
                        capabilityAccess = capabilityAccess,
                        onMusicEntryClick = { entry ->
                            val access = capabilityAccess(entry.capability())
                            val request = access.loginRequestOrNull()
                            when {
                                request != null -> onLoginRequested(request)
                                access == MyCapabilityAccess.Available ->
                                    onMusicEntryClick(entry.destination())
                                else -> Unit
                            }
                        },
                        onListeningRankClick = {
                            capabilityAccess(MyCapability.ListeningRank).loginRequestOrNull()?.let(onLoginRequested)
                        },
                        onLoginRequested = onLoginRequested,
                    )
                }
            }
        }
        if (managementOpen && sessionState == AccountSessionState.LoggedIn && accountIdentity != null) {
            val content = accountLibraryPresentation as? AccountLibraryPresentationState.Content
            if (content != null && content.accountIdentity == accountIdentity) {
                OwnedPlaylistManagementDialog(
                    authority = managementAuthority,
                    content = content,
                    canDelete = selectedAccountBackend == KugouBackend.STANDARD ||
                        (com.wenking.samoyedmusic.BuildConfig.DEBUG && selectedAccountBackend == KugouBackend.LITE),
                    canRename = selectedAccountBackend == KugouBackend.STANDARD,
                    writePending = accountWritePending,
                    writeState = accountWriteState,
                    onDelete = onDeleteOwnedPlaylists,
                    onRename = onRenameOwnedPlaylist,
                    onOrderSaved = { orderRevision += 1 },
                    onDismiss = { managementOpen = false },
                )
            }
        }
    }
}

internal fun verifiedMyIdentity(
    accountIdentity: AccountIdentity,
    profileSnapshot: ProfileProviderSnapshot? = null,
): MyIdentity = MyIdentity(
    nickname = profileSnapshot?.nickname?.takeIf(String::isNotBlank) ?: "酷狗账号",
    levelLabel = "账号 ID ${accountIdentity.nativeUserId}",
    vipLabel = "VIP",
)

private fun MyMusicEntry.destination(): AppDestination = when (source) {
    MyMusicSource.AccountCollection -> AppDestination.Favorites
    MyMusicSource.DevicePlaybackHistory -> AppDestination.RecentPlayback
    MyMusicSource.DeviceLocalMedia -> AppDestination.LocalDownload
    MyMusicSource.AccountPrivateCloud -> AppDestination.PrivateMusicCloud
}

@Composable
private fun MyAmbientBackground() {
    Canvas(modifier = Modifier.fillMaxSize()) {
        drawCircle(
            color = Color(0xFFA8DFFF).copy(alpha = 0.02f),
            radius = size.minDimension * 0.45f,
            center = Offset(size.width * 0.16f, size.height * 0.25f),
        )
        drawCircle(
            color = Color(0xFFD9D2FF).copy(alpha = 0.02f),
            radius = size.minDimension * 0.40f,
            center = Offset(size.width * 0.86f, size.height * 0.30f),
        )
        drawCircle(
            color = Color.White.copy(alpha = 0.05f),
            radius = size.minDimension * 0.48f,
            center = Offset(size.width * 0.52f, size.height * 0.85f),
        )
    }
}

/**
 * Reusable Milky Glass card matching Wave 3 Figma design token standards (#FFFFFFF5 fill, #00A8FF33 stroke).
 */
@Composable
internal fun MyMilkyGlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(18.dp),
    backgroundColor: Color = Color.White.copy(alpha = 0.96f),
    borderColor: Color = Color(0x3300A8FF),
    borderWidth: Dp = 1.dp,
    elevation: Dp = 2.dp,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    contentDescription: String? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val clickModifier = if (onClick != null) {
        Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
    } else {
        Modifier
    }
    val semanticsModifier = if (contentDescription != null) {
        Modifier.semantics {
            role = Role.Button
            this.contentDescription = contentDescription
        }
    } else {
        Modifier
    }

    Surface(
        modifier = modifier
            .border(borderWidth, borderColor, shape)
            .clip(shape)
            .then(semanticsModifier)
            .then(clickModifier),
        shape = shape,
        color = backgroundColor,
        shadowElevation = elevation,
    ) {
        Box(content = content)
    }
}

@Composable
private fun MyIdentityHeader(
    identity: MyIdentity,
    avatarUrl: String?,
    backgroundUrl: String?,
    staticBackgroundUrl: String?,
    showProfileBackground: Boolean,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    MyMilkyGlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 74.dp),
        shape = RoundedCornerShape(20.dp),
        onClick = onClick,
        enabled = enabled,
        contentDescription = "打开个人主页",
    ) {
        if (showProfileBackground) {
            ProfileBackgroundLayer(
                backgroundUrl = backgroundUrl,
                staticBackgroundUrl = staticBackgroundUrl,
                scrimColor = Color.White.copy(alpha = 0.78f),
                modifier = Modifier.matchParentSize(),
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            MyIdentityAvatar(avatarUrl = avatarUrl)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = identity.nickname,
                        style = MaterialTheme.typography.titleLarge,
                        fontSize = 16.sp,
                        lineHeight = 20.sp,
                        color = Color(0xFF1D2129),
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Box(
                        modifier = Modifier
                            .height(18.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color(0x1400A8FF))
                            .border(1.dp, Color(0xCC00A8FF), RoundedCornerShape(999.dp))
                            .padding(horizontal = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = identity.vipLabel.ifBlank { "VIP" },
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 10.sp,
                            lineHeight = 12.sp,
                            color = Color(0xFF00A8FF),
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
                Text(
                    text = "${identity.levelLabel} · 酷狗音乐用户",
                    style = MaterialTheme.typography.bodyMedium,
                    fontSize = 12.sp,
                    lineHeight = 15.sp,
                    color = Color(0xFF86909C),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            KcpIcon(
                graphic = KcpIconGraphic.ChevronRight,
                tint = Color(0xFF86909C),
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
internal fun MyIdentityAvatar(
    modifier: Modifier = Modifier,
    avatarUrl: String? = null,
) {
    Box(
        modifier = modifier
            .size(MyDensity.IdentityAvatarSize)
            .clip(CircleShape)
            .border(2.dp, Color.White.copy(alpha = 0.85f), CircleShape)
            .background(
                Brush.linearGradient(
                    listOf(Color(0xFFFCEADE), Color(0xFFD6E4F0)),
                ),
            ),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                color = Color(0xFF6F5D68),
                radius = size.minDimension * 0.23f,
                center = Offset(size.width * 0.50f, size.height * 0.29f),
            )
            drawCircle(
                color = Color(0xFFFFE8DD),
                radius = size.minDimension * 0.16f,
                center = Offset(size.width * 0.52f, size.height * 0.38f),
            )
            drawOval(
                color = Color(0xFF9C7790),
                topLeft = Offset(size.width * 0.25f, size.height * 0.58f),
                size = Size(size.width * 0.54f, size.height * 0.42f),
            )
        }
        avatarUrl?.takeIf(String::isNotBlank)?.let { url ->
            AsyncImage(
                model = url,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
    }
}

@Composable
internal fun MySectionHeading(
    title: String,
    actions: @Composable (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(4.dp)
                .height(18.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(Color(0xFF0088FF)),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = title,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.titleMedium,
            fontSize = 16.sp,
            lineHeight = 20.sp,
            color = Color(0xFF1D2129),
            fontWeight = FontWeight.SemiBold,
        )
        if (actions != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                content = { actions() },
            )
        }
    }
}

@Composable
internal fun MyMusicEntries(
    entries: List<MyMusicEntry>,
    onEntryClick: (MyMusicEntry) -> Unit,
    artworkUrlsBySource: Map<MyMusicSource, List<String?>> = emptyMap(),
    loggedOut: Boolean = false,
    recovering: Boolean = false,
    isEntryEnabled: (MyMusicEntry) -> Boolean = { true },
    detailLabel: (MyMusicEntry) -> String? = { null },
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val columnCount = when {
            maxWidth >= FourColumnBreakpoint -> 4
            else -> 2 // PHONE_A: 2x2 grid on phone and compact widths, 4 on Pad wide!
        }
        val isNarrowPhone = maxWidth < TwoColumnBreakpoint
        val cardHeight = if (columnCount == 4) {
            MyDensity.ExpandedMusicCardHeight
        } else if (isNarrowPhone) {
            90.dp
        } else {
            MyDensity.StackedMusicCardHeight
        }
        val cardSpacing = if (isNarrowPhone) 10.dp else 14.dp

        Column(verticalArrangement = Arrangement.spacedBy(cardSpacing)) {
            entries.chunked(columnCount).forEach { rowEntries ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(cardSpacing),
                ) {
                    rowEntries.forEach { entry ->
                        MyMusicCard(
                            entry = entry,
                            artworkUrls = artworkUrlsBySource[entry.source].orEmpty(),
                            onClick = { onEntryClick(entry) },
                            loggedOut = loggedOut,
                            recovering = recovering,
                            enabled = isEntryEnabled(entry),
                            detailLabelOverride = detailLabel(entry),
                            isPhoneCompact = isNarrowPhone,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = cardHeight),
                        )
                    }
                    repeat(columnCount - rowEntries.size) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun MyMusicCard(
    entry: MyMusicEntry,
    artworkUrls: List<String?>,
    onClick: () -> Unit,
    loggedOut: Boolean,
    recovering: Boolean,
    enabled: Boolean,
    detailLabelOverride: String? = null,
    isPhoneCompact: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val detailLabel = when {
        detailLabelOverride != null -> detailLabelOverride
        loggedOut -> entry.loggedOutDetailLabel()
        recovering && entry.capability().requiresAccount -> "账号恢复中"
        else -> entry.countLabel
    }
    MyMilkyGlassCard(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        onClick = onClick,
        enabled = enabled,
        contentDescription = "${entry.title}，$detailLabel",
    ) {
        if (isPhoneCompact) {
            // PHONE_A 2x2 card compact presentation (Figma 1210:6152)
            Box(modifier = Modifier.fillMaxSize()) {
                // Top-Left Category Icon
                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(start = 14.dp, top = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xxs),
                ) {
                    MyGraphicIcon(
                        graphic = entry.source.graphic(),
                        tint = Color(0xFF00A8FF),
                        modifier = Modifier.size(20.dp),
                    )
                    if (loggedOut && entry.capability().requiresAccount) {
                        MyGraphicIcon(
                            graphic = MyGraphic.Lock,
                            tint = Color(0xFF86909C),
                            modifier = Modifier.size(12.dp),
                        )
                    }
                    if (recovering && entry.capability().requiresAccount) {
                        MyGraphicIcon(
                            graphic = MyGraphic.Lock,
                            tint = Color(0xFF86909C),
                            modifier = Modifier.size(12.dp),
                        )
                    }
                }

                // Artwork stack on the left below icon
                val hasArtworks = artworkUrls.any { !it.isNullOrBlank() }
                if (hasArtworks) {
                    // Back artwork
                    val backArt = metadataArtworkModel(artworkUrls.getOrNull(1))
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(start = 24.dp, top = 18.dp)
                            .size(40.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFFE6F1FB))
                            .border(0.8.dp, Color.White.copy(alpha = 0.9f), RoundedCornerShape(8.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (backArt != null) {
                            AsyncImage(
                                model = backArt,
                                contentDescription = null,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop,
                            )
                        } else {
                            Text("♪", color = Color(0xFFB2C8DD), fontSize = 16.sp)
                        }
                    }

                    // Front artwork with shadow
                    val frontArt = metadataArtworkModel(artworkUrls.firstOrNull())
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(start = 14.dp, top = 28.dp)
                            .size(40.dp)
                            .shadow(4.dp, RoundedCornerShape(8.dp))
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFFE6F1FB))
                            .border(0.8.dp, Color.White.copy(alpha = 0.9f), RoundedCornerShape(8.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (frontArt != null) {
                            AsyncImage(
                                model = frontArt,
                                contentDescription = null,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop,
                            )
                        } else {
                            Text("♪", color = Color(0xFFB2C8DD), fontSize = 16.sp)
                        }
                    }
                }

                // Title & Count: positioned to the right of artwork or left-aligned if empty
                val textStartPadding = if (hasArtworks) 72.dp else 14.dp
                val textTopPadding = if (hasArtworks) 22.dp else 34.dp
                Column(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(start = textStartPadding, top = textTopPadding, end = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = entry.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontSize = 16.sp,
                        lineHeight = 20.sp,
                        color = Color(0xFF1D2129),
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = detailLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        fontSize = 12.sp,
                        lineHeight = 15.sp,
                        color = Color(0xFF86909C),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        } else {
            // Pad 4-column / Wide layout completely unchanged
            Box(modifier = Modifier.fillMaxSize()) {
                // Three truthful top-of-list artworks. Missing evidence stays a neutral
                // placeholder; fixed Discover assets must never masquerade as real songs.
                for (index in 2 downTo 0) {
                    val artwork = metadataArtworkModel(artworkUrls.getOrNull(index))
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = (10 + index * 4).dp, end = (26 - index * 10).dp)
                            .size(50.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(Color(0xFFE6F1FB))
                            .border(0.8.dp, Color.White.copy(alpha = 0.9f), RoundedCornerShape(9.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (artwork != null) {
                            AsyncImage(
                                model = artwork,
                                contentDescription = null,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop,
                            )
                        } else {
                            Text("♪", color = Color(0xFFB2C8DD), fontSize = 18.sp)
                        }
                    }
                }

                // Top-Left Category Icon
                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(start = 16.dp, top = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xxs),
                ) {
                    MyGraphicIcon(
                        graphic = entry.source.graphic(),
                        tint = Color(0xFF0088FF),
                        modifier = Modifier.size(24.dp),
                    )
                    if (loggedOut && entry.capability().requiresAccount) {
                        MyGraphicIcon(
                            graphic = MyGraphic.Lock,
                            tint = Color(0xFF86909C),
                            modifier = Modifier.size(14.dp),
                        )
                    }
                    if (recovering && entry.capability().requiresAccount) {
                        MyGraphicIcon(
                            graphic = MyGraphic.Lock,
                            tint = Color(0xFF86909C),
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }

                // Bottom-Left Title & Count
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 16.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = entry.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontSize = 15.sp,
                        lineHeight = 18.sp,
                        color = Color(0xFF1D2129),
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = detailLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        fontSize = 12.sp,
                        lineHeight = 15.sp,
                        color = Color(0xFF86909C),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                // Bottom-Right Chevron
                KcpIcon(
                    graphic = KcpIconGraphic.ChevronRight,
                    tint = Color(0xFF86909C),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 16.dp, bottom = 14.dp)
                        .size(16.dp),
                )
            }
        }
    }
}

@Composable
internal fun ListeningRankEntry(
    summary: ListeningRankSummary,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    ListeningRankEntry(
        title = summary.title,
        detail = summary.summary,
        onClick = onClick,
        enabled = enabled,
    )
}

@Composable
private fun ListeningRankEntry(
    title: String,
    detail: String,
    onClick: () -> Unit,
    enabled: Boolean,
) {
    MyMilkyGlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = MyDensity.ListeningRankHeight),
        shape = RoundedCornerShape(16.dp),
        onClick = onClick,
        enabled = enabled,
        contentDescription = "听歌排行，账号听歌统计",
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(MyDensity.ListeningRankIconSize)
                    .clip(CircleShape)
                    .background(
                        Brush.linearGradient(
                            listOf(Color(0xFFBFEBFF), Color(0x8CE0F5FF)),
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                MyGraphicIcon(
                    graphic = MyGraphic.Trophy,
                    tint = Color(0xFF0088FF),
                    modifier = Modifier.size(16.dp),
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontSize = 15.sp,
                lineHeight = 18.sp,
                color = Color(0xFF1D2129),
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            Text(
                text = detail,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                fontSize = 12.sp,
                lineHeight = 15.sp,
                color = Color(0xFF86909C),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (enabled) {
                KcpIcon(
                    graphic = KcpIconGraphic.ChevronRight,
                    tint = Color(0xFF86909C),
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun RecoveringAccountPlaceholder() {
    MyMilkyGlassCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
    ) {
        Text(
            text = "账号恢复中",
            modifier = Modifier.padding(KcpSpacing.md),
            style = MaterialTheme.typography.bodyMedium,
            color = KcpTheme.colors.textSecondary,
        )
    }
}

@Composable
private fun PlaylistAction(
    label: String,
    graphic: MyGraphic,
    onClick: () -> Unit,
    anchoredContent: (@Composable () -> Unit)? = null,
) {
    Box {
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = Color.White.copy(alpha = 0.96f),
            shadowElevation = 1.dp,
            modifier = Modifier
                .height(32.dp)
                .border(1.dp, Color(0x4D00A8FF), RoundedCornerShape(999.dp))
                .clip(RoundedCornerShape(999.dp))
                .clickable(role = Role.Button, onClick = onClick)
                .semantics {
                    role = Role.Button
                    contentDescription = label
                },
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                MyGraphicIcon(
                    graphic = graphic,
                    tint = Color(0xFF0088FF),
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    fontSize = 12.sp,
                    lineHeight = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color(0xFF0088FF),
                )
            }
        }
        anchoredContent?.invoke()
    }
}

@Composable
private fun PlaylistList(
    playlists: List<PlaylistSummary>,
    onPlaylistClick: (PlaylistSummary) -> Unit,
    emptyMessage: String,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        if (playlists.isEmpty()) {
            PlaylistColumn(
                playlists = emptyList(),
                onPlaylistClick = onPlaylistClick,
                emptyMessage = emptyMessage,
                modifier = Modifier.fillMaxWidth(),
            )
        } else if (maxWidth >= 600.dp) {
            // Alternating even/odd split gives natural left-to-right reading order (matching Figma 01-02, 03-04, 05-06)
            val leftPlaylists = playlists.filterIndexed { index, _ -> index % 2 == 0 }
            val rightPlaylists = playlists.filterIndexed { index, _ -> index % 2 == 1 }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                PlaylistColumn(
                    playlists = leftPlaylists,
                    onPlaylistClick = onPlaylistClick,
                    emptyMessage = emptyMessage,
                    modifier = Modifier.weight(1f),
                )
                if (rightPlaylists.isNotEmpty()) {
                    PlaylistColumn(
                        playlists = rightPlaylists,
                        onPlaylistClick = onPlaylistClick,
                        emptyMessage = emptyMessage,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        } else {
            PlaylistColumn(
                playlists = playlists,
                onPlaylistClick = onPlaylistClick,
                emptyMessage = emptyMessage,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun PlaylistColumn(
    playlists: List<PlaylistSummary>,
    onPlaylistClick: (PlaylistSummary) -> Unit,
    emptyMessage: String,
    modifier: Modifier = Modifier,
) {
    MyMilkyGlassCard(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (playlists.isEmpty()) {
                Text(
                    text = emptyMessage,
                    modifier = Modifier.padding(16.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    fontSize = 12.sp,
                    color = Color(0xFF86909C),
                )
            } else {
                playlists.forEachIndexed { index, playlist ->
                    PlaylistRow(
                        playlist = playlist,
                        onClick = { onPlaylistClick(playlist) },
                    )
                    if (index != playlists.lastIndex) {
                        HorizontalDivider(
                            modifier = Modifier.padding(
                                start = 16.dp + MyDensity.PlaylistArtworkSize + 12.dp,
                                end = 16.dp,
                            ),
                            thickness = 0.6.dp,
                            color = Color(0x0D14294D),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaylistRow(
    playlist: PlaylistSummary,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = MyDensity.PlaylistRowHeight)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = "歌单${playlist.title}，${playlist.songCount ?: 0}首"
            }
            .padding(horizontal = 16.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PlaylistArtwork(style = FakeMyData.playlistArtworkStyle(playlist.id))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = playlist.title,
                style = MaterialTheme.typography.bodyLarge,
                fontSize = 13.sp,
                lineHeight = 16.sp,
                color = Color(0xFF1D2129),
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = buildString {
                    playlist.songCount?.let { append("${it}首") }
                    playlist.description?.takeIf(String::isNotBlank)?.let {
                        if (isNotEmpty()) append(" · ")
                        append(it)
                    }
                },
                style = MaterialTheme.typography.bodyMedium,
                fontSize = 11.sp,
                lineHeight = 14.sp,
                color = Color(0xFF86909C),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PlaylistArtwork(style: MyArtworkStyle) {
    Box(
        modifier = Modifier
            .size(MyDensity.PlaylistArtworkSize)
            .clip(RoundedCornerShape(8.dp))
            .background(Brush.linearGradient(myArtworkPalette(style))),
    ) {
        ArtworkAtmosphere(style = style, modifier = Modifier.fillMaxSize())
    }
}

@Composable
private fun ArtworkAtmosphere(
    style: MyArtworkStyle,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val index = style.ordinal
        drawCircle(
            color = Color.White.copy(alpha = 0.44f),
            radius = size.minDimension * (0.24f + (index % 3) * 0.04f),
            center = Offset(size.width * 0.74f, size.height * 0.24f),
        )
        drawPath(
            path = Path().apply {
                moveTo(0f, size.height * 0.78f)
                cubicTo(
                    size.width * 0.24f,
                    size.height * (0.50f + index * 0.015f),
                    size.width * 0.52f,
                    size.height * 0.90f,
                    size.width,
                    size.height * 0.50f,
                )
                lineTo(size.width, size.height)
                lineTo(0f, size.height)
                close()
            },
            color = Color(0xFF31547A).copy(alpha = 0.18f),
        )
    }
}

private enum class MyGraphic {
    Heart,
    Clock,
    Local,
    Cloud,
    Trophy,
    Add,
    Sort,
    Refresh,
    Lock,
}

private fun MyMusicSource.graphic(): MyGraphic = when (this) {
    MyMusicSource.AccountCollection -> MyGraphic.Heart
    MyMusicSource.DevicePlaybackHistory -> MyGraphic.Clock
    MyMusicSource.DeviceLocalMedia -> MyGraphic.Local
    MyMusicSource.AccountPrivateCloud -> MyGraphic.Cloud
}

@Composable
private fun MyGraphicIcon(
    graphic: MyGraphic,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val stroke = 2.dp.toPx()
        val w = size.width
        val h = size.height
        when (graphic) {
            MyGraphic.Heart -> drawPath(
                path = Path().apply {
                    moveTo(w * 0.50f, h * 0.82f)
                    cubicTo(w * 0.42f, h * 0.70f, w * 0.18f, h * 0.55f, w * 0.18f, h * 0.34f)
                    cubicTo(w * 0.18f, h * 0.17f, w * 0.39f, h * 0.12f, w * 0.50f, h * 0.29f)
                    cubicTo(w * 0.61f, h * 0.12f, w * 0.82f, h * 0.17f, w * 0.82f, h * 0.34f)
                    cubicTo(w * 0.82f, h * 0.55f, w * 0.58f, h * 0.70f, w * 0.50f, h * 0.82f)
                },
                color = tint,
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )

            MyGraphic.Clock -> {
                drawCircle(tint, radius = w * 0.32f, center = Offset(w * 0.5f, h * 0.5f), style = Stroke(stroke))
                drawLine(tint, Offset(w * 0.5f, h * 0.5f), Offset(w * 0.5f, h * 0.30f), stroke, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.5f, h * 0.5f), Offset(w * 0.66f, h * 0.58f), stroke, StrokeCap.Round)
            }

            MyGraphic.Local -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.18f, h * 0.38f),
                    size = Size(w * 0.64f, h * 0.38f),
                    cornerRadius = CornerRadius(w * 0.06f),
                    style = Stroke(stroke),
                )
                drawLine(tint, Offset(w * 0.5f, h * 0.17f), Offset(w * 0.5f, h * 0.50f), stroke, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.38f, h * 0.39f), Offset(w * 0.5f, h * 0.51f), stroke, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.62f, h * 0.39f), Offset(w * 0.5f, h * 0.51f), stroke, StrokeCap.Round)
            }

            MyGraphic.Cloud -> drawPath(
                path = Path().apply {
                    moveTo(w * 0.28f, h * 0.68f)
                    cubicTo(w * 0.11f, h * 0.66f, w * 0.13f, h * 0.43f, w * 0.31f, h * 0.42f)
                    cubicTo(w * 0.36f, h * 0.18f, w * 0.67f, h * 0.17f, w * 0.72f, h * 0.42f)
                    cubicTo(w * 0.88f, h * 0.45f, w * 0.87f, h * 0.66f, w * 0.72f, h * 0.68f)
                    close()
                },
                color = tint,
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )

            MyGraphic.Trophy -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.32f, h * 0.20f),
                    size = Size(w * 0.36f, h * 0.35f),
                    cornerRadius = CornerRadius(w * 0.05f),
                    style = Stroke(stroke),
                )
                drawArc(tint, 90f, 180f, false, Offset(w * 0.15f, h * 0.25f), Size(w * 0.28f, h * 0.24f), style = Stroke(stroke))
                drawArc(tint, 270f, 180f, false, Offset(w * 0.57f, h * 0.25f), Size(w * 0.28f, h * 0.24f), style = Stroke(stroke))
                drawLine(tint, Offset(w * 0.5f, h * 0.55f), Offset(w * 0.5f, h * 0.72f), stroke, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.35f, h * 0.78f), Offset(w * 0.65f, h * 0.78f), stroke, StrokeCap.Round)
            }

            MyGraphic.Add -> {
                drawCircle(tint, radius = w * 0.34f, center = Offset(w * 0.5f, h * 0.5f), style = Stroke(stroke))
                drawLine(tint, Offset(w * 0.5f, h * 0.33f), Offset(w * 0.5f, h * 0.67f), stroke, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.33f, h * 0.5f), Offset(w * 0.67f, h * 0.5f), stroke, StrokeCap.Round)
            }

            MyGraphic.Refresh -> {
                drawArc(
                    color = tint, startAngle = 42f, sweepAngle = 286f, useCenter = false,
                    topLeft = Offset(w * 0.18f, h * 0.18f),
                    size = Size(w * 0.64f, h * 0.64f),
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
                drawLine(tint, Offset(w * 0.75f, h * 0.22f), Offset(w * 0.85f, h * 0.43f), stroke, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.75f, h * 0.22f), Offset(w * 0.57f, h * 0.25f), stroke, StrokeCap.Round)
            }

            MyGraphic.Sort -> {
                drawLine(tint, Offset(w * 0.18f, h * 0.30f), Offset(w * 0.78f, h * 0.30f), stroke, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.30f, h * 0.50f), Offset(w * 0.78f, h * 0.50f), stroke, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.46f, h * 0.70f), Offset(w * 0.78f, h * 0.70f), stroke, StrokeCap.Round)
            }

            MyGraphic.Lock -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.22f, h * 0.44f),
                    size = Size(w * 0.56f, h * 0.42f),
                    cornerRadius = CornerRadius(w * 0.08f),
                    style = Stroke(stroke),
                )
                drawArc(
                    color = tint,
                    startAngle = 180f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = Offset(w * 0.31f, h * 0.16f),
                    size = Size(w * 0.38f, h * 0.52f),
                    style = Stroke(stroke),
                )
            }
        }
    }
}

private fun myArtworkPalette(style: MyArtworkStyle): List<Color> = when (style) {
    MyArtworkStyle.CloudDay -> listOf(Color(0xFFA8CCF3), Color(0xFFDCEBFA), Color(0xFFF4DDEA))
    MyArtworkStyle.Sunset -> listOf(Color(0xFFC9B5E8), Color(0xFFF0C5C8), Color(0xFFF7DDAD))
    MyArtworkStyle.Glacier -> listOf(Color(0xFFB0D7F4), Color(0xFFDDEDF9), Color(0xFFC8D5EF))
    MyArtworkStyle.Sky -> listOf(Color(0xFF8FC8EF), Color(0xFFCBE5F7), Color(0xFFF1F4FF))
    MyArtworkStyle.Moon -> listOf(Color(0xFF40577F), Color(0xFF7B86A8), Color(0xFFD9D6E7))
    MyArtworkStyle.Transit -> listOf(Color(0xFF87A9BA), Color(0xFFD3DFDF), Color(0xFFF0D4B8))
    MyArtworkStyle.Study -> listOf(Color(0xFF94725B), Color(0xFFD1AC87), Color(0xFFF1DAB8))
    MyArtworkStyle.Bloom -> listOf(Color(0xFFBBD7A3), Color(0xFFE8E3B4), Color(0xFFF3CED2))
}

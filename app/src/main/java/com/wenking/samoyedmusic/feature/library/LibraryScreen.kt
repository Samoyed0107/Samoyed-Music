package com.wenking.samoyedmusic.feature.library

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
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
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wenking.samoyedmusic.R
import com.wenking.samoyedmusic.core.common.CompactPageVisualPolicy
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.KcpContentLane
import com.wenking.samoyedmusic.core.design.KcpIcon
import com.wenking.samoyedmusic.core.design.KcpIconGraphic
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.design.SoftMaterialLevel
import com.wenking.samoyedmusic.core.design.SoftRaisedBox
import com.wenking.samoyedmusic.core.design.softArtworkTileShadow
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
            val isPhone = CompactPageVisualPolicy.isPhoneCompact(screenWidth)
            val sectionGap = if (isPhone) 14.dp else MyDensity.SectionGap
            var phoneOverflowOpen by remember { mutableStateOf(false) }
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxSize(),
                contentPadding = PaddingValues(
                    top = if (isPhone) CompactPageVisualPolicy.PhoneTopContentInset else MyDensity.PageTopPadding,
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
                            isPhone = isPhone,
                            onClick = onProfileClick,
                        )
                    }
                    item(key = "my-music-heading") {
                        Spacer(modifier = Modifier.height(sectionGap))
                        MySectionHeading(title = "我的音乐", isPhone = isPhone)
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
                        Spacer(modifier = Modifier.height(sectionGap))
                        ListeningRankEntry(
                            title = FakeMyData.listeningRank.title,
                            detail = access.presentationLabel() ?: FakeMyData.listeningRank.summary,
                            onClick = {
                                access.loginRequestOrNull()?.let(onLoginRequested)
                                    ?: if (access == MyCapabilityAccess.Available) onListeningRankClick() else Unit
                            },
                            enabled = access == MyCapabilityAccess.Available || access.loginRequestOrNull() != null,
                            isPhone = isPhone,
                        )
                    }
                    val playlistAccess = capabilityAccess(MyCapability.SyncedPlaylists)
                    if (playlistAccess != MyCapabilityAccess.Available) {
                        item(key = "account-playlists-capability") {
                            Spacer(modifier = Modifier.height(sectionGap))
                            MySectionHeading(title = "我的歌单", isPhone = isPhone)
                            Spacer(modifier = Modifier.height(MyDensity.HeadingToContentGap))
                            Text(
                                text = playlistAccess.presentationLabel() ?: "账号歌单暂不可用",
                                style = MaterialTheme.typography.bodyMedium,
                                color = KcpTheme.colors.textSecondary,
                            )
                        }
                    } else if (accountPlaylistStatusMessage != null) {
                        item(key = "account-playlists-status") {
                            Spacer(modifier = Modifier.height(sectionGap))
                            MySectionHeading(
                                title = "我的歌单",
                                isPhone = isPhone,
                                actions = {
                                    PlaylistAction("刷新", MyGraphic.Refresh, onRefreshPlaylists, compact = isPhone)
                                },
                            )
                            Spacer(modifier = Modifier.height(MyDensity.HeadingToContentGap))
                            Text(
                                text = accountPlaylistStatusMessage,
                                style = MaterialTheme.typography.bodyMedium,
                                color = KcpTheme.colors.textSecondary,
                            )
                        }
                    } else {
                        item(key = "owned-playlists-heading") {
                            Spacer(modifier = Modifier.height(sectionGap))
                            MySectionHeading(
                                title = "我创建的歌单",
                                count = if (isPhone) sections.owned.size else null,
                                isPhone = isPhone,
                                actions = {
                                    if (isPhone) {
                                        val hasPrimaryPill = allowOwnedPlaylistCreate || allowOwnedPlaylistSort
                                        if (!hasPrimaryPill) {
                                            PlaylistAction(
                                                label = "刷新",
                                                graphic = MyGraphic.Refresh,
                                                onClick = onRefreshPlaylists,
                                                compact = true,
                                            )
                                        } else {
                                            if (allowOwnedPlaylistCreate) {
                                                PlaylistAction(
                                                    label = "新建歌单",
                                                    graphic = MyGraphic.Add,
                                                    onClick = onCreatePlaylist,
                                                    compact = true,
                                                )
                                            }
                                            if (allowOwnedPlaylistSort) {
                                                PlaylistAction(
                                                    label = "管理",
                                                    graphic = MyGraphic.Sort,
                                                    onClick = { managementOpen = true },
                                                    compact = true,
                                                )
                                            }
                                            Box {
                                                PlaylistMoreAction(
                                                    contentDescription = "更多歌单操作",
                                                    onClick = { phoneOverflowOpen = true },
                                                )
                                                DropdownMenu(
                                                    expanded = phoneOverflowOpen,
                                                    onDismissRequest = { phoneOverflowOpen = false },
                                                ) {
                                                    DropdownMenuItem(
                                                        text = { Text("刷新歌单") },
                                                        onClick = {
                                                            phoneOverflowOpen = false
                                                            onRefreshPlaylists()
                                                        },
                                                    )
                                                }
                                            }
                                        }
                                    } else {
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
                                    }
                                },
                            )
                            Spacer(modifier = Modifier.height(MyDensity.PlaylistHeadingToContentGap))
                        }
                        item(key = "owned-playlists") {
                            PlaylistList(
                                playlists = sections.owned,
                                onPlaylistClick = onPlaylistClick,
                                onMoreClick = null,
                                emptyMessage = "还没有创建歌单",
                                isPhone = isPhone,
                            )
                        }
                        item(key = "saved-playlists-heading") {
                            Spacer(modifier = Modifier.height(sectionGap))
                            MySectionHeading(
                                title = "我收藏的歌单",
                                count = if (isPhone) sections.saved.size else null,
                                isPhone = isPhone,
                            )
                            Spacer(modifier = Modifier.height(MyDensity.PlaylistHeadingToContentGap))
                        }
                        item(key = "saved-playlists") {
                            PlaylistList(
                                playlists = sections.saved,
                                onPlaylistClick = onPlaylistClick,
                                onMoreClick = null,
                                emptyMessage = "还没有收藏歌单",
                                isPhone = isPhone,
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
                            Spacer(modifier = Modifier.height(sectionGap))
                        }
                    }
                    loggedOutLibraryItems(
                        musicEntries = musicSummary.entries,
                        capabilityAccess = capabilityAccess,
                        isPhone = isPhone,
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
 * Reusable Milky Porcelain Relief card honoring Wave 3 Samoyed tokens with 3.0 directional depth.
 */
@Composable
internal fun MyMilkyGlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(18.dp),
    @Suppress("UNUSED_PARAMETER") backgroundColor: Color = Color.White.copy(alpha = 0.96f),
    @Suppress("UNUSED_PARAMETER") borderColor: Color = Color(0x3300A8FF),
    @Suppress("UNUSED_PARAMETER") borderWidth: Dp = 1.dp,
    @Suppress("UNUSED_PARAMETER") elevation: Dp = 2.dp,
    materialLevel: SoftMaterialLevel = SoftMaterialLevel.MyBarModerate,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    contentDescription: String? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val clickModifier = if (onClick != null) {
        Modifier.clickable(
            interactionSource = interactionSource,
            indication = LocalIndication.current,
            enabled = enabled,
            role = Role.Button,
            onClick = onClick,
        )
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

    SoftRaisedBox(
        shape = shape,
        level = materialLevel,
        interactionSource = if (onClick != null) interactionSource else null,
        modifier = modifier
            .alpha(if (enabled || onClick == null) 1f else 0.45f)
            .then(semanticsModifier)
            .then(clickModifier),
        content = content,
    )
}

@Composable
private fun MyIdentityHeader(
    identity: MyIdentity,
    avatarUrl: String?,
    backgroundUrl: String?,
    staticBackgroundUrl: String?,
    showProfileBackground: Boolean,
    isPhone: Boolean = false,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    MyMilkyGlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 74.dp),
        shape = RoundedCornerShape(20.dp),
        materialLevel = SoftMaterialLevel.MyBarModerate,
        onClick = onClick,
        enabled = enabled,
        contentDescription = "打开个人主页",
    ) {
        if (showProfileBackground) {
            ProfileBackgroundLayer(
                backgroundUrl = backgroundUrl,
                staticBackgroundUrl = staticBackgroundUrl,
                scrimColor = Color.White.copy(alpha = 0.68f),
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
            MyIdentityAvatar(
                avatarUrl = avatarUrl,
                avatarSize = if (isPhone) 50.dp else MyDensity.IdentityAvatarSize,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(if (isPhone) 4.dp else 3.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = identity.nickname,
                        modifier = Modifier.weight(1f, fill = false),
                        style = MaterialTheme.typography.titleLarge,
                        fontSize = if (isPhone) 17.sp else 16.sp,
                        lineHeight = if (isPhone) 21.sp else 20.sp,
                        color = Color(0xFF1D2129),
                        fontWeight = if (isPhone) FontWeight.Bold else FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Box(
                        modifier = Modifier
                            .heightIn(min = 18.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color(0x1400A8FF))
                            .border(1.dp, Color(0xCC00A8FF), RoundedCornerShape(999.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = identity.vipLabel.ifBlank { "VIP" },
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 10.sp,
                            lineHeight = 12.sp,
                            color = Color(0xFF00A8FF),
                            fontWeight = if (isPhone) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
                Text(
                    text = "${identity.levelLabel} · 酷狗音乐用户",
                    style = MaterialTheme.typography.bodyMedium,
                    fontSize = if (isPhone) 13.sp else 12.sp,
                    lineHeight = if (isPhone) 16.sp else 15.sp,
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
    avatarSize: Dp = MyDensity.IdentityAvatarSize,
) {
    Box(
        modifier = modifier
            .size(avatarSize)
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
    count: Int? = null,
    isPhone: Boolean = false,
    actions: @Composable (() -> Unit)? = null,
) {
    if (isPhone) {
        val titleContent: @Composable () -> Unit = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .width(3.5.dp)
                        .height(15.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color(0xFF0088FF)),
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontSize = 16.sp,
                    lineHeight = 20.sp,
                    color = Color(0xFF1D2129),
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
                if (count != null) {
                    Text(
                        text = count.toString(),
                        style = MaterialTheme.typography.bodyMedium,
                        fontSize = 13.sp,
                        lineHeight = 16.sp,
                        color = Color(0xFF86909C),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
        if (actions == null) {
            Box(modifier = Modifier.fillMaxWidth()) {
                titleContent()
            }
        } else {
            // Keep heading horizontal: place actions on the right when space permits,
            // and wrap actions to a second row on narrow / large-font viewports.
            Layout(
                modifier = Modifier.fillMaxWidth(),
                content = {
                    titleContent()
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        content = { actions() },
                    )
                },
            ) { measurables, constraints ->
                val childConstraints = Constraints(maxWidth = constraints.maxWidth)
                val titlePlaceable = measurables[0].measure(childConstraints)
                val actionsPlaceable = measurables[1].measure(childConstraints)
                val gapPx = 8.dp.roundToPx()
                val sameRow = titlePlaceable.width + gapPx + actionsPlaceable.width <= constraints.maxWidth
                val totalWidth = constraints.maxWidth
                val totalHeight = if (sameRow) {
                    maxOf(titlePlaceable.height, actionsPlaceable.height)
                } else {
                    titlePlaceable.height + gapPx + actionsPlaceable.height
                }
                layout(totalWidth, totalHeight) {
                    if (sameRow) {
                        val titleY = (totalHeight - titlePlaceable.height) / 2
                        val actionsY = (totalHeight - actionsPlaceable.height) / 2
                        titlePlaceable.placeRelative(0, titleY)
                        actionsPlaceable.placeRelative(totalWidth - actionsPlaceable.width, actionsY)
                    } else {
                        titlePlaceable.placeRelative(0, 0)
                        actionsPlaceable.placeRelative(0, titlePlaceable.height + gapPx)
                    }
                }
            }
        }
        return
    }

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
        val horizontalSpacing = if (isNarrowPhone) 11.dp else 14.dp
        val verticalSpacing = if (isNarrowPhone) 10.dp else 14.dp
        val cardWidth = (maxWidth - horizontalSpacing * (columnCount - 1)) / columnCount

        Column(verticalArrangement = Arrangement.spacedBy(verticalSpacing)) {
            entries.chunked(columnCount).forEach { rowEntries ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Max),
                    horizontalArrangement = Arrangement.spacedBy(horizontalSpacing),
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
                            cardWidth = cardWidth,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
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
    cardWidth: Dp = 175.dp,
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
        materialLevel = SoftMaterialLevel.MyCardProminent,
        onClick = onClick,
        enabled = enabled,
        contentDescription = "${entry.title}，$detailLabel",
    ) {
        if (isPhoneCompact) {
            // PHONE_A 2x2 card compact presentation (Figma 1210:6152)
            val hasArtworks = artworkUrls.any { !it.isNullOrBlank() }
            val isCompactCard = cardWidth < 168.dp
            val isLargeAccessibilityFont = LocalDensity.current.fontScale >= 1.45f
            val horizontalPadding = if (isCompactCard) 12.dp else 14.dp
            val iconSize = if (isCompactCard) 20.dp else 21.dp
            val showLock = (loggedOut || recovering) && entry.capability().requiresAccount

            @Composable
            fun EntryIconBadge() {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xxs),
                ) {
                    MyDimensionalEntryIcon(
                        source = entry.source,
                        modifier = Modifier.size(iconSize),
                    )
                    if (showLock) {
                        MyGraphicIcon(
                            graphic = MyGraphic.Lock,
                            tint = Color(0xFF86909C),
                            modifier = Modifier.size(12.dp),
                        )
                    }
                }
            }

            @Composable
            fun EntryLabels(modifier: Modifier = Modifier) {
                Column(
                    modifier = modifier,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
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
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            when {
                !hasArtworks -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                start = horizontalPadding,
                                top = 10.dp,
                                end = 10.dp,
                                bottom = 12.dp,
                            ),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        EntryIconBadge()
                        EntryLabels()
                    }
                }

                isLargeAccessibilityFont -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = horizontalPadding, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            EntryIconBadge()
                            Box(modifier = Modifier.size(width = 38.dp, height = 28.dp)) {
                                PhoneMusicArtworkTile(
                                    artworkUrl = artworkUrls.getOrNull(1),
                                    tileSize = 24.dp,
                                    cornerRadius = 6.dp,
                                    elevationAlpha = 0.11f,
                                    blurRadius = 3.dp,
                                    offsetY = 1.dp,
                                    borderAlpha = 0.94f,
                                    fallbackFontSize = 11.sp,
                                    modifier = Modifier.align(Alignment.TopEnd),
                                )
                                PhoneMusicArtworkTile(
                                    artworkUrl = artworkUrls.firstOrNull(),
                                    tileSize = 24.dp,
                                    cornerRadius = 6.dp,
                                    elevationAlpha = 0.16f,
                                    blurRadius = 4.dp,
                                    offsetY = 1.5.dp,
                                    borderAlpha = 0.96f,
                                    fallbackFontSize = 11.sp,
                                    modifier = Modifier.align(Alignment.BottomStart),
                                )
                            }
                        }
                        EntryLabels(modifier = Modifier.fillMaxWidth())
                    }
                }

                else -> {
                    val artSize = if (isCompactCard) 40.dp else 44.dp
                    val backArtStart = if (isCompactCard) 10.dp else 11.dp
                    val backArtTop = if (isCompactCard) 5.dp else 6.dp
                    val frontArtTop = if (isCompactCard) 16.dp else 18.dp
                    val textStartPadding = if (isCompactCard) 70.dp else 77.dp

                    Box(modifier = Modifier.fillMaxSize()) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .padding(start = horizontalPadding),
                        ) {
                            PhoneMusicArtworkTile(
                                artworkUrl = artworkUrls.getOrNull(1),
                                tileSize = artSize,
                                cornerRadius = 8.dp,
                                elevationAlpha = 0.11f,
                                blurRadius = 4.dp,
                                offsetY = 1.5.dp,
                                borderAlpha = 0.94f,
                                fallbackFontSize = 16.sp,
                                modifier = Modifier.padding(start = backArtStart, top = backArtTop),
                            )
                            PhoneMusicArtworkTile(
                                artworkUrl = artworkUrls.firstOrNull(),
                                tileSize = artSize,
                                cornerRadius = 8.dp,
                                elevationAlpha = 0.17f,
                                blurRadius = 6.dp,
                                offsetY = 2.5.dp,
                                borderAlpha = 0.96f,
                                fallbackFontSize = 16.sp,
                                modifier = Modifier.padding(top = frontArtTop),
                            )
                            EntryIconBadge()
                        }

                        EntryLabels(
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .padding(
                                    start = textStartPadding,
                                    top = 12.dp,
                                    end = 8.dp,
                                    bottom = 12.dp,
                                ),
                        )
                    }
                }
            }
        } else {
            // Pad 4-column / Wide layout with sculpted cover occlusion and 3D category icons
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
                            .softArtworkTileShadow(
                                shape = RoundedCornerShape(9.dp),
                                elevationAlpha = if (index == 0) 0.16f else 0.095f,
                                blurRadius = if (index == 0) 6.dp else 4.dp,
                                offsetY = if (index == 0) 2.2.dp else 1.5.dp,
                            )
                            .clip(RoundedCornerShape(9.dp))
                            .background(
                                Brush.linearGradient(
                                    listOf(Color(0xFFEDF6FF), Color(0xFFDCECFB)),
                                ),
                            )
                            .border(0.9.dp, Color.White.copy(alpha = 0.94f), RoundedCornerShape(9.dp)),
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
                            Text("♪", color = Color(0xFF9AC0E0), fontSize = 18.sp)
                        }
                    }
                }

                // Top-Left Dimensional Category Icon
                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(start = 16.dp, top = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xxs),
                ) {
                    MyDimensionalEntryIcon(
                        source = entry.source,
                        modifier = Modifier.size(26.dp),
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
private fun PhoneMusicArtworkTile(
    artworkUrl: String?,
    tileSize: Dp,
    cornerRadius: Dp,
    elevationAlpha: Float,
    blurRadius: Dp,
    offsetY: Dp,
    borderAlpha: Float,
    fallbackFontSize: TextUnit,
    modifier: Modifier = Modifier,
) {
    val artworkModel = metadataArtworkModel(artworkUrl)
    val shape = RoundedCornerShape(cornerRadius)
    Box(
        modifier = modifier
            .size(tileSize)
            .softArtworkTileShadow(
                shape = shape,
                elevationAlpha = elevationAlpha,
                blurRadius = blurRadius,
                offsetY = offsetY,
            )
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(Color(0xFFEDF6FF), Color(0xFFDCECFB)),
                ),
            )
            .border(0.9.dp, Color.White.copy(alpha = borderAlpha), shape),
        contentAlignment = Alignment.Center,
    ) {
        if (artworkModel != null) {
            AsyncImage(
                model = artworkModel,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        } else {
            Text("♪", color = Color(0xFF9AC0E0), fontSize = fallbackFontSize)
        }
    }
}

@Composable
internal fun ListeningRankEntry(
    summary: ListeningRankSummary,
    onClick: () -> Unit,
    enabled: Boolean = true,
    isPhone: Boolean = false,
) {
    ListeningRankEntry(
        title = summary.title,
        detail = summary.summary,
        onClick = onClick,
        enabled = enabled,
        isPhone = isPhone,
    )
}

@Composable
private fun ListeningRankEntry(
    title: String,
    detail: String,
    onClick: () -> Unit,
    enabled: Boolean,
    isPhone: Boolean = false,
) {
    MyMilkyGlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = if (isPhone) 52.dp else MyDensity.ListeningRankHeight),
        shape = RoundedCornerShape(16.dp),
        materialLevel = SoftMaterialLevel.MyBarModerate,
        onClick = onClick,
        enabled = enabled,
        contentDescription = "听歌排行，账号听歌统计",
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = if (isPhone) 14.dp else 16.dp,
                    vertical = if (isPhone) 10.dp else 8.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (isPhone) 10.dp else 12.dp),
        ) {
            SoftRaisedBox(
                shape = CircleShape,
                level = SoftMaterialLevel.ControlCircle,
                modifier = Modifier.size(if (isPhone) 30.dp else 34.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(2.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.linearGradient(
                                listOf(Color(0xFFD5F0FF), Color(0xFFAADFFF)),
                            ),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    MyDimensionalTrophyIcon(
                        modifier = Modifier.size(if (isPhone) 15.dp else 17.dp),
                    )
                }
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontSize = if (isPhone) 14.sp else 15.sp,
                lineHeight = if (isPhone) 17.sp else 18.sp,
                color = Color(0xFF1D2129),
                fontWeight = if (isPhone) FontWeight.Bold else FontWeight.SemiBold,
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
                    modifier = Modifier.size(if (isPhone) 18.dp else 16.dp),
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
    compact: Boolean = false,
    anchoredContent: (@Composable () -> Unit)? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Box {
        SoftRaisedBox(
            shape = RoundedCornerShape(999.dp),
            level = SoftMaterialLevel.ControlPill,
            interactionSource = interactionSource,
            modifier = Modifier
                .heightIn(min = if (compact) 25.dp else 32.dp)
                .clickable(
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    role = Role.Button,
                    onClick = onClick,
                )
                .semantics {
                    role = Role.Button
                    contentDescription = label
                },
        ) {
            Row(
                modifier = Modifier.padding(
                    horizontal = if (compact) 10.dp else 12.dp,
                    vertical = if (compact) 4.dp else 6.dp,
                ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 6.dp),
            ) {
                MyGraphicIcon(
                    graphic = graphic,
                    tint = if (compact) Color(0xFF00A8FF) else Color(0xFF0088FF),
                    modifier = Modifier.size(if (compact) 14.dp else 15.dp),
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    fontSize = 12.sp,
                    lineHeight = 14.sp,
                    fontWeight = if (compact) FontWeight.Normal else FontWeight.Medium,
                    color = if (compact) Color(0xFF00A8FF) else Color(0xFF0088FF),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        anchoredContent?.invoke()
    }
}

@Composable
private fun PlaylistMoreAction(
    contentDescription: String,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    SoftRaisedBox(
        shape = CircleShape,
        level = SoftMaterialLevel.ControlCircle,
        interactionSource = interactionSource,
        modifier = Modifier
            .size(25.dp)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics {
                role = Role.Button
                this.contentDescription = contentDescription
            },
        contentAlignment = Alignment.Center,
    ) {
        HorizontalDotsIcon(
            tint = Color(0xFF00A8FF),
            modifier = Modifier.size(14.dp),
        )
    }
}

@Composable
private fun HorizontalDotsIcon(
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val r = size.minDimension * 0.085f
        val cy = size.height * 0.5f
        drawCircle(tint, radius = r, center = Offset(size.width * 0.23f, cy))
        drawCircle(tint, radius = r, center = Offset(size.width * 0.50f, cy))
        drawCircle(tint, radius = r, center = Offset(size.width * 0.77f, cy))
    }
}

@Composable
private fun PlaylistList(
    playlists: List<PlaylistSummary>,
    onPlaylistClick: (PlaylistSummary) -> Unit,
    emptyMessage: String,
    onMoreClick: ((PlaylistSummary) -> Unit)? = null,
    isPhone: Boolean = false,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        if (playlists.isEmpty()) {
            PlaylistColumn(
                playlists = emptyList(),
                onPlaylistClick = onPlaylistClick,
                onMoreClick = onMoreClick,
                emptyMessage = emptyMessage,
                isPhone = isPhone,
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
                    onMoreClick = onMoreClick,
                    emptyMessage = emptyMessage,
                    isPhone = false,
                    modifier = Modifier.weight(1f),
                )
                if (rightPlaylists.isNotEmpty()) {
                    PlaylistColumn(
                        playlists = rightPlaylists,
                        onPlaylistClick = onPlaylistClick,
                        onMoreClick = onMoreClick,
                        emptyMessage = emptyMessage,
                        isPhone = false,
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
                onMoreClick = onMoreClick,
                emptyMessage = emptyMessage,
                isPhone = isPhone,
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
    onMoreClick: ((PlaylistSummary) -> Unit)? = null,
    isPhone: Boolean = false,
    modifier: Modifier = Modifier,
) {
    MyMilkyGlassCard(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        materialLevel = SoftMaterialLevel.MySectionSubtle,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (isPhone && playlists.isNotEmpty()) {
                        Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    } else {
                        Modifier
                    },
                ),
            verticalArrangement = if (isPhone && playlists.isNotEmpty()) {
                Arrangement.spacedBy(6.dp)
            } else {
                Arrangement.Top
            },
        ) {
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
                        onMoreClick = onMoreClick?.let { callback -> { callback(playlist) } },
                        isPhone = isPhone,
                    )
                    if (!isPhone && index != playlists.lastIndex) {
                        HorizontalDivider(
                            modifier = Modifier.padding(
                                start = 16.dp + MyDensity.PlaylistArtworkSize + 12.dp,
                                end = 16.dp,
                            ),
                            thickness = 0.6.dp,
                            color = Color(0x1014294D),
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
    onMoreClick: (() -> Unit)? = null,
    isPhone: Boolean = false,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = MyDensity.PlaylistRowHeight)
            .then(if (isPhone) Modifier.clip(RoundedCornerShape(12.dp)) else Modifier)
            .background(if (pressed) Color(0x0D00A8FF) else Color.Transparent)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics {
                role = Role.Button
                contentDescription = "歌单${playlist.title}，${playlist.songCount ?: 0}首"
            }
            .padding(
                horizontal = if (isPhone) 4.dp else 16.dp,
                vertical = if (isPhone) 5.dp else 7.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PlaylistArtwork(
            style = FakeMyData.playlistArtworkStyle(playlist.id),
            artworkUrl = playlist.artworkUrl,
            artworkSize = if (isPhone) 42.dp else MyDensity.PlaylistArtworkSize,
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(if (isPhone) 3.dp else 2.dp),
        ) {
            Text(
                text = playlist.title,
                style = MaterialTheme.typography.bodyLarge,
                fontSize = if (isPhone) 14.sp else 13.sp,
                lineHeight = if (isPhone) 20.sp else 16.sp,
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
        if (isPhone && onMoreClick != null) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onMoreClick)
                    .semantics {
                        role = Role.Button
                        contentDescription = "更多操作：${playlist.title}"
                    },
                contentAlignment = Alignment.Center,
            ) {
                HorizontalDotsIcon(
                    tint = Color(0xFF64748B),
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun PlaylistArtwork(
    style: MyArtworkStyle,
    artworkUrl: String? = null,
    artworkSize: Dp = MyDensity.PlaylistArtworkSize,
) {
    val imageModel = metadataArtworkModel(artworkUrl)
    var imageFailed by remember(imageModel) { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .size(artworkSize)
            .clip(RoundedCornerShape(8.dp))
            .background(Brush.linearGradient(myArtworkPalette(style))),
    ) {
        ArtworkAtmosphere(style = style, modifier = Modifier.fillMaxSize())
        if (imageModel != null && !imageFailed) {
            AsyncImage(
                model = imageModel,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                onError = { imageFailed = true },
            )
        }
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
    Add,
    Sort,
    Refresh,
    Lock,
}

@Composable
private fun MyDimensionalEntryIcon(
    source: MyMusicSource,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val rimBrush = Brush.linearGradient(
            colors = listOf(Color.White.copy(alpha = 0.88f), Color.Transparent),
            start = Offset.Zero,
            end = Offset(w, h),
        )
        val bodyBrush = Brush.linearGradient(
            colors = listOf(Color(0xFF56D2FF), Color(0xFF0088FF)),
            start = Offset(0f, 0f),
            end = Offset(w, h),
        )
        val shadowTint = Color(0x2B007BE0)

        when (source) {
            MyMusicSource.AccountCollection -> {
                fun heartPath(dx: Float = 0f, dy: Float = 0f) = Path().apply {
                    moveTo(w * 0.50f + dx, h * 0.84f + dy)
                    cubicTo(
                        w * 0.41f + dx, h * 0.72f + dy,
                        w * 0.14f + dx, h * 0.55f + dy,
                        w * 0.14f + dx, h * 0.34f + dy,
                    )
                    cubicTo(
                        w * 0.14f + dx, h * 0.16f + dy,
                        w * 0.38f + dx, h * 0.12f + dy,
                        w * 0.50f + dx, h * 0.28f + dy,
                    )
                    cubicTo(
                        w * 0.62f + dx, h * 0.12f + dy,
                        w * 0.86f + dx, h * 0.16f + dy,
                        w * 0.86f + dx, h * 0.34f + dy,
                    )
                    cubicTo(
                        w * 0.86f + dx, h * 0.55f + dy,
                        w * 0.59f + dx, h * 0.72f + dy,
                        w * 0.50f + dx, h * 0.84f + dy,
                    )
                    close()
                }
                drawPath(path = heartPath(dy = h * 0.06f), color = shadowTint)
                val main = heartPath()
                drawPath(path = main, brush = bodyBrush)
                drawPath(path = main, brush = rimBrush, style = Stroke(width = 1.dp.toPx(), join = StrokeJoin.Round))
                drawCircle(
                    color = Color.White.copy(alpha = 0.52f),
                    radius = w * 0.085f,
                    center = Offset(w * 0.33f, h * 0.30f),
                )
            }

            MyMusicSource.DevicePlaybackHistory -> {
                val center = Offset(w * 0.5f, h * 0.5f)
                val radius = w * 0.39f
                drawCircle(color = shadowTint, radius = radius, center = Offset(w * 0.5f, h * 0.56f))
                drawCircle(brush = bodyBrush, radius = radius, center = center)
                drawCircle(
                    brush = rimBrush,
                    radius = radius - 0.5.dp.toPx(),
                    center = center,
                    style = Stroke(width = 1.dp.toPx()),
                )
                drawCircle(
                    brush = Brush.verticalGradient(listOf(Color(0xFFFFFFFF), Color(0xFFD9F1FF))),
                    radius = radius * 0.64f,
                    center = center,
                )
                val handStroke = (w * 0.085f).coerceAtLeast(1.6.dp.toPx())
                drawLine(
                    color = Color(0xFF0088FF),
                    start = center,
                    end = Offset(w * 0.5f, h * 0.33f),
                    strokeWidth = handStroke,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = Color(0xFF0088FF),
                    start = center,
                    end = Offset(w * 0.65f, h * 0.57f),
                    strokeWidth = handStroke,
                    cap = StrokeCap.Round,
                )
            }

            MyMusicSource.DeviceLocalMedia -> {
                drawRoundRect(
                    color = shadowTint,
                    topLeft = Offset(w * 0.14f, h * 0.49f),
                    size = Size(w * 0.72f, h * 0.36f),
                    cornerRadius = CornerRadius(w * 0.12f),
                )
                drawRoundRect(
                    brush = bodyBrush,
                    topLeft = Offset(w * 0.14f, h * 0.43f),
                    size = Size(w * 0.72f, h * 0.38f),
                    cornerRadius = CornerRadius(w * 0.12f),
                )
                drawLine(
                    color = Color(0xFFB3EAFF),
                    start = Offset(w * 0.22f, h * 0.46f),
                    end = Offset(w * 0.78f, h * 0.46f),
                    strokeWidth = 1.2.dp.toPx(),
                    cap = StrokeCap.Round,
                )
                // Glossy cyan-white arrow badge sitting above dock
                val arrowStroke = (w * 0.11f).coerceAtLeast(2.dp.toPx())
                drawLine(
                    color = Color(0xFF006BD6).copy(alpha = 0.28f),
                    start = Offset(w * 0.5f, h * 0.18f),
                    end = Offset(w * 0.5f, h * 0.59f),
                    strokeWidth = arrowStroke + 1.dp.toPx(),
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = Color.White,
                    start = Offset(w * 0.5f, h * 0.16f),
                    end = Offset(w * 0.5f, h * 0.56f),
                    strokeWidth = arrowStroke,
                    cap = StrokeCap.Round,
                )
                val chevron = Path().apply {
                    moveTo(w * 0.34f, h * 0.42f)
                    lineTo(w * 0.50f, h * 0.58f)
                    lineTo(w * 0.66f, h * 0.42f)
                }
                drawPath(
                    path = chevron,
                    color = Color.White,
                    style = Stroke(width = arrowStroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }

            MyMusicSource.AccountPrivateCloud -> {
                fun cloudPath(dy: Float = 0f) = Path().apply {
                    moveTo(w * 0.26f, h * 0.73f + dy)
                    cubicTo(
                        w * 0.09f, h * 0.71f + dy,
                        w * 0.10f, h * 0.43f + dy,
                        w * 0.30f, h * 0.42f + dy,
                    )
                    cubicTo(
                        w * 0.35f, h * 0.17f + dy,
                        w * 0.68f, h * 0.16f + dy,
                        w * 0.73f, h * 0.42f + dy,
                    )
                    cubicTo(
                        w * 0.90f, h * 0.45f + dy,
                        w * 0.90f, h * 0.71f + dy,
                        w * 0.73f, h * 0.73f + dy,
                    )
                    close()
                }
                drawPath(path = cloudPath(dy = h * 0.06f), color = shadowTint)
                val cloud = cloudPath()
                drawPath(path = cloud, brush = bodyBrush)
                drawPath(path = cloud, brush = rimBrush, style = Stroke(width = 1.dp.toPx(), join = StrokeJoin.Round))
                drawCircle(
                    color = Color.White.copy(alpha = 0.52f),
                    radius = w * 0.08f,
                    center = Offset(w * 0.44f, h * 0.35f),
                )
            }
        }
    }
}

@Composable
private fun MyDimensionalTrophyIcon(
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val cupBrush = Brush.linearGradient(
            colors = listOf(Color(0xFF39C4FF), Color(0xFF0084F5)),
            start = Offset(0f, 0f),
            end = Offset(w, h),
        )
        val stroke = 1.6.dp.toPx()
        // Side handles
        drawArc(
            color = Color(0xFF0088FF),
            startAngle = 90f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(w * 0.14f, h * 0.23f),
            size = Size(w * 0.25f, h * 0.24f),
            style = Stroke(stroke, cap = StrokeCap.Round),
        )
        drawArc(
            color = Color(0xFF0088FF),
            startAngle = 270f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(w * 0.61f, h * 0.23f),
            size = Size(w * 0.25f, h * 0.24f),
            style = Stroke(stroke, cap = StrokeCap.Round),
        )
        // Filled trophy bowl
        drawRoundRect(
            brush = cupBrush,
            topLeft = Offset(w * 0.30f, h * 0.17f),
            size = Size(w * 0.40f, h * 0.40f),
            cornerRadius = CornerRadius(w * 0.10f),
        )
        // Specular highlight glint on left of bowl
        drawLine(
            color = Color.White.copy(alpha = 0.72f),
            start = Offset(w * 0.38f, h * 0.24f),
            end = Offset(w * 0.38f, h * 0.46f),
            strokeWidth = 1.4.dp.toPx(),
            cap = StrokeCap.Round,
        )
        // Stem and sculpted base
        drawLine(Color(0xFF0088FF), Offset(w * 0.5f, h * 0.57f), Offset(w * 0.5f, h * 0.75f), stroke, StrokeCap.Round)
        drawRoundRect(
            color = Color(0xFF0088FF),
            topLeft = Offset(w * 0.30f, h * 0.74f),
            size = Size(w * 0.40f, h * 0.11f),
            cornerRadius = CornerRadius(w * 0.055f),
        )
    }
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

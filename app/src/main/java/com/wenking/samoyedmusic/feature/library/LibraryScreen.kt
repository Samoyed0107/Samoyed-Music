package com.wenking.samoyedmusic.feature.library

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.KcpContentLane
import com.wenking.samoyedmusic.core.design.GlassLevel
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
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.library.presentation.AccountLibraryPresentationState
import com.wenking.samoyedmusic.feature.account.session.AccountSessionState
import com.wenking.samoyedmusic.feature.account.session.LoginRequest
import com.wenking.samoyedmusic.feature.profile.provider.ProfileProviderSnapshot
import com.wenking.samoyedmusic.feature.library.components.CollectionSortOption
import com.wenking.samoyedmusic.feature.library.components.CollectionSortState
import com.wenking.samoyedmusic.feature.library.components.LibrarySortPicker
import com.wenking.samoyedmusic.feature.library.components.collectionPickerPresentation
import com.wenking.samoyedmusic.feature.playlist.OwnedPlaylistSort
import coil3.compose.AsyncImage

private val FourColumnBreakpoint = 960.dp
private val TwoColumnBreakpoint = 560.dp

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
    val PageBottomPadding = 8.dp
    val SectionGap = 8.dp
    val HeadingToContentGap = 4.dp
    val PlaylistHeadingToContentGap = 2.dp
    val LoggedInIdentityHeight = 56.dp
    val LoggedOutIdentityHeight = 64.dp
    val IdentityAvatarSize = 48.dp
    val ExpandedMusicCardHeight = 112.dp
    val StackedMusicCardHeight = 104.dp
    val CardContentPadding = 12.dp
    val ListeningRankHeight = 56.dp
    val ListeningRankIconSize = 40.dp
    val PlaylistRowHeight = 56.dp
    val PlaylistArtworkSize = 40.dp
    val LoggedOutPlaylistGateHeight = 104.dp
    val LoggedOutPlaylistGateIconSize = 40.dp
}

internal sealed interface RecoveringMyAction {
    data class Navigate(
        val destination: AppDestination,
    ) : RecoveringMyAction

    data object Disabled : RecoveringMyAction
}

internal enum class RecoveringPlaylistContent {
    Placeholder,
}

internal data class RecoveringMyProfilePresentation(
    val visible: Boolean,
    val identity: MyIdentity,
    val avatarUrl: String?,
    val action: RecoveringMyAction,
) {
    val enabled: Boolean
        get() = action is RecoveringMyAction.Navigate
}

internal data class RecoveringMyMusicEntryPresentation(
    val entry: MyMusicEntry,
    val visible: Boolean,
    val action: RecoveringMyAction,
) {
    val enabled: Boolean
        get() = action is RecoveringMyAction.Navigate
}

internal data class RecoveringMyListeningRankPresentation(
    val visible: Boolean,
    val title: String,
    val detail: String,
    val action: RecoveringMyAction,
) {
    val enabled: Boolean
        get() = action is RecoveringMyAction.Navigate
}

internal data class RecoveringMyPlaylistSectionPresentation(
    val visible: Boolean,
    val title: String,
    val content: RecoveringPlaylistContent,
)

internal data class RecoveringMyPresentation(
    val profile: RecoveringMyProfilePresentation,
    val musicEntries: List<RecoveringMyMusicEntryPresentation>,
    val listeningRank: RecoveringMyListeningRankPresentation,
    val createdPlaylists: RecoveringMyPlaylistSectionPresentation,
    val savedPlaylists: RecoveringMyPlaylistSectionPresentation,
)

internal fun recoveringMyPresentation(
    musicSummary: MyMusicSummaryProjection,
): RecoveringMyPresentation = RecoveringMyPresentation(
    profile = RecoveringMyProfilePresentation(
        visible = true,
        identity = MyIdentity(
            nickname = "账号恢复中",
            levelLabel = "正在恢复登录状态",
            vipLabel = "暂不可用",
        ),
        avatarUrl = null,
        action = RecoveringMyAction.Disabled,
    ),
    musicEntries = musicSummary.entries.map { entry ->
        val access = resolveMyCapability(AccountSessionState.Recovering, entry.capability())
        val action = when (access) {
            MyCapabilityAccess.Available -> RecoveringMyAction.Navigate(entry.destination())
            MyCapabilityAccess.ValidationPending,
            MyCapabilityAccess.TemporarilyUnavailable,
            MyCapabilityAccess.NotSupported,
            MyCapabilityAccess.Unavailable,
            -> RecoveringMyAction.Disabled
            is MyCapabilityAccess.LoginRequired -> error(
                "Recovering presentation must not expose account login actions.",
            )
            is MyCapabilityAccess.ReAuthRequired -> error(
                "Recovering presentation must not expose account reauthentication actions.",
            )
        }
        RecoveringMyMusicEntryPresentation(
            entry = if (entry.capability().requiresAccount) {
                entry.copy(countLabel = "账号恢复中")
            } else {
                entry
            },
            visible = true,
            action = action,
        )
    },
    listeningRank = RecoveringMyListeningRankPresentation(
        visible = true,
        title = "我的听歌排行",
        detail = "账号恢复中",
        action = RecoveringMyAction.Disabled,
    ),
    createdPlaylists = RecoveringMyPlaylistSectionPresentation(
        visible = true,
        title = "我创建的歌单",
        content = RecoveringPlaylistContent.Placeholder,
    ),
    savedPlaylists = RecoveringMyPlaylistSectionPresentation(
        visible = true,
        title = "我收藏的歌单",
        content = RecoveringPlaylistContent.Placeholder,
    ),
)

@Composable
fun LibraryScreen(
    sessionState: AccountSessionState,
    accountIdentity: AccountIdentity?,
    profileSnapshot: ProfileProviderSnapshot? = null,
    musicSummary: MyMusicSummaryProjection,
    capabilityAccess: (MyCapability) -> MyCapabilityAccess = { resolveMyCapability(sessionState, it) },
    accountStatusMessage: String? = null,
    modifier: Modifier = Modifier,
    onProfileClick: () -> Unit = {},
    onMusicEntryClick: (AppDestination) -> Unit = {},
    onListeningRankClick: () -> Unit = {},
    onPlaylistClick: (PlaylistSummary) -> Unit = {},
    ownedPlaylists: List<PlaylistSummary> = emptyList(),
    savedPlaylists: List<PlaylistSummary> = emptyList(),
    accountLibraryPresentation: AccountLibraryPresentationState? = null,
    allowOwnedPlaylistSort: Boolean = true,
    ownedPlaylistSort: OwnedPlaylistSort = OwnedPlaylistSort.RecentlyUpdated,
    onOwnedPlaylistSortSelected: (OwnedPlaylistSort) -> Unit = {},
    onCreatePlaylist: () -> Unit = {},
    onLoginRequested: (LoginRequest) -> Unit = {},
) {
    var sortExpanded by remember { mutableStateOf(false) }
    val sortOptions = remember { myOwnedPlaylistSortOptions() }
    val sortState = remember(ownedPlaylistSort) {
        CollectionSortState.create(sortOptions, ownedPlaylistSort.optionId)
    }
    val pickerPresentation = collectionPickerPresentation(LocalConfiguration.current.screenWidthDp)
    val sections = myPlaylistSections(ownedPlaylists, savedPlaylists)
    val accountPlaylistStatusMessage = when (accountLibraryPresentation) {
        null,
        AccountLibraryPresentationState.Empty,
        is AccountLibraryPresentationState.Content,
        -> null
        AccountLibraryPresentationState.Idle,
        AccountLibraryPresentationState.Loading,
        -> "正在加载账号歌单"
        is AccountLibraryPresentationState.Error,
        AccountLibraryPresentationState.InvalidSnapshot,
        -> "账号歌单暂时无法加载"
    }
    Box(modifier = modifier.fillMaxSize()) {
        MyAmbientBackground()

        KcpPage(contentLane = KcpContentLane.Editorial) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    top = MyDensity.PageTopPadding,
                    bottom = MyDensity.PageBottomPadding,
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
                            MySectionHeading(title = "我的歌单")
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
                                    label = "新建歌单",
                                    graphic = MyGraphic.Add,
                                    onClick = onCreatePlaylist,
                                )
                                if (allowOwnedPlaylistSort) {
                                    PlaylistAction(
                                        label = "排序",
                                        graphic = MyGraphic.Sort,
                                        onClick = { sortExpanded = !sortExpanded },
                                        anchoredContent = {
                                            LibrarySortPicker(
                                                expanded = sortExpanded,
                                                presentation = pickerPresentation,
                                                state = sortState,
                                                options = sortOptions,
                                                onOptionSelected = { option ->
                                                    OwnedPlaylistSort.entries
                                                        .firstOrNull { it.optionId == option.id }
                                                        ?.let(onOwnedPlaylistSortSelected)
                                                    sortExpanded = false
                                                },
                                                onDismissRequest = { sortExpanded = false },
                                            )
                                        },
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
                } else if (sessionState == AccountSessionState.Recovering) {
                    val recoveringPresentation = recoveringMyPresentation(musicSummary)
                    val recoveringMusicBySource = recoveringPresentation.musicEntries
                        .associateBy { it.entry.source }
                    if (recoveringPresentation.profile.visible) {
                        item(key = "my-identity") {
                            MyIdentityHeader(
                                identity = recoveringPresentation.profile.identity,
                                avatarUrl = recoveringPresentation.profile.avatarUrl,
                                onClick = onProfileClick,
                                enabled = recoveringPresentation.profile.enabled,
                            )
                        }
                    }
                    item(key = "my-account-recovering") {
                        Spacer(modifier = Modifier.height(MyDensity.SectionGap))
                        Text(
                            text = "${accountStatusMessage ?: "正在恢复账号状态"}；本地音乐和最近播放仍可使用",
                            style = MaterialTheme.typography.bodyLarge,
                            color = KcpTheme.colors.textSecondary,
                        )
                    }
                    item(key = "my-music-heading") {
                        Spacer(modifier = Modifier.height(MyDensity.SectionGap))
                        MySectionHeading(title = "我的音乐")
                        Spacer(modifier = Modifier.height(MyDensity.HeadingToContentGap))
                    }
                    item(key = "my-music-entries") {
                        MyMusicEntries(
                            entries = recoveringPresentation.musicEntries
                                .filter(RecoveringMyMusicEntryPresentation::visible)
                                .map(RecoveringMyMusicEntryPresentation::entry),
                            onEntryClick = { entry ->
                                val action = checkNotNull(recoveringMusicBySource[entry.source]).action
                                check(action is RecoveringMyAction.Navigate) {
                                    "Disabled Recovering music entry must not dispatch clicks."
                                }
                                onMusicEntryClick(action.destination)
                            },
                            recovering = true,
                            isEntryEnabled = { entry ->
                                checkNotNull(recoveringMusicBySource[entry.source]).enabled
                            },
                        )
                    }
                    if (recoveringPresentation.listeningRank.visible) {
                        item(key = "listening-rank") {
                            Spacer(modifier = Modifier.height(MyDensity.SectionGap))
                            ListeningRankEntry(
                                title = recoveringPresentation.listeningRank.title,
                                detail = recoveringPresentation.listeningRank.detail,
                                onClick = onListeningRankClick,
                                enabled = recoveringPresentation.listeningRank.enabled,
                            )
                        }
                    }
                    if (recoveringPresentation.createdPlaylists.visible) {
                        item(key = "owned-playlists-heading") {
                            Spacer(modifier = Modifier.height(MyDensity.SectionGap))
                            MySectionHeading(title = recoveringPresentation.createdPlaylists.title)
                            Spacer(modifier = Modifier.height(MyDensity.PlaylistHeadingToContentGap))
                        }
                        item(key = "owned-playlists-recovering") {
                            when (recoveringPresentation.createdPlaylists.content) {
                                RecoveringPlaylistContent.Placeholder -> RecoveringAccountPlaceholder()
                            }
                        }
                    }
                    if (recoveringPresentation.savedPlaylists.visible) {
                        item(key = "saved-playlists-heading") {
                            Spacer(modifier = Modifier.height(MyDensity.SectionGap))
                            MySectionHeading(title = recoveringPresentation.savedPlaylists.title)
                            Spacer(modifier = Modifier.height(MyDensity.PlaylistHeadingToContentGap))
                        }
                        item(key = "saved-playlists-recovering") {
                            when (recoveringPresentation.savedPlaylists.content) {
                                RecoveringPlaylistContent.Placeholder -> RecoveringAccountPlaceholder()
                            }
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
                        onMusicEntryClick = { entry ->
                            when (val access = capabilityAccess(entry.capability())) {
                                MyCapabilityAccess.Available -> onMusicEntryClick(entry.destination())
                                is MyCapabilityAccess.LoginRequired -> onLoginRequested(access.request)
                                is MyCapabilityAccess.ReAuthRequired -> onLoginRequested(access.request)
                                MyCapabilityAccess.ValidationPending,
                                MyCapabilityAccess.TemporarilyUnavailable,
                                MyCapabilityAccess.NotSupported,
                                MyCapabilityAccess.Unavailable,
                                -> Unit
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
    }
}

internal fun verifiedMyIdentity(
    accountIdentity: AccountIdentity,
    profileSnapshot: ProfileProviderSnapshot? = null,
): MyIdentity = MyIdentity(
    nickname = profileSnapshot?.nickname?.takeIf(String::isNotBlank) ?: "酷狗账号",
    levelLabel = "账号 ID ${accountIdentity.nativeUserId}",
    vipLabel = "会员状态未接入",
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
            color = Color(0xFFA8DFFF).copy(alpha = 0.14f),
            radius = size.minDimension * 0.45f,
            center = Offset(size.width * 0.16f, size.height * 0.25f),
        )
        drawCircle(
            color = Color(0xFFD9D2FF).copy(alpha = 0.09f),
            radius = size.minDimension * 0.40f,
            center = Offset(size.width * 0.86f, size.height * 0.30f),
        )
        drawCircle(
            color = Color.White.copy(alpha = 0.38f),
            radius = size.minDimension * 0.48f,
            center = Offset(size.width * 0.52f, size.height * 0.85f),
        )
    }
}

@Composable
private fun MyIdentityHeader(
    identity: MyIdentity,
    avatarUrl: String?,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = MyDensity.LoggedInIdentityHeight)
            .clip(RoundedCornerShape(KcpRadii.lg))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = "打开个人主页"
            }
            .padding(horizontal = KcpSpacing.xxs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.md),
    ) {
        MyIdentityAvatar(avatarUrl = avatarUrl)
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(KcpSpacing.xxs),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
            ) {
                Text(
                    text = identity.nickname,
                    style = MaterialTheme.typography.titleLarge,
                    color = KcpTheme.colors.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = identity.vipLabel,
                    modifier = Modifier
                        .clip(RoundedCornerShape(KcpRadii.pill))
                        .background(KcpTheme.colors.accentSoft)
                        .padding(horizontal = KcpSpacing.xs, vertical = 2.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = KcpTheme.colors.accent,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text(
                text = "${identity.levelLabel} · 酷狗音乐用户",
                style = MaterialTheme.typography.bodyMedium,
                color = KcpTheme.colors.textSecondary,
            )
        }
        if (enabled) {
            KcpIcon(
                graphic = KcpIconGraphic.ChevronRight,
                tint = KcpTheme.colors.textSecondary,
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
            .background(
                Brush.linearGradient(
                    listOf(Color(0xFFF2D7CE), Color(0xFFD7E5F4), Color(0xFFB8CAE1)),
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
                .width(3.dp)
                .height(18.dp)
                .clip(RoundedCornerShape(KcpRadii.pill))
                .background(KcpTheme.colors.accent),
        )
        Spacer(modifier = Modifier.width(KcpSpacing.sm))
        Text(
            text = title,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.titleMedium,
            color = KcpTheme.colors.textPrimary,
            fontWeight = FontWeight.SemiBold,
        )
        if (actions != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
                content = { actions() },
            )
        }
    }
}

@Composable
internal fun MyMusicEntries(
    entries: List<MyMusicEntry>,
    onEntryClick: (MyMusicEntry) -> Unit,
    loggedOut: Boolean = false,
    recovering: Boolean = false,
    isEntryEnabled: (MyMusicEntry) -> Boolean = { true },
    detailLabel: (MyMusicEntry) -> String? = { null },
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val columnCount = when {
            maxWidth >= FourColumnBreakpoint -> 4
            maxWidth >= TwoColumnBreakpoint -> 2
            else -> 1
        }
        val cardHeight = if (columnCount == 4) {
            MyDensity.ExpandedMusicCardHeight
        } else {
            MyDensity.StackedMusicCardHeight
        }

        Column(verticalArrangement = Arrangement.spacedBy(KcpSpacing.sm)) {
            entries.chunked(columnCount).forEach { rowEntries ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
                ) {
                    rowEntries.forEach { entry ->
                        MyMusicCard(
                            entry = entry,
                            onClick = { onEntryClick(entry) },
                            loggedOut = loggedOut,
                            recovering = recovering,
                            enabled = isEntryEnabled(entry),
                            detailLabelOverride = detailLabel(entry),
                            modifier = Modifier
                                .weight(1f)
                                .height(cardHeight),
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
    onClick: () -> Unit,
    loggedOut: Boolean,
    recovering: Boolean,
    enabled: Boolean,
    detailLabelOverride: String? = null,
    modifier: Modifier = Modifier,
) {
    val palette = myArtworkPalette(entry.artworkStyle)
    val detailLabel = when {
        detailLabelOverride != null -> detailLabelOverride
        loggedOut -> entry.loggedOutDetailLabel()
        recovering && entry.capability().requiresAccount -> "账号恢复中"
        else -> entry.countLabel
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(KcpRadii.lg))
            .background(Brush.linearGradient(palette))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = "${entry.title}，$detailLabel"
            },
    ) {
        ArtworkAtmosphere(style = entry.artworkStyle, modifier = Modifier.fillMaxSize())
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        listOf(Color.White.copy(alpha = 0.62f), Color.White.copy(alpha = 0.06f)),
                    ),
                ),
        )
        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(MyDensity.CardContentPadding),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xxs),
        ) {
            MyGraphicIcon(
                graphic = entry.source.graphic(),
                tint = KcpTheme.colors.accent,
                modifier = Modifier.size(30.dp),
            )
            if (loggedOut && entry.capability().requiresAccount) {
                MyGraphicIcon(
                    graphic = MyGraphic.Lock,
                    tint = KcpTheme.colors.textSecondary,
                    modifier = Modifier.size(14.dp),
                )
            }
            if (recovering && entry.capability().requiresAccount) {
                MyGraphicIcon(
                    graphic = MyGraphic.Lock,
                    tint = KcpTheme.colors.textSecondary,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(MyDensity.CardContentPadding),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = entry.title,
                style = MaterialTheme.typography.titleMedium,
                color = KcpTheme.colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = detailLabel,
                style = MaterialTheme.typography.bodyMedium,
                color = KcpTheme.colors.textSecondary,
            )
        }
        KcpIcon(
            graphic = KcpIconGraphic.ChevronRight,
            tint = KcpTheme.colors.textSecondary,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(MyDensity.CardContentPadding)
                .size(18.dp),
        )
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
    KcpGlassSurface(
        level = GlassLevel.Level1,
        shape = RoundedCornerShape(KcpRadii.lg),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = MyDensity.ListeningRankHeight)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = "听歌排行，账号听歌统计"
            },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = KcpSpacing.md, vertical = KcpSpacing.xxs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(KcpSpacing.md),
        ) {
            Box(
                modifier = Modifier
                    .size(MyDensity.ListeningRankIconSize)
                    .clip(RoundedCornerShape(KcpRadii.md))
                    .background(KcpTheme.colors.accentSoft),
                contentAlignment = Alignment.Center,
            ) {
                MyGraphicIcon(
                    graphic = MyGraphic.Trophy,
                    tint = KcpTheme.colors.accent,
                    modifier = Modifier.size(28.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = KcpTheme.colors.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodyMedium,
                    color = KcpTheme.colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (enabled) {
                KcpIcon(
                    graphic = KcpIconGraphic.ChevronRight,
                    tint = KcpTheme.colors.textSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun RecoveringAccountPlaceholder() {
    KcpGlassSurface(
        level = GlassLevel.Level1,
        shape = RoundedCornerShape(KcpRadii.lg),
        modifier = Modifier.fillMaxWidth(),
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
        Row(
            modifier = Modifier
                .height(KcpDimensions.minimumTouchTarget)
                .clip(RoundedCornerShape(KcpRadii.md))
                .clickable(role = Role.Button, onClick = onClick)
                .semantics {
                    role = Role.Button
                    contentDescription = label
                }
                .padding(horizontal = KcpSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
        ) {
            MyGraphicIcon(
                graphic = graphic,
                tint = KcpTheme.colors.accent,
                modifier = Modifier.size(19.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = KcpTheme.colors.accent,
            )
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
    KcpGlassSurface(
        level = GlassLevel.Level1,
        shape = RoundedCornerShape(KcpRadii.lg),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            if (playlists.isEmpty()) {
                Text(
                    text = emptyMessage,
                    modifier = Modifier.padding(KcpSpacing.md),
                    style = MaterialTheme.typography.bodyMedium,
                    color = KcpTheme.colors.textSecondary,
                )
            }
            playlists.forEachIndexed { index, playlist ->
                PlaylistRow(
                    playlist = playlist,
                    onClick = { onPlaylistClick(playlist) },
                )
                if (index != playlists.lastIndex) {
                    HorizontalDivider(
                        modifier = Modifier.padding(
                            start = KcpSpacing.md + MyDensity.PlaylistArtworkSize + KcpSpacing.sm,
                        ),
                        color = KcpTheme.colors.divider,
                    )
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
                contentDescription = "歌单${playlist.title}，${playlist.songCount}首"
            }
            .padding(horizontal = KcpSpacing.md, vertical = KcpSpacing.xxs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
    ) {
        PlaylistArtwork(style = FakeMyData.playlistArtworkStyle(playlist.id))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(
                text = playlist.title,
                style = MaterialTheme.typography.bodyLarge,
                color = KcpTheme.colors.textPrimary,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = buildString {
                    append("${playlist.songCount}首")
                    playlist.description?.let { append(" · $it") }
                },
                style = MaterialTheme.typography.bodyMedium,
                color = KcpTheme.colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        KcpIcon(
            graphic = KcpIconGraphic.ChevronRight,
            tint = KcpTheme.colors.textSecondary.copy(alpha = 0.72f),
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun PlaylistArtwork(style: MyArtworkStyle) {
    Box(
        modifier = Modifier
            .size(MyDensity.PlaylistArtworkSize)
            .clip(RoundedCornerShape(10.dp))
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

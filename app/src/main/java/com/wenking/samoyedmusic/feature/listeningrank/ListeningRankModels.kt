package com.wenking.samoyedmusic.feature.listeningrank

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.wenking.samoyedmusic.core.model.FakeMusicData
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.account.session.AccountCapability
import com.wenking.samoyedmusic.feature.account.session.AccountSessionState
import com.wenking.samoyedmusic.feature.account.session.LoginOrigin
import com.wenking.samoyedmusic.feature.account.session.LoginRequest
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankEntry as ProviderListeningRankEntry
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankPeriod as ProviderListeningRankPeriod
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankState as ProviderListeningRankState
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentity
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.KugouRemoteBinding
import com.wenking.samoyedmusic.playback.PlaybackPresentation
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import com.wenking.samoyedmusic.playback.PlaybackSourceContext

enum class ListeningRankPeriod(val label: String) {
    Recent7Days("近7天"),
    AllTime("全部时间"),
}

enum class ListeningRankOwnership {
    AccountLinkedStatistics,
}

data class ListeningRankEntry(
    val rank: Int,
    val song: Song,
    val listenCount: Int,
)

sealed interface ListeningRankAccess {
    data object Available : ListeningRankAccess

    data class LoginRequired(val request: LoginRequest) : ListeningRankAccess
}

fun resolveListeningRankAccess(sessionState: AccountSessionState): ListeningRankAccess =
    if (sessionState == AccountSessionState.LoggedIn) {
        ListeningRankAccess.Available
    } else {
        ListeningRankAccess.LoginRequired(
            LoginRequest(LoginOrigin.My, AccountCapability.ListeningRank),
        )
    }

object Stage1ListeningRankData {
    const val demoDisclosure = "演示数据"
    val ownership = ListeningRankOwnership.AccountLinkedStatistics

    private val recentCounts = listOf(45, 16, 11, 9, 7, 5)
    private val allTimeCounts = listOf(328, 286, 241, 198, 176, 143, 119, 96)

    private val entriesByPeriod = mapOf(
        ListeningRankPeriod.Recent7Days to buildEntries(recentCounts),
        ListeningRankPeriod.AllTime to buildEntries(allTimeCounts),
    )

    fun entries(period: ListeningRankPeriod): List<ListeningRankEntry> =
        entriesByPeriod.getValue(period)

    private fun buildEntries(counts: List<Int>): List<ListeningRankEntry> =
        counts.mapIndexed { index, count ->
            ListeningRankEntry(
                rank = index + 1,
                song = FakeMusicData.songs[index],
                listenCount = count,
            )
        }
}

class Stage1ListeningRankState(
    initialPeriod: ListeningRankPeriod = ListeningRankPeriod.Recent7Days,
) {
    var selectedPeriod: ListeningRankPeriod by mutableStateOf(initialPeriod)
        private set

    val visibleEntries: List<ListeningRankEntry>
        get() = Stage1ListeningRankData.entries(selectedPeriod)

    fun entries(period: ListeningRankPeriod): List<ListeningRankEntry> =
        Stage1ListeningRankData.entries(period)

    fun selectPeriod(period: ListeningRankPeriod) {
        selectedPeriod = period
    }
}

fun listeningRankQueue(entries: List<ListeningRankEntry>): List<Song> =
    entries.map(ListeningRankEntry::song)

internal fun ListeningRankPeriod.toProviderPeriod(): ProviderListeningRankPeriod = when (this) {
    ListeningRankPeriod.Recent7Days -> ProviderListeningRankPeriod.RecentWeek
    ListeningRankPeriod.AllTime -> ProviderListeningRankPeriod.Cumulative
}

internal fun ProviderListeningRankState.entriesFor(period: ProviderListeningRankPeriod): List<ProviderListeningRankEntry> =
    when (this) {
        is ProviderListeningRankState.Content -> snapshot.takeIf { it.period == period }?.entries.orEmpty()
        is ProviderListeningRankState.Empty -> snapshot.takeIf { it.period == period }?.entries.orEmpty()
        else -> emptyList()
    }

internal fun ProviderListeningRankState.accountPlayTotalFor(period: ProviderListeningRankPeriod): Long? =
    when (this) {
        is ProviderListeningRankState.Content -> snapshot.takeIf { it.period == period }?.accountPlayTotal
        is ProviderListeningRankState.Empty -> snapshot.takeIf { it.period == period }?.accountPlayTotal
        else -> null
    }

internal fun ProviderListeningRankState.dataDateFor(period: ProviderListeningRankPeriod): String? =
    when (this) {
        is ProviderListeningRankState.Content -> snapshot.takeIf { it.period == period }?.dataDate
        is ProviderListeningRankState.Empty -> snapshot.takeIf { it.period == period }?.dataDate
        else -> null
    }

internal fun ProviderListeningRankEntry.providerListeningRankStableKey(): String =
    canonicalSong?.let { "rank:$ordinal:canonical:${it.id}" }
        ?: "rank:$ordinal:kugou-album-audio:${requireNotNull(providerAlbumAudioId)}:hash:${hash.orEmpty()}"

internal fun providerListeningRankQueue(entries: List<ProviderListeningRankEntry>): List<PlaybackQueueEntry> =
    entries.map { entry ->
        val stableKey = entry.providerListeningRankStableKey()
        val canonical = entry.canonicalSong
        if (canonical != null) {
            val mixSongId = requireNotNull(entry.canonicalMixSongId)
            PlaybackQueueEntry(
                song = canonical,
                source = PlaybackQueueSource.RemoteCatalog,
                sourceContext = PlaybackSourceContext.RemoteResolution,
                remoteBinding = KugouRemoteBinding(
                    provenance = KugouBackendProvenance.Known(entry.backend),
                    nativeIdentity = KugouNativeIdentity(KugouNativeIdentityRole.MIX_SONG_ID, mixSongId),
                ),
                rankIdentityKey = stableKey,
            )
        } else {
            val albumAudioId = requireNotNull(entry.providerAlbumAudioId)
            val hash = requireNotNull(entry.hash?.takeIf(String::isNotBlank))
            PlaybackQueueEntry(
                song = null,
                source = PlaybackQueueSource.ProviderNativeRemote,
                sourceContext = PlaybackSourceContext.KugouProviderNativeResolution(
                    providerAlbumAudioId = albumAudioId,
                    providerAudioId = entry.providerAudioId,
                    providerAlbumId = entry.providerAlbumId,
                    providerHash = hash,
                    rankIdentityKey = stableKey,
                ),
                remoteBinding = KugouRemoteBinding(
                    provenance = KugouBackendProvenance.Known(entry.backend),
                    nativeIdentity = KugouNativeIdentity(KugouNativeIdentityRole.ALBUM_AUDIO_ID, albumAudioId),
                ),
                presentation = PlaybackPresentation(
                    title = entry.title,
                    artist = entry.artist,
                    album = entry.album,
                    artworkUrl = entry.artworkUrl,
                    durationMs = entry.durationMs,
                    playbackAccess = PlaybackAccess.Unresolved,
                    artworkSeed = stableKey,
                ),
                rankIdentityKey = stableKey,
            )
        }
    }

package com.wenking.samoyedmusic.feature.account.artist

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestPurpose

val ARTIST_FOLLOW_EXACT_READ_PURPOSE = AuthenticatedRequestPurpose("artist-follow-exact-read")
val ARTIST_FOLLOW_LIST_READ_PURPOSE = AuthenticatedRequestPurpose("artist-follow-list-read")
val ARTIST_FOLLOW_SINGER_PURPOSE = AuthenticatedRequestPurpose("artist-follow-singer")
val ARTIST_UNFOLLOW_SINGER_PURPOSE = AuthenticatedRequestPurpose("artist-unfollow-singer")

const val ARTIST_FOLLOW_INFO_ENDPOINT = "/followservice/v1/get_follow_info"
const val ARTIST_FOLLOW_LIST_ENDPOINT = "/v4/follow_list"
const val ARTIST_FOLLOW_SINGER_ENDPOINT = "/followservice/v3/follow_singer"
const val ARTIST_UNFOLLOW_SINGER_ENDPOINT = "/followservice/v3/unfollow_singer"

class ArtistFollowTarget private constructor(
    val catalogRef: RemoteCatalogRef,
    val providerSingerId: Long,
) {
    override fun equals(other: Any?): Boolean =
        other is ArtistFollowTarget &&
            catalogRef == other.catalogRef &&
            providerSingerId == other.providerSingerId

    override fun hashCode(): Int = 31 * catalogRef.hashCode() + providerSingerId.hashCode()

    override fun toString(): String = "ArtistFollowTarget(catalogRef=$catalogRef)"

    companion object {
        fun from(ref: RemoteCatalogRef): ArtistFollowTarget? {
            if (ref.provider != RemoteCatalogProvider.Kugou || ref.entityKind != RemoteCatalogEntityKind.Artist) return null
            if (!POSITIVE_DECIMAL.matches(ref.nativeId)) return null
            val singerId = ref.nativeId.toLongOrNull()?.takeIf { it > 0L } ?: return null
            return ArtistFollowTarget(ref, singerId)
        }
    }
}

enum class ArtistFollowRelationState {
    Followed,
    NotFollowed,
    Unknown,
}

data class ArtistFollowSnapshot(
    val total: Int,
    val listVersion: Long,
    val rawCount: Int,
    val followedArtists: Set<ArtistFollowTarget>,
    val displayNamesBySingerId: Map<Long, String> = emptyMap(),
)

sealed interface ArtistFollowSnapshotResult {
    data class Complete(val snapshot: ArtistFollowSnapshot) : ArtistFollowSnapshotResult
    data object Incomplete : ArtistFollowSnapshotResult
}

enum class ArtistFollowFailure {
    UnknownPreRead,
    ExplicitProviderReject,
    InvalidTarget,
    StaleAuthority,
}

sealed interface ArtistFollowWriteOutcome {
    data object NoOpAlreadySatisfied : ArtistFollowWriteOutcome
    data class Succeeded(val state: ArtistFollowRelationState) : ArtistFollowWriteOutcome
    data class Failed(val failure: ArtistFollowFailure) : ArtistFollowWriteOutcome
    data class Ambiguous(val observedState: ArtistFollowRelationState = ArtistFollowRelationState.Unknown) : ArtistFollowWriteOutcome
}

internal enum class ArtistFollowAck {
    Accepted,
    Rejected,
    Unknown,
}

internal data class ArtistFollowListPage(
    val total: Int,
    val listVersion: Long,
    val rawCount: Int,
    val artists: List<ArtistFollowTarget>,
    val relationKeys: List<String>,
    val displayNamesBySingerId: Map<Long, String> = emptyMap(),
)

object ArtistFollowResponseParser {
    fun exact(body: String): ArtistFollowRelationState {
        val root = strictObject(body) ?: return ArtistFollowRelationState.Unknown
        if (root.strictLong("status") != 1L || root.strictLong("error_code") != 0L) {
            return ArtistFollowRelationState.Unknown
        }
        val data = root.get("data")?.takeIf(JsonElement::isJsonObject)?.asJsonObject
            ?: return ArtistFollowRelationState.Unknown
        return when (data.strictLong("is_follow")) {
            1L -> ArtistFollowRelationState.Followed
            0L -> ArtistFollowRelationState.NotFollowed
            else -> ArtistFollowRelationState.Unknown
        }
    }

    internal fun ack(body: String): ArtistFollowAck {
        val root = strictObject(body) ?: return ArtistFollowAck.Unknown
        val status = root.strictLong("status") ?: return ArtistFollowAck.Unknown
        val error = root.strictLong("error_code") ?: return ArtistFollowAck.Unknown
        return when {
            status == 1L && error == 0L -> ArtistFollowAck.Accepted
            status != 1L -> ArtistFollowAck.Rejected
            else -> ArtistFollowAck.Unknown
        }
    }

    internal fun listPage(body: String): ArtistFollowListPage? {
        val root = strictObject(body) ?: return null
        if (root.strictLong("status") != 1L) return null
        val data = root.get("data")?.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return null
        val total = data.strictLong("total")?.takeIf { it in 0..Int.MAX_VALUE.toLong() }?.toInt() ?: return null
        val listVersion = data.strictLong("list_ver")?.takeIf { it >= 0L } ?: return null
        val lists = data.get("lists")?.takeIf(JsonElement::isJsonArray)?.asJsonArray ?: return null

        val artists = mutableListOf<ArtistFollowTarget>()
        val relationKeys = mutableListOf<String>()
        val displayNamesBySingerId = linkedMapOf<Long, String>()
        for (element in lists) {
            val row = element.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return null
            val idenType = row.strictLong("iden_type") ?: return null
            val singerId = row.strictLong("singerid")
            val userId = row.strictLong("userid")
            if (idenType == 1L) {
                val acceptedSinger = singerId?.takeIf { it > 0L } ?: return null
                if (userId != null && userId < 0L) return null
                val ref = RemoteCatalogRef(
                    RemoteCatalogProvider.Kugou,
                    RemoteCatalogEntityKind.Artist,
                    acceptedSinger.toString(),
                )
                val target = ArtistFollowTarget.from(ref) ?: return null
                artists += target
                relationKeys += "singer:$acceptedSinger"
                row.get("singername")
                    ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                    ?.asString
                    ?.trim()
                    ?.takeIf { it.isNotBlank() && it.length <= 128 }
                    ?.let { displayNamesBySingerId[acceptedSinger] = it }
            } else {
                val acceptedUser = userId?.takeIf { it > 0L } ?: return null
                if (singerId != null && singerId > 0L) return null
                relationKeys += "user:$acceptedUser"
            }
        }
        return ArtistFollowListPage(
            total = total,
            listVersion = listVersion,
            rawCount = lists.size(),
            artists = artists,
            relationKeys = relationKeys,
            displayNamesBySingerId = displayNamesBySingerId,
        )
    }

    private fun strictObject(body: String): JsonObject? = runCatching {
        JsonParser.parseString(body).takeIf(JsonElement::isJsonObject)?.asJsonObject
    }.getOrNull()

    private fun JsonObject.strictLong(name: String): Long? {
        val element = get(name) ?: return null
        if (!element.isJsonPrimitive || !element.asJsonPrimitive.isNumber) return null
        val raw = element.toString()
        if (!SIGNED_INTEGER.matches(raw)) return null
        return raw.toLongOrNull()
    }
}

private val POSITIVE_DECIMAL = Regex("[1-9][0-9]*")
private val SIGNED_INTEGER = Regex("-?(0|[1-9][0-9]*)")

package com.wenking.samoyedmusic.playback

import com.google.gson.GsonBuilder
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonSerializer
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.cloud.provider.CloudMembershipId
import java.net.URI

/** Disk schema is independent of IPC. Only durable domain facts enter this allowlisted envelope. */
internal class DurableAudioSessionCodec {
    private val gson = GsonBuilder()
        .registerTypeHierarchyAdapter(PlaybackAccess::class.java, JsonSerializer<PlaybackAccess> { value, _, _ ->
            JsonObject().apply { addProperty("kind", when(value) {
                PlaybackAccess.Free -> "free"
                PlaybackAccess.VipRequired -> "vip"
                is PlaybackAccess.Unavailable -> "unavailable"
                else -> "unresolved"
            }) }
        })
        .registerTypeAdapter(PlaybackAccess::class.java, JsonDeserializer { json, _, _ ->
            when (runCatching { json.asJsonObject.text("kind") }.getOrNull()) {
                "free" -> PlaybackAccess.Free
                "vip" -> PlaybackAccess.VipRequired
                "unavailable" -> PlaybackAccess.Unavailable()
                else -> PlaybackAccess.Unresolved
            }
        })
        .create()

    fun encodeEntry(entry: PlaybackQueueEntry): JsonObject = JsonObject().apply {
        addProperty("id", entry.occurrenceId.value)
        addProperty("source", entry.source.name)
        addProperty("rankIdentityKey", entry.rankIdentityKey)
        entry.song?.let { add("song", gson.toJsonTree(it.copy(artworkUrl = durableArtwork(it.artworkUrl)))) }
        add("presentation", gson.toJsonTree(entry.presentation.copy(artworkUrl = durableArtwork(entry.presentation.artworkUrl))))
        add("context", encodeContext(entry.sourceContext))
        entry.remoteBinding?.let { binding ->
            add("binding", JsonObject().apply {
                addProperty("backend", binding.provenance.backendOrNull?.name ?: "legacy")
                addProperty("role", binding.nativeIdentity.role.name)
                addProperty("value", binding.nativeIdentity.value)
            })
        }
        entry.recentContext?.let { recent ->
            add("recent", gson.toJsonTree(recent.copy(collection = recent.collection?.let { collection ->
                collection.copy(
                    playlist = collection.playlist?.let { it.copy(artworkUrl = durableArtwork(it.artworkUrl)) },
                    album = collection.album?.let { it.copy(artworkUrl = durableArtwork(it.artworkUrl)) },
                )
            })))
        }
    }

    fun decodeEntry(value: JsonElement): PlaybackQueueEntry? = runCatching {
        val root = value.asJsonObject
        val presentationJson = root.getAsJsonObject("presentation")
        val presentation = gson.fromJson(presentationJson, PlaybackPresentation::class.java).let {
            PlaybackPresentation(
                title = requireNotNull(it.title), artist = it.artist ?: "",
                album = it.album, artworkUrl = durableArtwork(it.artworkUrl),
                durationMs = it.durationMs?.takeIf { duration -> duration >= 0 }, artistRef = it.artistRef,
                playbackAccess = it.playbackAccess ?: PlaybackAccess.Unresolved,
                artworkSeed = it.artworkSeed ?: it.title,
            )
        }
        val song = root.get("song")?.takeUnless { it.isJsonNull }?.let { json ->
            val raw = gson.fromJson(json, Song::class.java)
            Song(requireNotNull(raw.id).also { require(it.isNotBlank()) }, raw.hash,
                raw.title ?: presentation.title, raw.artist ?: presentation.artist,
                raw.album, durableArtwork(raw.artworkUrl), raw.durationMs?.takeIf { it >= 0 },
                raw.quality ?: AudioQuality.Unknown, raw.playbackAccess ?: PlaybackAccess.Unresolved,
                raw.artistRef, raw.providerAlbumAudioId, raw.providerAudioId, raw.providerAlbumId)
        }
        val context = decodeContext(root.getAsJsonObject("context"))
        val binding = root.getAsJsonObject("binding")?.let {
            val backend = it.text("backend")
            KugouRemoteBinding(
                if (backend == "legacy") KugouBackendProvenance.UnknownLegacy else KugouBackendProvenance.Known(KugouBackend.valueOf(requireNotNull(backend))),
                KugouNativeIdentity(KugouNativeIdentityRole.valueOf(requireNotNull(it.text("role"))), requireNotNull(it.text("value"))),
            )
        }
        PlaybackQueueEntry(
            occurrenceId = PlaybackQueueEntryId(requireNotNull(root.text("id"))),
            song = song, source = PlaybackQueueSource.valueOf(requireNotNull(root.text("source"))),
            sourceContext = context, remoteBinding = binding,
            recentContext = runCatching { gson.fromJson(root.get("recent"), PlaybackRecentContext::class.java) }.getOrNull(),
            presentation = presentation, rankIdentityKey = root.text("rankIdentityKey"),
        )
    }.getOrNull()

    private fun encodeContext(context: PlaybackSourceContext) = JsonObject().apply {
        when (context) {
            PlaybackSourceContext.RemoteResolution -> addProperty("type", "remote")
            is PlaybackSourceContext.LocalMediaLocation -> {
                require(isLocalLocation(context.location))
                addProperty("type", "local"); addProperty("location", context.location)
            }
            is PlaybackSourceContext.DeterministicDemo -> {
                addProperty("type", "demo"); addProperty("asset", context.assetKey)
            }
            is PlaybackSourceContext.KugouProviderNativeResolution -> {
                addProperty("type", "native")
                addProperty("albumAudioId", context.providerAlbumAudioId)
                addProperty("audioId", context.providerAudioId)
                addProperty("albumId", context.providerAlbumId)
                addProperty("hash", context.providerHash)
                addProperty("rankKey", context.rankIdentityKey)
            }
            is PlaybackSourceContext.PrivateMusicCloudResolution -> {
                addProperty("type", "cloud")
                addProperty("accountProvider", context.membershipId.accountIdentity.provider.name)
                addProperty("accountId", context.membershipId.accountIdentity.nativeUserId)
                addProperty("membershipId", context.membershipId.providerKvId)
                addProperty("namespace", context.membershipId.sessionNamespace.storageToken)
                addProperty("hash", context.sourceRef.providerHash)
                addProperty("audioId", context.sourceRef.audioId)
                addProperty("albumAudioId", context.sourceRef.albumAudioId)
                addProperty("fileName", context.sourceRef.fileName)
            }
        }
    }

    private fun decodeContext(json: JsonObject): PlaybackSourceContext = when (json.text("type")) {
        "remote" -> PlaybackSourceContext.RemoteResolution
        "local" -> PlaybackSourceContext.LocalMediaLocation(requireNotNull(json.text("location")).also { require(isLocalLocation(it)) })
        "demo" -> PlaybackSourceContext.DeterministicDemo(requireNotNull(json.text("asset")))
        "native" -> PlaybackSourceContext.KugouProviderNativeResolution(
            requireNotNull(json.text("albumAudioId")), json.text("audioId"), json.text("albumId"),
            requireNotNull(json.text("hash")), requireNotNull(json.text("rankKey")))
        "cloud" -> PlaybackSourceContext.PrivateMusicCloudResolution(
            CloudMembershipId(AccountIdentity(AccountProvider.valueOf(requireNotNull(json.text("accountProvider"))), requireNotNull(json.text("accountId"))),
                requireNotNull(json.text("membershipId")), when (json.text("namespace")) {
                    "standard" -> KugouSessionNamespace.STANDARD
                    "lite" -> KugouSessionNamespace.LITE
                    else -> error("Unknown namespace")
                }),
            CloudPlaybackSourceRef(requireNotNull(json.text("hash")), json.text("audioId"), json.text("albumAudioId"), json.text("fileName")),
        )
        else -> error("Unknown audio source")
    }

    private fun JsonObject.text(key: String): String? = get(key)?.takeUnless { it.isJsonNull }?.asString

    private fun isLocalLocation(raw: String): Boolean = raw.startsWith('/') || runCatching {
        val uri = URI(raw)
        uri.scheme?.lowercase() in setOf("content", "file")
    }.getOrDefault(false)

    private fun durableArtwork(raw: String?): String? = raw?.takeIf { value -> runCatching {
        val uri = URI(value)
        when (uri.scheme?.lowercase()) {
            "content", "file" -> true
            "http", "https" -> uri.rawQuery == null && uri.rawFragment == null && uri.rawUserInfo == null
            else -> value.startsWith('/')
        }
    }.getOrDefault(false) }
}

package com.wenking.samoyedmusic.feature.account.library.presentation

import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import java.nio.charset.StandardCharsets
import java.util.Base64

/** Navigation identity for one provider list under one stable Account identity. */
data class AccountPlaylistRouteRef(
    val accountIdentity: AccountIdentity,
    val providerListId: String,
) {
    init {
        require(providerListId.isNotBlank())
    }

    val segment: String
        get() = "$PREFIX${encode(accountIdentity.provider.name)}.${encode(accountIdentity.nativeUserId)}.${encode(providerListId)}"

    companion object {
        private const val PREFIX = "account_playlist_v1_"

        fun isAccountSegment(segment: String): Boolean = segment.startsWith("account_playlist")

        fun parse(segment: String?): AccountPlaylistRouteRef? {
            if (segment == null || !segment.startsWith(PREFIX) || '/' in segment) return null
            val parts = segment.removePrefix(PREFIX).split('.')
            if (parts.size != 3) return null
            val provider = decode(parts[0])?.let { name -> AccountProvider.entries.firstOrNull { it.name == name } }
                ?: return null
            val userId = decode(parts[1]) ?: return null
            val listId = decode(parts[2]) ?: return null
            val ref = runCatching { AccountPlaylistRouteRef(AccountIdentity(provider, userId), listId) }.getOrNull()
                ?: return null
            return ref.takeIf { it.segment == segment }
        }

        private fun encode(value: String): String = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(value.toByteArray(StandardCharsets.UTF_8))

        private fun decode(value: String): String? = runCatching {
            Base64.getUrlDecoder().decode(value).toString(StandardCharsets.UTF_8)
        }.getOrNull()?.takeIf(String::isNotBlank)
    }
}

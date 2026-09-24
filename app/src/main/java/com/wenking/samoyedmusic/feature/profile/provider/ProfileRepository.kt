package com.wenking.samoyedmusic.feature.profile.provider

import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext

fun interface ProfileRepository {
    suspend fun load(context: AuthenticatedRequestContext): ProfileResult
}

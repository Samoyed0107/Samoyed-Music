package com.wenking.samoyedmusic.feature.cloud.provider

import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext

fun interface CloudReadRepository {
    suspend fun load(context: AuthenticatedRequestContext): CloudReadResult
}

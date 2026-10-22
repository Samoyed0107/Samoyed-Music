package com.wenking.samoyedmusic.data.remote.kugou.profile

import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.profile.provider.ProfileFailure
import com.wenking.samoyedmusic.feature.profile.provider.ProfileRepository
import com.wenking.samoyedmusic.feature.profile.provider.ProfileResult
import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException

class KugouProfileRepository : ProfileRepository {
    override suspend fun load(context: AuthenticatedRequestContext): ProfileResult {
        if (context.provider != AccountProvider.KUGOU || context.accountIdentity.provider != AccountProvider.KUGOU) {
            return ProfileResult.Failure(ProfileFailure.AccountIdentityMismatch)
        }
        val identity = context.accountIdentity
        val response = try {
            context.executor.execute(KugouProfileProtocol.logicalReadRequest(context.sessionNamespace.backend))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SocketTimeoutException) {
            return ProfileResult.Failure(ProfileFailure.Timeout)
        } catch (_: IOException) {
            return ProfileResult.Failure(ProfileFailure.Network)
        }
        return KugouProfileProtocol.parse(response, identity)
    }
}

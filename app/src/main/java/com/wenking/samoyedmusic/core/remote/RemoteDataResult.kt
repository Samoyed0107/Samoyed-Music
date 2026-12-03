package com.wenking.samoyedmusic.core.remote

sealed interface RemoteDataError {
    data object Network : RemoteDataError
    data object Timeout : RemoteDataError
    data object AuthRequired : RemoteDataError
    data object AccessDenied : RemoteDataError
    data object NotFound : RemoteDataError
    data object RateLimited : RemoteDataError
    data object InvalidResponse : RemoteDataError
    data class ProviderFailure(
        val code: Int?,
        val message: String?,
    ) : RemoteDataError
    data class Unknown(val detail: String? = null) : RemoteDataError
}

sealed interface RemoteDataResult<out T> {
    data class Success<T>(val value: T) : RemoteDataResult<T>
    data class Failure(val error: RemoteDataError, val automaticRecoveryAllowed: Boolean = false) : RemoteDataResult<Nothing>
}

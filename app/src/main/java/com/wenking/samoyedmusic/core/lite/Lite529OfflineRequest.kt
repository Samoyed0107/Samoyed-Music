package com.wenking.samoyedmusic.core.lite

import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** Construct the final preconnection Request. This layer owns no HTTP client or socket. */
fun Lite529PreparedRequest.toHttpRequest(): Request {
    val url = HttpUrl.Builder()
        .scheme("https")
        .host(host)
        .addPathSegments(path.removePrefix("/"))
        .apply { orderedQuery.forEach { (key, value) -> addQueryParameter(key, value) } }
        .build()
    return Request.Builder().url(url)
        .post(body.toRequestBody(Lite529RegistrationProfile.CONTENT_TYPE.toMediaType()))
        .apply { headers.forEach { (key, value) -> addHeader(key, value) } }
        .build()
}

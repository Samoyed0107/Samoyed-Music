package com.wenking.samoyedmusic.feature.settings

import java.net.URI

data class ProjectSourcePresentation(
    val value: String,
    val publicUrl: String?,
) {
    val actionEnabled: Boolean get() = publicUrl != null
}

fun projectSourcePresentation(explicitPublicReleaseUrl: String?): ProjectSourcePresentation {
    val normalized = explicitPublicReleaseUrl?.trim().orEmpty()
    val approvedUrl = normalized.takeIf(::isApprovedPublicGithubUrl)
    return if (approvedUrl == null) {
        ProjectSourcePresentation(value = "未配置公开项目地址", publicUrl = null)
    } else {
        ProjectSourcePresentation(value = "GitHub", publicUrl = approvedUrl)
    }
}

private fun isApprovedPublicGithubUrl(value: String): Boolean {
    if (value.isBlank()) return false
    val uri = runCatching { URI(value) }.getOrNull() ?: return false
    if (uri.scheme != "https" || uri.host?.lowercase() !in setOf("github.com", "www.github.com")) return false
    val pathParts = uri.path.orEmpty().split('/').filter(String::isNotBlank)
    return pathParts.size >= 2 && uri.userInfo == null
}

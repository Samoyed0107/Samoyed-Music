package com.wenking.samoyedmusic.core.sharing

import android.content.Context
import android.content.Intent

data class TextSharePayload(
    val chooserTitle: String,
    val subject: String,
    val text: String,
)

fun textSharePayload(
    title: String,
    creator: String,
    chooserTitle: String,
    stableUrl: String? = null,
): TextSharePayload {
    val metadata = listOf(title.trim(), creator.trim())
        .filter(String::isNotBlank)
        .joinToString(" · ")
    val text = stableUrl?.takeIf(String::isNotBlank)?.let { "$metadata\n$it" } ?: metadata
    return TextSharePayload(
        chooserTitle = chooserTitle,
        subject = title.trim(),
        text = text,
    )
}

fun Context.launchSystemShare(payload: TextSharePayload) {
    val shareIntent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, payload.subject)
        putExtra(Intent.EXTRA_TEXT, payload.text)
    }
    startActivity(Intent.createChooser(shareIntent, payload.chooserTitle))
}

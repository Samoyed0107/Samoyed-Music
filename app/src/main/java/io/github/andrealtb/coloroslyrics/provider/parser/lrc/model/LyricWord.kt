/*
 * Copyright 2026 Proify, Tomakino, Andrea-TB
 * Modified for Samoyed Music; upstream attribution is in THIRD_PARTY_NOTICES.md.
 * Licensed under the Apache License, Version 2.0
 * http://www.apache.org/licenses/LICENSE-2.0
 */

package io.github.andrealtb.coloroslyrics.provider.parser.lrc.model


data class LyricWord(
    var begin: Long = 0L,
    var end: Long = 0L,
    var duration: Long = (end - begin).coerceAtLeast(0L),
    var text: String? = null
)

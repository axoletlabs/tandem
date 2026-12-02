package com.axolet.tandem.engine

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Stremio endpoints extend this base path. Query strings and fragments cannot be part of it. */
internal fun normalizeEngineAddress(input: String): String? {
    val text = input.trim()
    if (text.isEmpty() || text.any(Char::isWhitespace)) return null
    val url = (if ("://" in text) text else "http://$text").toHttpUrlOrNull() ?: return null
    if (url.query != null || url.fragment != null || url.username.isNotEmpty() || url.password.isNotEmpty()) return null
    return url.toString().trimEnd('/')
}

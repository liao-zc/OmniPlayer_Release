package com.omniplayer.magnet.search

import android.content.Context
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse

/** Supplies a bundled jQuery copy when a search page's public CDN is unavailable. */
internal object SearchWebResourceFallback {
    private val jqueryFile = Regex("^jquery(?:[.-][a-z0-9._-]+)?\\.js$", RegexOption.IGNORE_CASE)

    fun intercept(context: Context, request: WebResourceRequest?): WebResourceResponse? {
        val uri = request?.url ?: return null
        return intercept(context, uri, request.method)
    }

    fun intercept(context: Context, uri: Uri, method: String = "GET"): WebResourceResponse? {
        if (!method.equals("GET", ignoreCase = true)) return null
        val fileName = uri.lastPathSegment.orEmpty()
        if (!jqueryFile.matches(fileName)) return null
        val body = context.applicationContext.assets.open("search-vendor/jquery-1.12.4.min.js")
        return WebResourceResponse("application/javascript", "UTF-8", body)
    }
}

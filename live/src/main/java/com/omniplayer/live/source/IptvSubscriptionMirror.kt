package com.omniplayer.live.source

import java.net.URI

/** Resolves public GitHub-hosted playlists to the equivalent jsDelivr URL. */
internal object IptvSubscriptionMirror {
    fun candidateFor(sourceUrl: String): String? = runCatching {
        val uri = URI(sourceUrl.trim().replace(" ", "%20"))
        val host = uri.host?.lowercase() ?: return null
        val path = uri.rawPath.orEmpty()
        val mirrorPath = when {
            host in setOf("testingcf.jsdelivr.net", "fastly.jsdelivr.net") && path.startsWith("/gh/") -> path
            host == "cdn.jsdelivr.net" && path.startsWith("/gh/") -> path
            host == "raw.githubusercontent.com" -> rawGitHubPath(path)
            host == "github.com" -> githubRawPath(path)
            host.endsWith(".github.io") -> githubPagesPath(host, path)
            else -> null
        } ?: return null

        val mirrorHost = when (host) {
            "cdn.jsdelivr.net" -> "testingcf.jsdelivr.net"
            else -> "cdn.jsdelivr.net"
        }
        "https://$mirrorHost$mirrorPath" + uri.rawQuery?.let { "?$it" }.orEmpty()
    }.getOrNull()?.takeIf { it != sourceUrl.trim() }

    private fun rawGitHubPath(path: String): String? {
        val parts = path.trimStart('/').split('/')
        if (parts.size < 4 || parts.take(3).any(String::isBlank)) return null
        val (owner, repo, branch) = parts
        return "/gh/$owner/$repo@$branch/${parts.drop(3).joinToString("/")}"
    }

    private fun githubRawPath(path: String): String? {
        val parts = path.trimStart('/').split('/')
        if (parts.size < 5 || parts.any(String::isBlank)) return null
        val owner = parts[0]
        val repo = parts[1]
        val rawIndex = parts.indexOf("raw")
        if (rawIndex != 2 || parts.size <= rawIndex + 2) return null
        val branchStart = if (parts.getOrNull(rawIndex + 1) == "refs" && parts.getOrNull(rawIndex + 2) in setOf("heads", "tags")) {
            rawIndex + 3
        } else {
            rawIndex + 1
        }
        if (parts.size <= branchStart + 1) return null
        val branch = parts[branchStart]
        return "/gh/$owner/$repo@$branch/${parts.drop(branchStart + 1).joinToString("/")}"
    }

    private fun githubPagesPath(host: String, path: String): String? {
        val owner = host.removeSuffix(".github.io")
        if (owner.isBlank()) return null
        val parts = path.trimStart('/').split('/').filter(String::isNotBlank)
        val repo = parts.firstOrNull() ?: "$owner.github.io"
        val contentPath = parts.drop(1).joinToString("/")
        if (contentPath.isBlank()) return null
        return "/gh/$owner/$repo@gh-pages/$contentPath"
    }
}

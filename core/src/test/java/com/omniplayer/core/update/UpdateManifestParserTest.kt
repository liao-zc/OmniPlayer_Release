package com.omniplayer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI

class UpdateManifestParserTest {
    @Test
    fun manifestSelectsFirstSupportedAbiAndCarriesHashAndNotes() {
        assertTrue(Regex("\\d+(?:\\.\\d+){1,3}").matches("0.5.72"))
        assertTrue(UpdateManifestParser.isVersion("0.5.72"))
        assertEquals("github.com", URI("https://github.com/liao-zc/OmniPlayer/releases/tag/v0.5.72").host)
        assertNotNull(UpdateManifestParser.trustedGithubUrl("https://github.com/liao-zc/OmniPlayer/releases/tag/v0.5.72"))
        assertNotNull(UpdateManifestParser.trustedGithubUrl("https://github.com/liao-zc/OmniPlayer/releases/download/v0.5.72/app.apk"))
        val manifest = """
            {
              "version":"0.5.72",
              "releaseUrl":"https://github.com/liao-zc/OmniPlayer/releases/tag/v0.5.72",
              "notes":"updater change",
              "assets":[
                {"abi":"x86","name":"OmniPlayer-0.5.72-x86.apk","url":"https://github.com/liao-zc/OmniPlayer/releases/download/v0.5.72/OmniPlayer-0.5.72-x86.apk","sha256":"${"a".repeat(64)}","size":123},
                {"abi":"arm64-v8a","name":"OmniPlayer-0.5.72-arm64-v8a.apk","url":"https://github.com/liao-zc/OmniPlayer/releases/download/v0.5.72/OmniPlayer-0.5.72-arm64-v8a.apk","sha256":"${"b".repeat(64)}","size":456}
              ]
            }
        """.trimIndent()

        val release = UpdateManifestParser.parseManifest(manifest, listOf("arm64-v8a", "x86"))

        assertEquals("0.5.72", release?.version)
        assertTrue(release?.apkUrl?.endsWith("arm64-v8a.apk") == true)
        assertEquals("b".repeat(64), release?.sha256)
        assertEquals(456L, release?.sizeBytes)
        assertEquals("updater change", release?.notes)
    }

    @Test
    fun manifestFallsBackToUniversalAndRejectsUntrustedAssetUrls() {
        val manifest = """
            {"version":"0.5.72","releaseUrl":"https://github.com/liao-zc/OmniPlayer/releases/tag/v0.5.72",
             "assets":[
               {"abi":"arm64-v8a","name":"app.apk","url":"http://github.com/app.apk"},
               {"abi":"universal","name":"universal.apk","url":"https://github.com/liao-zc/OmniPlayer/releases/download/v0.5.72/universal.apk"}
             ]}
        """.trimIndent()

        val release = UpdateManifestParser.parseManifest(manifest, listOf("arm64-v8a"))

        assertTrue(release?.apkUrl?.endsWith("universal.apk") == true)
    }

    @Test
    fun githubRateLimitUsesResetTimestampAndDoesNotRetryBeforeIt() {
        val now = 1_800_000_000_000L
        val resetAt = now + 3_600_000L

        assertTrue(UpdateManifestParser.isRateLimited(403, "0", null, ""))
        assertTrue(UpdateManifestParser.isRateLimited(429, null, "120", ""))
        assertFalse(UpdateManifestParser.isRateLimited(403, "42", null, "forbidden"))
        assertEquals(resetAt, UpdateManifestParser.retryAt((resetAt / 1_000L).toString(), null, now))
        assertEquals(now + 120_000L, UpdateManifestParser.retryAt(null, "120", now))
        assertNull(UpdateManifestParser.retryAt((now / 1_000L).toString(), null, now))
    }

    @Test
    fun releaseCacheExpiresAtConfiguredAge() {
        val fetchedAt = 10_000L

        assertTrue(UpdateManifestParser.isCacheFresh(fetchedAt, fetchedAt + 86_399_999L, 86_400_000L))
        assertFalse(UpdateManifestParser.isCacheFresh(fetchedAt, fetchedAt + 86_400_000L, 86_400_000L))
    }

    @Test
    fun githubReleaseApiCarriesApkAssetSize() {
        val raw = """
            {"tag_name":"v0.6.40","html_url":"https://github.com/liao-zc/OmniPlayer/releases/tag/v0.6.40",
             "assets":[{"name":"OmniPlayer-0.6.40-arm64-v8a.apk",
             "browser_download_url":"https://github.com/liao-zc/OmniPlayer/releases/download/v0.6.40/OmniPlayer-0.6.40-arm64-v8a.apk",
             "size":987654,"digest":"sha256:${"c".repeat(64)}"}]}
        """.trimIndent()

        val release = UpdateManifestParser.parseReleaseApi(raw, listOf("arm64-v8a"))

        assertEquals(987654L, release?.sizeBytes)
        assertEquals("c".repeat(64), release?.sha256)
    }
}

package com.omniplayer.network

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkParserRedirectPolicyTest {
    @Test
    fun redirectedPlayerHostGetsProbeWindowWhenItIsCurrentWebViewPage() {
        assertTrue(
            NetworkNormalVideoProcessor.isCurrentParserPageReady(
                activeParserUrl = "https://parser.example/line/1",
                callbackUrl = "https://player.cdn.example/watch?id=42#video",
                currentWebViewUrl = "https://player.cdn.example/watch?id=42#other",
                failedParserUrl = null
            )
        )
    }

    @Test
    fun stalePageFinishedCallbackCannotExtendOrAdvanceCurrentParserRoute() {
        assertFalse(
            NetworkNormalVideoProcessor.isCurrentParserPageReady(
                activeParserUrl = "https://parser.example/line/2",
                callbackUrl = "https://player.cdn.example/watch?id=42",
                currentWebViewUrl = "https://parser.example/line/2",
                failedParserUrl = null
            )
        )
    }

    @Test
    fun failedOrNonHttpPageDoesNotGetProbeWindow() {
        assertFalse(
            NetworkNormalVideoProcessor.isCurrentParserPageReady(
                activeParserUrl = "https://parser.example/line/1",
                callbackUrl = "https://player.cdn.example/watch",
                currentWebViewUrl = "https://player.cdn.example/watch",
                failedParserUrl = "https://parser.example/line/1"
            )
        )
        assertFalse(
            NetworkNormalVideoProcessor.isCurrentParserPageReady(
                activeParserUrl = "https://parser.example/line/1",
                callbackUrl = "file:///android_asset/error.html",
                currentWebViewUrl = "file:///android_asset/error.html",
                failedParserUrl = null
            )
        )
    }

    @Test
    fun onlyRecognizableVerificationInterstitialsAreSkipped() {
        assertTrue(
            NetworkNormalVideoProcessor.isParserChallengeEvidence(
                "Just a moment... Checking your browser before accessing this site"
            )
        )
        assertTrue(
            NetworkNormalVideoProcessor.isParserChallengeEvidence(
                "Please verify you are human to continue"
            )
        )
        assertFalse(
            NetworkNormalVideoProcessor.isParserChallengeEvidence(
                "The player is loading. Verification status: unavailable"
            )
        )
        assertFalse(
            NetworkNormalVideoProcessor.isParserChallengeEvidence(
                "Cloudflare provides content delivery and security services"
            )
        )
    }
}

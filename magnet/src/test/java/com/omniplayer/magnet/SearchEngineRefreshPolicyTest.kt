package com.omniplayer.magnet

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchEngineRefreshPolicyTest {
    @Test fun confirmedUnavailableEnginesAreDisabled() {
        assertFalse(SearchEngineRefreshPolicy.enabledAfterCheck(false))
    }

    @Test fun confirmedAvailableEnginesAreReEnabled() {
        assertTrue(SearchEngineRefreshPolicy.enabledAfterCheck(true))
    }
}

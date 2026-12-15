package com.omniplayer.magnet

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchEngineRefreshPolicyTest {
    @Test fun confirmedUnavailableEnginesAreDisabled() {
        assertFalse(SearchEngineRefreshPolicy.enabledAfterCheck(true, false))
    }

    @Test fun confirmedAvailableEnginesAreReEnabled() {
        assertTrue(SearchEngineRefreshPolicy.enabledAfterCheck(false, true))
    }

    @Test fun unknownResultsPreserveManualAndPreviousState() {
        assertTrue(SearchEngineRefreshPolicy.enabledAfterCheck(true, null))
        assertFalse(SearchEngineRefreshPolicy.enabledAfterCheck(false, null))
    }
}

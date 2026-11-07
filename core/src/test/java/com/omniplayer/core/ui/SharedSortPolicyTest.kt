package com.omniplayer.core.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class SharedSortPolicyTest {
    @Test
    fun appliesAscendingAndDescendingUsingFeatureComparator() {
        val rows = listOf("large" to 9, "small" to 1, "middle" to 5)
        val comparator = compareBy<Pair<String, Int>> { it.second }

        assertEquals(
            listOf("small", "middle", "large"),
            SharedSortPolicy.sort(rows, comparator, descending = false).map { it.first }
        )
        assertEquals(
            listOf("large", "middle", "small"),
            SharedSortPolicy.sort(rows, comparator, descending = true).map { it.first }
        )
    }
}

package com.omniplayer.magnet

import org.junit.Assert.assertEquals
import org.junit.Test

class TaskListSortPolicyTest {
    private val rows = listOf(
        LibraryEntry("Beta", "b", totalBytes = 20, time = 2),
        LibraryEntry("Alpha", "a", totalBytes = 10, time = 1),
        LibraryEntry("Gamma", "g", totalBytes = 30, time = 3)
    )

    @Test fun allFourSortKeysSupportBothDirections() {
        val expected = mapOf(
            TaskSortField.NAME to listOf("a", "b", "g"),
            TaskSortField.SIZE to listOf("a", "b", "g"),
            TaskSortField.TIME to listOf("a", "b", "g"),
            TaskSortField.SPEED to listOf("a", "g", "b")
        )
        val speed = mapOf("b" to 30, "g" to 20, "a" to 10)
        for (field in TaskSortField.entries) {
            assertEquals(field.name, expected.getValue(field), TaskListSortPolicy.sort(rows, field, false, speed).map { it.source })
            assertEquals(field.name, expected.getValue(field).reversed(), TaskListSortPolicy.sort(rows, field, true, speed).map { it.source })
        }
    }
}

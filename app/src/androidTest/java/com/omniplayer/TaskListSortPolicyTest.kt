package com.omniplayer

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.omniplayer.magnet.LibraryEntry
import com.omniplayer.magnet.TaskListSortPolicy
import com.omniplayer.magnet.TaskSortField
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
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
        for (field in TaskSortField.entries) {
            val ascending = TaskListSortPolicy.sort(rows, field, false, mapOf("b" to 30, "g" to 20, "a" to 10)).map { it.source }
            assertEquals(field.name, expected.getValue(field), ascending)
            assertEquals(field.name, expected.getValue(field).reversed(), TaskListSortPolicy.sort(rows, field, true, mapOf("b" to 30, "g" to 20, "a" to 10)).map { it.source })
        }
    }
}

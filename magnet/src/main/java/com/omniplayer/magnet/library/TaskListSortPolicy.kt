package com.omniplayer.magnet

enum class TaskSortField(val label: String) {
    NAME("文件名称"), SIZE("文件大小"), TIME("下载时间"), SPEED("下载速度")
}

object TaskListSortPolicy {
    fun sort(
        entries: List<LibraryEntry>,
        field: TaskSortField,
        descending: Boolean,
        speedBySource: Map<String, Int>
    ): List<LibraryEntry> {
        val comparator = when (field) {
            TaskSortField.NAME -> compareBy<LibraryEntry> { it.title.lowercase() }
            TaskSortField.SIZE -> compareBy { it.totalBytes }
            TaskSortField.TIME -> compareBy { it.time }
            TaskSortField.SPEED -> compareBy { speedBySource[it.source] ?: 0 }
        }.thenBy { it.source }
        return if (descending) entries.sortedWith(comparator.reversed()) else entries.sortedWith(comparator)
    }
}

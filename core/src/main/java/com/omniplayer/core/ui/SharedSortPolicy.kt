package com.omniplayer.core.ui

/** Applies one consistent ascending/descending rule while keeping feature-specific comparators local. */
object SharedSortPolicy {
    fun <T> sort(items: List<T>, comparator: Comparator<T>, descending: Boolean): List<T> =
        if (descending) items.sortedWith(comparator.reversed()) else items.sortedWith(comparator)
}

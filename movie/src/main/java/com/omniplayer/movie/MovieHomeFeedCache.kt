package com.omniplayer.movie

internal data class MovieHomeFeedSnapshot(
    val rows: List<MovieItem>,
    val error: String = ""
)

/** Retains each source's first home response for the lifetime of the app process. */
internal object MovieHomeFeedCache {
    private data class SourceKey(val id: String, val url: String)

    private val snapshots = mutableMapOf<SourceKey, MovieHomeFeedSnapshot>()

    @Synchronized
    fun get(source: MovieSource): MovieHomeFeedSnapshot? = snapshots[SourceKey(source.id, source.url)]
        ?.let { it.copy(rows = it.rows.toList()) }

    @Synchronized
    fun put(source: MovieSource, snapshot: MovieHomeFeedSnapshot) {
        snapshots[SourceKey(source.id, source.url)] = snapshot.copy(rows = snapshot.rows.toList())
    }

    @Synchronized
    fun remove(source: MovieSource) {
        snapshots.remove(SourceKey(source.id, source.url))
    }
}

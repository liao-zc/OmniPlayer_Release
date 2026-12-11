package com.omniplayer.movie.runtime

data class TvBoxScriptProvider(
    val key: String,
    val name: String,
    val api: String,
    val configUrl: String,
    val extension: String = "",
    val spider: String = "",
    val headers: Map<String, String> = emptyMap()
)

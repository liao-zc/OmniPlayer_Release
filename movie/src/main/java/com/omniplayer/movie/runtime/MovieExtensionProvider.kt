package com.omniplayer.movie.runtime

data class MovieExtensionProvider(
    val key: String,
    val name: String,
    val api: String,
    val configUrl: String,
    val extension: String = "",
    val javaExtensionJar: String = "",
    val headers: Map<String, String> = emptyMap()
)

package com.omniplayer.magnet

import com.omniplayer.magnet.protocol.ed2k.Ed2kLink

/** Routes each supported link format to its own parser and canonical form. */
fun normalizeP2pResourceUri(raw: String): String? =
    normalizeMagnetUri(raw) ?: Ed2kLink.parse(raw)?.canonicalUri

fun p2pResourceTitle(source: String): String =
    Ed2kLink.parse(source)?.name ?: magnetTitle(source)

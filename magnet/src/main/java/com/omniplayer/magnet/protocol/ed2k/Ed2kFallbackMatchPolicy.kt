package com.omniplayer.magnet.protocol.ed2k

/** Matches search results to the requested media title before automatic failover. */
object Ed2kFallbackMatchPolicy {
    const val MINIMUM_CONFIDENCE = 0.72

    data class Candidate(val name: String, val link: String, val sources: Int, val completeSources: Int)
    data class Match(val candidate: Candidate, val confidence: Double)

    fun bestMatch(query: String, candidates: List<Candidate>): Match? {
        val expected = normalize(query).takeIf { it.length >= 5 } ?: return null
        return candidates.asSequence()
            .filter { it.sources > 0 && it.link.startsWith("ed2k://", ignoreCase = true) }
            .mapNotNull { candidate ->
                val actual = normalize(candidate.name)
                if (actual.length < 5) return@mapNotNull null
                val confidence = confidence(expected, actual)
                if (confidence < MINIMUM_CONFIDENCE) null else Match(candidate, confidence)
            }
            .maxWithOrNull(compareBy<Match> { it.confidence }
                .thenBy { it.candidate.completeSources }
                .thenBy { it.candidate.sources })
    }

    private fun confidence(expected: String, actual: String): Double {
        if (expected == actual) return 1.0
        if (expected.length >= 7 && (expected.contains(actual) || actual.contains(expected))) return 0.96
        val left = bigrams(expected)
        val right = bigrams(actual)
        val union = left union right
        return if (union.isEmpty()) 0.0 else (left intersect right).size.toDouble() / union.size
    }

    private fun normalize(value: String): String = value.substringBeforeLast('.', value)
        .lowercase()
        .filter { it.isLetterOrDigit() }

    private fun bigrams(value: String): Set<String> =
        (0 until value.length - 1).mapTo(mutableSetOf()) { value.substring(it, it + 2) }
}

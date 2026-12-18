package com.omniplayer.movie

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** Online audit for every bundled source, skipping only sources unavailable in the current network. */
@RunWith(AndroidJUnit4::class)
class MovieSourcesSearchAuditTest {
    @Test fun everyReachableBundledSourceReturnsSearchRows() {
        val arguments = InstrumentationRegistry.getArguments()
        assumeTrue(arguments.getString("movieSourcesSearchAudit") == "true")
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val requestedIds = arguments.getString("movieSourcesSearchSourceIds").orEmpty()
            .split(',').filter(String::isNotBlank).toSet()
        val diagnosticIds = arguments.getString("movieSourcesSearchDiagnosticSourceIds").orEmpty()
            .split(',').filter(String::isNotBlank).toSet()
        val discoveryOnly = arguments.getString("movieSourcesSearchDiscoveryOnly") == "true"
        val diagnosticOnly = arguments.getString("movieSourcesSearchDiagnosticOnly") == "true"
        val sources = MovieSources.presets(context).filter { requestedIds.isEmpty() || it.id in requestedIds }
        val queries = arguments.getString("movieSourcesSearchQueries").orEmpty()
            .split(',').filter(String::isNotBlank)
            .ifEmpty {
                listOf(
                    "\u54ea\u5412",
                    "\u5e86\u4f59\u5e74",
                    "\u6d41\u6d6a\u5730\u7403",
                    "\u9b3c\u706d\u4e4b\u5203",
                    "\u6d77\u8d3c\u738b",
                    "\u8718\u86db\u4fa0"
                )
            }
        val maxQueries = arguments.getString("movieSourcesSearchMaxQueries")?.toIntOrNull()
            ?.coerceIn(1, queries.size.coerceAtLeast(1)) ?: MAX_SEARCH_QUERIES_PER_SOURCE
        check(sources.isNotEmpty()) { "No bundled movie sources selected for search audit" }

        val failures = mutableListOf<String>()
        val sourceStatuses = mutableListOf<String>()
        var searched = 0
        var skippedUnavailable = 0
        var skippedInvalid = 0
        for (source in sources) {
            val providerResult = runCatching { MovieCatalog.providers(source) }
            val error = providerResult.exceptionOrNull()
            if (error != null) {
                if (isInvalidSource(error)) {
                    skippedInvalid++
                    sourceStatuses += "${source.id}=SKIP_INVALID_SOURCE"
                    android.util.Log.i("MovieSourcesSearchAudit", "${source.id}|SKIP_INVALID_SOURCE|${error.message}")
                } else if (isUnavailableInCurrentNetwork(error)) {
                    skippedUnavailable++
                    sourceStatuses += "${source.id}=SKIP_UNAVAILABLE"
                    android.util.Log.i("MovieSourcesSearchAudit", "${source.id}|SKIP_UNAVAILABLE|${error.message}")
                } else {
                    failures += "${source.id}: provider discovery uncertain: ${error.javaClass.simpleName}: ${error.message}"
                    sourceStatuses += "${source.id}=UNVERIFIED_DISCOVERY"
                    android.util.Log.e(
                        "MovieSourcesSearchAudit",
                        "${source.id}|UNVERIFIED_DISCOVERY|${error.javaClass.simpleName}:${error.message}"
                    )
                }
                continue
            }
            val providers = providerResult.getOrDefault(emptyList())
            val searchableProviders = providers.count { it.searchable }
            if (source.id in diagnosticIds) {
                val candidates = providers.filter { it.searchable }
                val sample = listOfNotNull(
                    candidates.firstOrNull(),
                    candidates.getOrNull(candidates.size / 2),
                    candidates.lastOrNull()
                ).distinctBy { it.key }
                sample.forEach { provider ->
                        val result = runCatching { MovieCatalog.searchProviderResponse(provider, queries.first(), context) }
                        val detail = result.fold(
                            { payload ->
                                val rows = MovieCatalog.parseRows(payload, provider)
                                "rows=${rows.size}|payload=${payload.take(1_000).replace('\n', ' ')}"
                            },
                            { error -> "${error.javaClass.simpleName}: ${error.stackTraceToString().take(2_000)}" }
                        )
                        android.util.Log.i("MovieSourcesProviderDiagnostic", "${source.id}|${provider.name}|$detail")
                }
            }
            if (diagnosticOnly) {
                sourceStatuses += "${source.id}=DIAGNOSED_${providers.size}"
                continue
            }
            if (discoveryOnly) {
                sourceStatuses += "${source.id}=DISCOVERED_${providers.size}"
                android.util.Log.i("MovieSourcesSearchAudit", "${source.id}|DISCOVERED|providers=${providers.size}")
                continue
            }
            if (providers.isEmpty()) {
                skippedUnavailable++
                sourceStatuses += "${source.id}=SKIP_NO_PROVIDERS"
                android.util.Log.i("MovieSourcesSearchAudit", "${source.id}|SKIP_NO_PROVIDERS")
                continue
            }
            if (searchableProviders == 0) {
                failures += "${source.id}: ${providers.size} providers loaded, but none is searchable"
                sourceStatuses += "${source.id}=FAIL_NO_SEARCHABLE_PROVIDER"
                android.util.Log.e("MovieSourcesSearchAudit", "${source.id}|FAIL_NO_SEARCHABLE_PROVIDER|providers=${providers.size}")
                continue
            }

            val attempts = mutableListOf<String>()
            val recommendations = runCatching { MovieCatalog.fetch(source, "", context) }
                .onFailure { attempts += "home=${it.javaClass.simpleName}:${it.message}" }
                .getOrDefault(emptyList())
            val sourceTitles = recommendations.asSequence()
                .map { it.title.trim() }
                .filter { it.length >= 2 }
                .distinct()
                .take(1)
                .toList()
            // A failed source can otherwise allocate a new native JS runtime for every fallback title.
            // Two deterministic queries still separate an unusable API from a title-specific miss.
            val searchQueries = (sourceTitles + queries).distinct().take(maxQueries)
            var foundCount = 0
            var selectedQuery = ""
            for (query in searchQueries) {
                val result = runCatching { MovieCatalog.fetch(source, query, context) }
                    .onFailure { attempts += "$query=${it.javaClass.simpleName}:${it.message}" }
                    .getOrDefault(emptyList())
                if (result.isNotEmpty()) {
                    foundCount = result.size
                    selectedQuery = query
                    break
                }
            }
            if (foundCount > 0) {
                searched++
                sourceStatuses += "${source.id}=PASS"
                android.util.Log.i(
                    "MovieSourcesSearchAudit",
                    "${source.id}|PASS|providers=${providers.size}|searchable=$searchableProviders|query=$selectedQuery|rows=$foundCount"
                )
            } else if (providers.size == 1 && attempts.isNotEmpty() && attempts.all(::isInvalidSource)) {
                skippedInvalid++
                sourceStatuses += "${source.id}=SKIP_INVALID_SOURCE"
                android.util.Log.i(
                    "MovieSourcesSearchAudit",
                    "${source.id}|SKIP_INVALID_SOURCE|${attempts.joinToString("; ")}"
                )
            } else if (attempts.isNotEmpty() && attempts.all(::isInvalidSource)) {
                failures += "${source.id}: configured providers include invalid Java extension artifacts; source cannot be classified as invalid from one provider failure"
                sourceStatuses += "${source.id}=FAIL_PROVIDER_EXTENSION"
                android.util.Log.i(
                    "MovieSourcesSearchAudit",
                    "${source.id}|FAIL_PROVIDER_EXTENSION|providers=${providers.size}|${attempts.joinToString("; ")}"
                )
            } else if (attempts.isNotEmpty() && attempts.all { isUnavailableInCurrentNetwork(it) }) {
                skippedUnavailable++
                sourceStatuses += "${source.id}=SKIP_UNAVAILABLE_SEARCH"
                android.util.Log.i(
                    "MovieSourcesSearchAudit",
                    "${source.id}|SKIP_UNAVAILABLE_SEARCH_HOST|providers=${providers.size}|${attempts.joinToString("; ")}"
                )
            } else {
                val reason = attempts.joinToString("; ").ifBlank { "all configured queries returned zero rows" }
                val sample = sourceTitles.joinToString(",").ifBlank { "none" }
                val providerSamples = providers.asSequence()
                    .filter { it.searchable }
                    .take(6)
                    .joinToString(" | ") { "${it.name}:type=${it.type}:api=${it.api}" }
                failures += "${source.id}: providers=${providers.size}, searchable=$searchableProviders, homeTitles=$sample, " +
                    "providerSamples=$providerSamples; $reason"
                sourceStatuses += "${source.id}=FAIL_SEARCH"
                android.util.Log.e("MovieSourcesSearchAudit", "${source.id}|FAIL|$reason")
            }
        }

        android.util.Log.i(
            "MovieSourcesSearchAudit",
            "SUMMARY|sources=${sources.size}|searched=$searched|skippedUnavailable=$skippedUnavailable|failures=${failures.size}"
        )
        val summary =
            "SUMMARY|sources=${sources.size}|searched=$searched|skippedUnavailable=$skippedUnavailable|skippedInvalid=$skippedInvalid|" +
                "failures=${failures.size}|statuses=${sourceStatuses.joinToString(",")}"
        android.util.Log.i("MovieSourcesSearchAudit", summary)
        println("MovieSourcesSearchAudit $summary")
        assertTrue("Bundled source search audit failed: ${failures.joinToString(" || ")}; $summary", failures.isEmpty())
    }

    private fun isUnavailableInCurrentNetwork(error: Throwable): Boolean {
        val chain = generateSequence(error) { it.cause }.toList()
        if (chain.any {
                it is UnknownHostException || it is ConnectException || it is NoRouteToHostException || it is SocketTimeoutException ||
                    it is java.io.EOFException || it is java.net.ProtocolException
            }
        ) return true
        return chain.any { isUnavailableInCurrentNetwork(it.message.orEmpty()) }
    }

    private fun isInvalidSource(error: Throwable): Boolean =
        generateSequence(error) { it.cause }.any {
            it is UnsupportedMovieSourceException || isInvalidSource(it.message.orEmpty())
        }

    private fun isInvalidSource(message: String): Boolean =
        message.contains("not a valid JAR archive", ignoreCase = true) ||
            message.contains("接口不存在") || message.contains("API endpoint does not exist", ignoreCase = true) ||
            message.contains("contains no executable code", ignoreCase = true) ||
            message.contains("ClassNotFoundException", ignoreCase = true) ||
            message.contains("Didn't find class", ignoreCase = true) ||
            message.contains("does not extend TVBox Spider", ignoreCase = true) ||
            message.contains("Spider JAR MD5 mismatch", ignoreCase = true)

    private fun isUnavailableInCurrentNetwork(message: String): Boolean =
        message.contains("UnknownHostException") || message.contains("ConnectException") ||
            message.contains("NoRouteToHostException") || message.contains("SocketTimeoutException") ||
            message.contains("connection closed", ignoreCase = true) ||
            message.contains("connection reset", ignoreCase = true) ||
            message.contains("unexpected end of stream", ignoreCase = true) ||
            message.contains("unexpected token in expression: '<'", ignoreCase = true) ||
            message.contains("<!DOCTYPE html", ignoreCase = true) ||
            message.contains("value <html>", ignoreCase = true) ||
            message.contains("Invalid input length", ignoreCase = true) ||
            message.contains("EAI_NODATA", ignoreCase = true) || message.contains("Unable to resolve host", ignoreCase = true) ||
            message.contains("HTTP 401") || message.contains("HTTP 403") ||
            message.contains("HTTP 404") || message.contains("HTTP 408") || message.contains("HTTP 410") ||
            message.contains("HTTP 425") || message.contains("HTTP 429") ||
            Regex("HTTP 5\\d\\d", RegexOption.IGNORE_CASE).containsMatchIn(message)

    private companion object {
        const val MAX_SEARCH_QUERIES_PER_SOURCE = 2
    }
}

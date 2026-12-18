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
import java.util.concurrent.Callable
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/** Online source audit with bounded focused diagnostics and a separate full-search mode. */
@RunWith(AndroidJUnit4::class)
class MovieSourcesSearchAuditTest {
    @Test fun bundledMovieSourceAuditCompletes() {
        val arguments = InstrumentationRegistry.getArguments()
        assumeTrue(arguments.getString("movieSourcesSearchAudit") == "true")
        val runId = arguments.getString("movieSourcesSearchAuditRunId")
            ?.takeIf(String::isNotBlank) ?: System.currentTimeMillis().toString()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val requestedIds = arguments.getString("movieSourcesSearchSourceIds").orEmpty()
            .split(',').filter(String::isNotBlank).toSet()
        val diagnosticIds = arguments.getString("movieSourcesSearchDiagnosticSourceIds").orEmpty()
            .split(',').filter(String::isNotBlank).toSet()
        val discoveryOnly = arguments.getString("movieSourcesSearchDiscoveryOnly") == "true"
        val diagnosticOnly = arguments.getString("movieSourcesSearchDiagnosticOnly") == "true"
        val homeProviderDiagnostics = arguments.getString("movieSourcesSearchHomeProviderDiagnostics") == "true"
        val diagnosticProviderLimit = arguments.getString("movieSourcesSearchDiagnosticProviderLimit")
            ?.toIntOrNull()?.coerceIn(1, 5) ?: 1
        val diagnosticQuery = arguments.getString("movieSourcesSearchDiagnosticQuery")?.takeIf(String::isNotBlank) ?: "\u54ea\u5412"
        val focusedProviderTimeoutMs = arguments.getString("movieSourcesSearchFocusedProviderTimeoutMs")
            ?.toLongOrNull()?.coerceIn(1_000L, 60_000L) ?: 12_000L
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

        android.util.Log.i("MovieSourcesSearchAudit", "$runId|START|sources=${sources.size}|maxQueries=$maxQueries")
        val failures = mutableListOf<String>()
        val sourceStatuses = mutableListOf<String>()
        var searched = 0
        var skippedUnavailable = 0
        var skippedInvalid = 0
        for (source in sources) {
            val sourceStartedAt = android.os.SystemClock.elapsedRealtime()
            android.util.Log.i("MovieSourcesSearchAudit", "$runId|${source.id}|DISCOVERY_START")
            val providerResult = runCatching { MovieCatalog.providers(source) }
            val error = providerResult.exceptionOrNull()
            if (error != null) {
                if (isInvalidSource(error)) {
                    skippedInvalid++
                    sourceStatuses += "${source.id}=SKIP_INVALID_SOURCE"
                    android.util.Log.i("MovieSourcesSearchAudit", "$runId|${source.id}|SKIP_INVALID_SOURCE|${error.message}")
                } else if (isUnavailableInCurrentNetwork(error)) {
                    skippedUnavailable++
                    sourceStatuses += "${source.id}=SKIP_UNAVAILABLE"
                    android.util.Log.i("MovieSourcesSearchAudit", "$runId|${source.id}|SKIP_UNAVAILABLE|${error.message}")
                } else {
                    failures += "${source.id}: provider discovery uncertain: ${error.javaClass.simpleName}: ${error.message}"
                    sourceStatuses += "${source.id}=UNVERIFIED_DISCOVERY"
                    android.util.Log.e(
                        "MovieSourcesSearchAudit",
                        "$runId|${source.id}|UNVERIFIED_DISCOVERY|${error.javaClass.simpleName}:${error.message}"
                    )
                }
                continue
            }
            val providers = providerResult.getOrDefault(emptyList())
            val searchableProviders = providers.count { it.searchable }
            android.util.Log.i(
                "MovieSourcesSearchAudit",
                "$runId|${source.id}|DISCOVERED|providers=${providers.size}|searchable=$searchableProviders|elapsedMs=${android.os.SystemClock.elapsedRealtime() - sourceStartedAt}"
            )
            if (homeProviderDiagnostics) {
                val homeStartedAt = android.os.SystemClock.elapsedRealtime()
                val homeResult = runFocusedProbe(focusedProviderTimeoutMs) { MovieCatalog.fetch(source, "", context) }
                val homeItems = homeResult.getOrDefault(emptyList())
                android.util.Log.i(
                    "MovieSourcesSearchAudit",
                    "$runId|${source.id}|FOCUSED_HOME|rows=${homeItems.size}|elapsedMs=${android.os.SystemClock.elapsedRealtime() - homeStartedAt}|error=${homeResult.exceptionOrNull()?.javaClass?.simpleName}:${homeResult.exceptionOrNull()?.message.orEmpty()}"
                )
                val homeCandidates = homeItems.asSequence()
                    .filter { it.provider?.searchable == true }
                    .distinctBy { it.provider?.key }
                    .take(diagnosticProviderLimit)
                    .toList()
                val providerProbes = if (homeCandidates.isNotEmpty()) {
                    homeCandidates.mapNotNull { item -> item.provider?.let { it to item.title.take(96) } }
                } else {
                    val searchable = providers.filter { it.searchable }
                    val probeQuery = when (source.id) {
                        "dm" -> "\u9b3c\u706d\u4e4b\u5203"
                        "duanju", "aowu" -> "\u77ed\u5267"
                        else -> diagnosticQuery
                    }
                    listOfNotNull(searchable.firstOrNull(), searchable.getOrNull(searchable.size / 2), searchable.lastOrNull())
                        .distinctBy { it.key }
                        .take(diagnosticProviderLimit)
                        .map { it to probeQuery }
                }
                var searchReturnedRows = false
                var providerReturnedRows = false
                for ((provider, focusedQuery) in providerProbes) {
                    val queryStartedAt = android.os.SystemClock.elapsedRealtime()
                    android.util.Log.i(
                        "MovieSourcesSearchAudit",
                        "$runId|${source.id}|FOCUSED_SEARCH_START|query=$focusedQuery|timeoutMs=$focusedProviderTimeoutMs"
                    )
                    val aggregated = runFocusedProbe(focusedProviderTimeoutMs) {
                        MovieCatalog.fetch(
                            source,
                            focusedQuery,
                            context,
                            maxRows = 12,
                            timeoutMs = (focusedProviderTimeoutMs - 500L).coerceAtLeast(1_000L)
                        )
                    }
                    val aggregatedRows = aggregated.getOrDefault(emptyList())
                    android.util.Log.i(
                        "MovieSourcesSearchAudit",
                        "$runId|${source.id}|FOCUSED_SEARCH_DONE|query=$focusedQuery|rows=${aggregatedRows.size}|elapsedMs=${android.os.SystemClock.elapsedRealtime() - queryStartedAt}|error=${aggregated.exceptionOrNull()?.javaClass?.simpleName}:${aggregated.exceptionOrNull()?.message.orEmpty()}"
                    )
                    if (aggregatedRows.isNotEmpty()) {
                        searchReturnedRows = true
                        break
                    }
                    android.util.Log.i(
                        "MovieSourcesSearchAudit",
                        "$runId|${source.id}|FOCUSED_PROVIDER_START|${provider.key}|query=$focusedQuery|timeoutMs=$focusedProviderTimeoutMs"
                    )
                    val direct = runFocusedProbe(focusedProviderTimeoutMs) {
                        val payload = MovieCatalog.searchProviderResponse(provider, focusedQuery, context)
                        MovieCatalog.parseRows(payload, provider) to payload.take(500).replace('\n', ' ')
                    }
                    val response = direct.getOrNull()
                    if (response?.first?.isNotEmpty() == true) providerReturnedRows = true
                    android.util.Log.i(
                        "MovieSourcesSearchAudit",
                        "$runId|${source.id}|FOCUSED_PROVIDER_DONE|${provider.key}|${provider.name}|query=$focusedQuery|rows=${response?.first?.size ?: 0}|sample=${response?.second.orEmpty()}|elapsedMs=${android.os.SystemClock.elapsedRealtime() - queryStartedAt}|error=${direct.exceptionOrNull()?.javaClass?.simpleName}:${direct.exceptionOrNull()?.message.orEmpty()}"
                    )
                }
                if (providerProbes.isEmpty()) {
                    android.util.Log.i("MovieSourcesSearchAudit", "$runId|${source.id}|FOCUSED_PROVIDER_NONE")
                }
                val searchStatus = when {
                    searchReturnedRows -> {
                        searched++
                        "AGGREGATED_ROWS"
                    }
                    providerReturnedRows -> {
                        failures += "${source.id}: sampled provider returned rows, but source search returned none"
                        "AGGREGATOR_MISSED_PROVIDER_ROWS"
                    }
                    else -> "NO_ROWS_OR_UNCERTAIN"
                }
                sourceStatuses += "${source.id}=$searchStatus"
                continue
            }
            if (source.id in diagnosticIds) {
                val candidates = providers.filter { it.searchable }
                val sample = listOfNotNull(
                    candidates.firstOrNull(),
                    candidates.getOrNull(candidates.size / 2),
                    candidates.lastOrNull()
                ).distinctBy { it.key }.take(diagnosticProviderLimit)
                sample.forEach { provider ->
                    android.util.Log.i(
                        "MovieSourcesProviderDiagnostic",
                        "$runId|${source.id}|${provider.key}|START|query=$diagnosticQuery|api=${provider.api}"
                    )
                    val result = runFocusedProbe(focusedProviderTimeoutMs) {
                        val payload = MovieCatalog.searchProviderResponse(provider, diagnosticQuery, context)
                        MovieCatalog.parseRows(payload, provider) to payload.take(500).replace('\n', ' ')
                    }
                    val response = result.getOrNull()
                    val detail = result.fold(
                        { (rows, payload) -> "rows=${rows.size}|sample=${rows.take(2).joinToString { it.title }}|payload=$payload" },
                        { error -> "${error.javaClass.simpleName}: ${error.message}" }
                    )
                    android.util.Log.i("MovieSourcesProviderDiagnostic", "$runId|${source.id}|${provider.key}|DONE|$detail")
                }
            }
            if (diagnosticOnly) {
                sourceStatuses += "${source.id}=DIAGNOSED_${providers.size}"
                android.util.Log.i("MovieSourcesSearchAudit", "$runId|${source.id}|DIAGNOSED|providers=${providers.size}")
                continue
            }
            if (discoveryOnly) {
                sourceStatuses += "${source.id}=DISCOVERED_${providers.size}"
                android.util.Log.i("MovieSourcesSearchAudit", "$runId|${source.id}|DISCOVERED_ONLY|providers=${providers.size}")
                continue
            }
            if (providers.isEmpty()) {
                skippedUnavailable++
                sourceStatuses += "${source.id}=SKIP_NO_PROVIDERS"
                android.util.Log.i("MovieSourcesSearchAudit", "$runId|${source.id}|SKIP_NO_PROVIDERS")
                continue
            }
            if (searchableProviders == 0) {
                failures += "${source.id}: ${providers.size} providers loaded, but none is searchable"
                sourceStatuses += "${source.id}=FAIL_NO_SEARCHABLE_PROVIDER"
                android.util.Log.e("MovieSourcesSearchAudit", "$runId|${source.id}|FAIL_NO_SEARCHABLE_PROVIDER|providers=${providers.size}")
                continue
            }

            val attempts = mutableListOf<String>()
            val homeStartedAt = android.os.SystemClock.elapsedRealtime()
            val recommendations = runCatching { MovieCatalog.fetch(source, "", context) }
                .onFailure { attempts += "home=${it.javaClass.simpleName}:${it.message}" }
                .getOrDefault(emptyList())
            android.util.Log.i(
                "MovieSourcesSearchAudit",
                "$runId|${source.id}|HOME|rows=${recommendations.size}|elapsedMs=${android.os.SystemClock.elapsedRealtime() - homeStartedAt}"
            )
            val sourceTitles = recommendations.asSequence()
                .map { it.title.trim() }
                .filter { it.length >= 2 }
                .distinct()
                .take(maxQueries)
                .toList()
            // Reuse titles returned by this source before trying generic terms.
            // Specialized catalogs need a matching query; generic movie titles can falsely mark them broken.
            val sourceSpecificQueries = when (source.id) {
                "dm" -> listOf("\u9b3c\u706d\u4e4b\u5203", "\u6d77\u8d3c\u738b", "\u54b2\u672f\u56de\u6218")
                "duanju", "aowu" -> listOf("\u77ed\u5267", "\u91cd\u751f", "\u72c2\u98d9")
                else -> queries
            }
            val searchQueries = (sourceTitles.ifEmpty { sourceSpecificQueries }).distinct().take(maxQueries)
            var foundCount = 0
            var selectedQuery = ""
            for (query in searchQueries) {
                val queryStartedAt = android.os.SystemClock.elapsedRealtime()
                val result = runCatching { MovieCatalog.fetch(source, query, context) }
                    .onFailure { attempts += "$query=${it.javaClass.simpleName}:${it.message}" }
                    .getOrDefault(emptyList())
                android.util.Log.i(
                    "MovieSourcesSearchAudit",
                    "$runId|${source.id}|QUERY|${query.take(48)}|rows=${result.size}|elapsedMs=${android.os.SystemClock.elapsedRealtime() - queryStartedAt}"
                )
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
                    "$runId|${source.id}|PASS|providers=${providers.size}|searchable=$searchableProviders|query=$selectedQuery|rows=$foundCount|elapsedMs=${android.os.SystemClock.elapsedRealtime() - sourceStartedAt}"
                )
            } else if (providers.size == 1 && attempts.isNotEmpty() && attempts.all(::isInvalidSource)) {
                skippedInvalid++
                sourceStatuses += "${source.id}=SKIP_INVALID_SOURCE"
                android.util.Log.i(
                    "MovieSourcesSearchAudit",
                    "$runId|${source.id}|SKIP_INVALID_SOURCE|${attempts.joinToString("; ")}"
                )
            } else if (attempts.isNotEmpty() && attempts.all(::isInvalidSource)) {
                failures += "${source.id}: configured providers include invalid Java extension artifacts; source cannot be classified as invalid from one provider failure"
                sourceStatuses += "${source.id}=FAIL_PROVIDER_EXTENSION"
                android.util.Log.i(
                    "MovieSourcesSearchAudit",
                    "$runId|${source.id}|FAIL_PROVIDER_EXTENSION|providers=${providers.size}|${attempts.joinToString("; ")}"
                )
            } else if (attempts.isNotEmpty() && attempts.all { isUnavailableInCurrentNetwork(it) }) {
                skippedUnavailable++
                sourceStatuses += "${source.id}=SKIP_UNAVAILABLE_SEARCH"
                android.util.Log.i(
                    "MovieSourcesSearchAudit",
                    "$runId|${source.id}|SKIP_UNAVAILABLE_SEARCH_HOST|providers=${providers.size}|${attempts.joinToString("; ")}"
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
                android.util.Log.e("MovieSourcesSearchAudit", "$runId|${source.id}|FAIL|$reason")
            }
        }

        android.util.Log.i(
            "MovieSourcesSearchAudit",
            "$runId|SUMMARY|sources=${sources.size}|searched=$searched|skippedUnavailable=$skippedUnavailable|failures=${failures.size}"
        )
        val summary =
            "$runId|SUMMARY|sources=${sources.size}|searched=$searched|skippedUnavailable=$skippedUnavailable|skippedInvalid=$skippedInvalid|" +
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

    private fun <T> runFocusedProbe(timeoutMs: Long, action: () -> T): Result<T> {
        val task = FutureTask(Callable(action))
        Thread(task, "movie-source-focused-probe").apply {
            isDaemon = true
            start()
        }
        return runCatching { task.get(timeoutMs, TimeUnit.MILLISECONDS) }
            .onFailure { task.cancel(true) }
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
            Regex("(?:HTTP |CONNECT[: ]+)5\\d\\d", RegexOption.IGNORE_CASE).containsMatchIn(message) ||
            message.contains("proxy tunnel", ignoreCase = true) ||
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

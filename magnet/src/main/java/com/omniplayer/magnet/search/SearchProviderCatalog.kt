package com.omniplayer.magnet

import android.content.Context
import android.net.Uri
import com.omniplayer.core.config.FeatureConfigStore
import org.json.JSONArray
import org.json.JSONObject

/** User-facing source entry. Source-specific behavior lives in bundled data. */
data class SearchProvider(
    val name: String,
    val homepage: String,
    val queryUrl: String? = null,
    val enabled: Boolean = true,
    val available: Boolean? = null,
    val checkMessage: String = ""
)

internal object SearchEngineRefreshPolicy {
    fun enabledAfterCheck(available: Boolean): Boolean = available
}

data class SearchRetryPolicy(
    val statuses: Set<Int> = emptySet(),
    val attempts: Int = 0,
    val delayMs: Long = 0,
    val networkErrors: Boolean = false,
    val referer: String? = null,
    val useCookies: Boolean = false,
    val submitSearchAgain: Boolean = false
)

data class SearchProviderProfile(
    val provider: SearchProvider,
    val hosts: Set<String> = emptySet(),
    val queryInputSelectors: List<String> = emptyList(),
    val detailLinkSelectors: List<String> = emptyList(),
    val detailLinksMustMatchQuery: Boolean = false,
    val desktopUserAgent: Boolean = false,
    val nativePagination: Boolean = false,
    val resolvePublishedRoute: Boolean = false,
    val routeHosts: Set<String> = emptySet(),
    val intermediateHosts: Set<String> = emptySet(),
    val encodedAddressVariable: String = "",
    val scanListingOnly: Boolean = false,
    val frameSelectors: List<String> = emptyList(),
    val challengeSelectors: List<String> = emptyList(),
    val retryPolicies: List<SearchRetryPolicy> = emptyList()
) {
    fun matchesHost(rawHost: String?): Boolean {
        val host = rawHost.orEmpty().lowercase().removePrefix("www.")
        return host.isNotBlank() && hosts.any { pattern ->
            val value = pattern.lowercase().removePrefix("www.")
            providerHostMatches(value, host)
        }
    }

    fun matchesRouteHost(rawHost: String?): Boolean {
        val host = rawHost.orEmpty().lowercase().removePrefix("www.")
        return host.isNotBlank() && routeHosts.any { pattern ->
            providerHostMatches(pattern.lowercase().removePrefix("www."), host)
        }
    }

    fun retryFor(status: Int): SearchRetryPolicy? = retryPolicies.firstOrNull { status in it.statuses }

    fun toScannerJson(): JSONObject = JSONObject()
        .put("queryInputSelectors", JSONArray(queryInputSelectors))
        .put("detailLinkSelectors", JSONArray(detailLinkSelectors))
        .put("detailLinksMustMatchQuery", detailLinksMustMatchQuery)
        .put("resolvePublishedRoute", resolvePublishedRoute)
        .put("routeHosts", JSONArray(routeHosts))
        .put("intermediateHosts", JSONArray(intermediateHosts))
        .put("encodedAddressVariable", encodedAddressVariable)
        .put("scanListingOnly", scanListingOnly)
        .put("frameSelectors", JSONArray(frameSelectors))
}

data class SearchProviderDefinition(
    val profile: SearchProviderProfile,
    val isDefault: Boolean,
    val alwaysInclude: Boolean = false,
    val legacyHomepages: Set<String> = emptySet(),
    val legacyNames: Set<String> = emptySet(),
    val introducedRevision: Int = 1
)

data class SearchProviderCatalog(
    val definitions: List<SearchProviderDefinition>,
    val retiredHomepages: Set<String>,
    val revision: Int = 1
) {
    val providers: List<SearchProvider> get() = definitions.map { it.profile.provider }
    val defaultProvider: SearchProvider get() = definitions.first { it.isDefault }.profile.provider

    fun profileFor(provider: SearchProvider): SearchProviderProfile? = definitions
        .firstOrNull { definition ->
            definition.profile.hosts.any { sameHostPattern(it, Uri.parse(provider.homepage).host) } ||
                definition.legacyHomepages.any { sameAddress(it, provider.homepage) }
        }?.profile

    fun definitionForHomepage(homepage: String): SearchProviderDefinition? = definitions.firstOrNull { definition ->
        sameAddress(definition.profile.provider.homepage, homepage) ||
            definition.legacyHomepages.any { sameAddress(it, homepage) }
    }

    fun isRetired(homepage: String): Boolean = retiredHomepages.any { sameAddress(it, homepage) }

    companion object {
        fun load(context: Context): SearchProviderCatalog =
            parse(FeatureConfigStore.readObject(context, ASSET_NAME).toString())

        fun parse(raw: String): SearchProviderCatalog {
            val root = JSONObject(raw.trimStart('\uFEFF'))
            val entries = root.getJSONArray("providers")
            val definitions = (0 until entries.length()).map { index ->
                val row = entries.getJSONObject(index)
                val homepage = row.getString("homepage")
                val provider = SearchProvider(
                    name = row.getString("name"),
                    homepage = homepage,
                    queryUrl = row.optString("queryUrl").takeIf(String::isNotBlank)
                )
                val profileJson = row.optJSONObject("profile") ?: JSONObject()
                val retries = profileJson.optJSONArray("retryPolicies") ?: JSONArray()
                val profile = SearchProviderProfile(
                    provider = provider,
                    hosts = strings(row.optJSONArray("hosts")).toSet(),
                    queryInputSelectors = strings(profileJson.optJSONArray("queryInputSelectors")),
                    detailLinkSelectors = strings(profileJson.optJSONArray("detailLinkSelectors")),
                    detailLinksMustMatchQuery = profileJson.optBoolean("detailLinksMustMatchQuery"),
                    desktopUserAgent = profileJson.optBoolean("desktopUserAgent"),
                    nativePagination = profileJson.optBoolean("nativePagination"),
                    resolvePublishedRoute = profileJson.optBoolean("resolvePublishedRoute"),
                    routeHosts = strings(profileJson.optJSONArray("routeHosts")).toSet(),
                    intermediateHosts = strings(profileJson.optJSONArray("intermediateHosts")).toSet(),
                    encodedAddressVariable = profileJson.optString("encodedAddressVariable"),
                    scanListingOnly = profileJson.optBoolean("scanListingOnly"),
                    frameSelectors = strings(profileJson.optJSONArray("frameSelectors")),
                    challengeSelectors = strings(profileJson.optJSONArray("challengeSelectors")),
                    retryPolicies = (0 until retries.length()).map { retryIndex ->
                        val retry = retries.getJSONObject(retryIndex)
                        SearchRetryPolicy(
                            statuses = strings(retry.optJSONArray("statuses")).mapNotNull(String::toIntOrNull).toSet(),
                            attempts = retry.optInt("attempts"),
                            delayMs = retry.optLong("delayMs"),
                            networkErrors = retry.optBoolean("networkErrors"),
                            referer = retry.optString("referer").takeIf(String::isNotBlank),
                            useCookies = retry.optBoolean("useCookies"),
                            submitSearchAgain = retry.optBoolean("submitSearchAgain")
                        )
                    }
                )
                SearchProviderDefinition(
                    profile = profile,
                    isDefault = row.optBoolean("default"),
                    alwaysInclude = row.optBoolean("alwaysInclude"),
                    legacyHomepages = strings(row.optJSONArray("legacyHomepages")).toSet(),
                    legacyNames = strings(row.optJSONArray("legacyNames")).toSet(),
                    introducedRevision = row.optInt("introducedRevision", 1).coerceAtLeast(1)
                )
            }
            require(definitions.isNotEmpty()) { "At least one search provider is required" }
            require(definitions.count { it.isDefault } == 1) { "Exactly one default search provider is required" }
            return SearchProviderCatalog(
                definitions = definitions,
                retiredHomepages = strings(root.optJSONArray("retiredHomepages")).toSet(),
                revision = root.optInt("revision", 1).coerceAtLeast(1)
            )
        }

        private fun strings(array: JSONArray?): List<String> = array?.let { values ->
            (0 until values.length()).mapNotNull { values.optString(it).takeIf(String::isNotBlank) }
        }.orEmpty()

        private fun sameAddress(first: String, second: String): Boolean =
            canonicalHost(first) == canonicalHost(second)

        private fun sameHostPattern(pattern: String, rawHost: String?): Boolean {
            val host = rawHost.orEmpty().lowercase().removePrefix("www.")
            val value = pattern.lowercase().removePrefix("www.")
            return providerHostMatches(value, host)
        }

        private fun canonicalHost(address: String): String = runCatching {
            Uri.parse(address).host.orEmpty().lowercase().removePrefix("www.")
        }.getOrDefault(address.trim().lowercase())

        private const val ASSET_NAME = "features/magnet/search-providers.json"
    }
}

private fun providerHostMatches(pattern: String, host: String): Boolean =
    Regex("^" + pattern.split('*').joinToString(".*") { Regex.escape(it) } + "$").matches(host)

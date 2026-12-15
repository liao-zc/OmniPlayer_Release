package com.omniplayer.magnet

import org.jsoup.Connection
import org.jsoup.Jsoup
import java.io.IOException
import java.net.URLEncoder

data class SearchEngineCheckResult(val available: Boolean?, val message: String)

/** Generic site reachability check. Network and challenge failures stay unknown. */
object SearchEngineAvailability {
    fun check(provider: SearchProvider, recentQueries: List<String>): SearchEngineCheckResult {
        val query = recentQueries.firstOrNull(String::isNotBlank)?.trim()?.take(120) ?: "\u7535\u5f71"
        return try {
            val searchUrl = provider.queryUrl?.takeIf(String::isNotBlank)
                ?.replace("%s", URLEncoder.encode(query, "UTF-8"))
            if (searchUrl != null) {
                inspect(searchUrl, provider.homepage)
            } else {
                val home = request(provider.homepage, provider.homepage)
                val problem = classify(home.statusCode(), home.body())
                if (problem != null) return problem
                val document = home.parse()
                val form = document.select("form").firstOrNull { candidate ->
                    candidate.select("input[name],textarea[name]").any { input ->
                        SEARCH_FIELD_MARKER.containsMatchIn(
                            listOf(input.attr("name"), input.attr("id"), input.attr("placeholder"), input.attr("class")).joinToString(" ")
                        )
                    }
                } ?: return SearchEngineCheckResult(null, "\u9996\u9875\u53ef\u8bbf\u95ee\uff1b\u672a\u627e\u5230\u901a\u7528\u641c\u7d22\u8868\u5355\uff0c\u4fdd\u7559\u5f53\u524d\u72b6\u6001")
                val searchField = form.select("input[name],textarea[name]").firstOrNull { input ->
                    SEARCH_FIELD_MARKER.containsMatchIn(
                        listOf(input.attr("name"), input.attr("id"), input.attr("placeholder"), input.attr("class")).joinToString(" ")
                    )
                } ?: return SearchEngineCheckResult(true, "\u9996\u9875\u53ef\u8bbf\u95ee\uff1b\u641c\u7d22\u8868\u5355\u9700\u6d4f\u89c8\u5668\u811a\u672c")
                val data = form.select("input[name],textarea[name],select[name]")
                    .filter { it.attr("type").lowercase() !in setOf("submit", "button", "reset", "file", "password") }
                    .associate { it.attr("name") to it.`val`() }
                    .filterKeys(String::isNotBlank)
                    .toMutableMap()
                data[searchField.attr("name")] = query
                val action = form.absUrl("action").ifBlank { provider.homepage }
                val method = if (form.attr("method").equals("post", true)) Connection.Method.POST else Connection.Method.GET
                val result = request(action, provider.homepage, method, data)
                classify(result.statusCode(), result.body()) ?: SearchEngineCheckResult(true, "\u641c\u7d22\u9875\u53ef\u8bbf\u95ee")
            }
        } catch (error: IOException) {
            SearchEngineCheckResult(null, "\u7f51\u7edc\u6682\u65f6\u4e0d\u901a\uff0c\u4fdd\u7559\u5f53\u524d\u72b6\u6001\uff1a${error.javaClass.simpleName}")
        } catch (error: Exception) {
            SearchEngineCheckResult(null, "\u65e0\u6cd5\u786e\u8ba4\u72b6\u6001\uff0c\u4fdd\u7559\u5f53\u524d\u72b6\u6001\uff1a${error.javaClass.simpleName}")
        }
    }

    private fun inspect(address: String, referer: String): SearchEngineCheckResult {
        val response = request(address, referer)
        return classify(response.statusCode(), response.body()) ?: SearchEngineCheckResult(true, "\u641c\u7d22\u9875\u53ef\u8bbf\u95ee")
    }

    private fun request(
        address: String,
        referer: String,
        method: Connection.Method = Connection.Method.GET,
        data: Map<String, String> = emptyMap()
    ): Connection.Response = Jsoup.connect(address)
        .userAgent(USER_AGENT)
        .referrer(referer)
        .timeout(TIMEOUT_MS)
        .followRedirects(true)
        .ignoreHttpErrors(true)
        .maxBodySize(MAX_BODY_BYTES)
        .method(method)
        .data(data)
        .execute()

    private fun classify(status: Int, body: String): SearchEngineCheckResult? {
        if (status == 404 || status == 410) return SearchEngineCheckResult(false, "HTTP $status")
        if (status == 401 || status == 403 || status == 429 || status >= 500) {
            return SearchEngineCheckResult(null, "HTTP $status\uff1b\u53ef\u80fd\u4e3a\u9650\u6d41\u6216\u670d\u52a1\u6682\u65f6\u6545\u969c")
        }
        if (status !in 200..299) return SearchEngineCheckResult(false, "HTTP $status")
        val text = body.take(200_000)
        if (CHALLENGE_MARKER.containsMatchIn(text)) {
            return SearchEngineCheckResult(null, "\u7f51\u7ad9\u8981\u6c42\u4eba\u673a\u9a8c\u8bc1\uff0c\u4fdd\u7559\u5f53\u524d\u72b6\u6001")
        }
        if (RETIRED_MARKER.containsMatchIn(text)) return SearchEngineCheckResult(false, "\u7ad9\u70b9\u5df2\u5173\u95ed\u6216\u57df\u540d\u5931\u6548")
        if (text.isBlank()) return SearchEngineCheckResult(null, "\u8fd4\u56de\u9875\u9762\u4e3a\u7a7a\uff0c\u4fdd\u7559\u5f53\u524d\u72b6\u6001")
        return null
    }

    private const val TIMEOUT_MS = 12_000
    private const val MAX_BODY_BYTES = 1_500_000
    private const val USER_AGENT = "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36"
    private val SEARCH_FIELD_MARKER = Regex("(?i)(^|[^a-z0-9])(?:search(?:box|input|form)?|query|keywords?|key|wd|q|kw)(?:$|[^a-z0-9])|\u641c\u7d22|\u5173\u952e\u8bcd")
    private val CHALLENGE_MARKER = Regex("(?i)(cf-chl-|captcha|verify you are human|security check|\u4eba\u673a\u9a8c\u8bc1|\u5b89\u5168\u9a8c\u8bc1|\u7ee7\u7eed\u8bbf\u95ee|\u70b9\u51fb\u7ee7\u7eed)")
    private val RETIRED_MARKER = Regex("(?i)(domain (?:is )?for sale|domain expired|account suspended|site disabled|\u57df\u540d\u51fa\u552e|\u57df\u540d\u5df2\u5230\u671f|\u7f51\u7ad9\u5df2\u5173\u95ed)")
}

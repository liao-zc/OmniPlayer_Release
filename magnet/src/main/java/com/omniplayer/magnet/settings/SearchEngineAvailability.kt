package com.omniplayer.magnet

import org.jsoup.Jsoup
import java.io.IOException

data class SearchEngineCheckResult(val available: Boolean, val message: String)

/** Checks whether the provider homepage can be reached over the network. */
object SearchEngineAvailability {
    fun check(provider: SearchProvider): SearchEngineCheckResult = try {
        val response = Jsoup.connect(provider.homepage)
            .userAgent(USER_AGENT)
            .timeout(TIMEOUT_MS)
            .followRedirects(true)
            .ignoreHttpErrors(true)
            .maxBodySize(MAX_BODY_BYTES)
            .execute()

        SearchEngineCheckResult(true, "可访问（HTTP ${response.statusCode()}）")
    } catch (error: IOException) {
        SearchEngineCheckResult(false, "网络暂时不通：${error.javaClass.simpleName}")
    } catch (error: Exception) {
        SearchEngineCheckResult(false, "无法连接：${error.javaClass.simpleName}")
    }

    private const val TIMEOUT_MS = 8_000
    private const val MAX_BODY_BYTES = 256_000
    private const val USER_AGENT = "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36"
}

package com.omniplayer.movie

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Opt-in device audit. Logs every bundled source and checks the same probe used by settings. */
@RunWith(AndroidJUnit4::class)
class MovieSourceCompatibilityAuditTest {
    @Test fun checksEveryBundledSourceThroughTheSettingsHealthProbe() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("movieSourceAudit") == "true")
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val requested = InstrumentationRegistry.getArguments().getString("movieSourceIds").orEmpty()
            .split(',').filter(String::isNotBlank).toSet()
        val sources = MovieSources.presets(context).filter { requested.isEmpty() || it.id in requested }
        val query = InstrumentationRegistry.getArguments().getString("movieSourceAuditQuery").orEmpty()
        check(sources.isNotEmpty()) { "No bundled movie sources selected for audit" }

        sources.forEach { source ->
            val result = runCatching {
                if (query.isBlank()) MovieCatalog.checkSource(source, context)
                else MovieCatalog.checkSource(source, context, listOf(query))
            }
                .getOrElse { MovieSourceCheckResult(false, "${it.javaClass.simpleName}: ${it.localizedMessage}") }
            val providerCount = runCatching { MovieCatalog.providers(source).size }.getOrDefault(0)
            android.util.Log.i(
                "MovieSourceAudit",
                "${source.id}|${if (result.available == true) "AVAILABLE" else if (result.available == false) "UNAVAILABLE" else "UNVERIFIED"}|providers=$providerCount|${result.message}"
            )
        }
    }
}

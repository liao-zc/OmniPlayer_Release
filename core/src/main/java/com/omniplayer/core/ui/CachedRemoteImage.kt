package com.omniplayer.core.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil.compose.AsyncImage
import coil.ImageLoader
import coil.disk.DiskCache
import coil.request.CachePolicy
import coil.request.ImageRequest
import java.net.URI
import com.omniplayer.core.FeatureDownloadDirectories
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Reuses remote artwork across screens and visits, reducing repeat transfers on slow links. */
@Composable
fun CachedRemoteImage(
    url: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Fit,
    feature: String,
    onError: ((Throwable) -> Unit)? = null
) {
    if (url.isBlank()) return
    val context = LocalContext.current
    val imageLoader = remember(context, feature) { FeatureImageLoaders.get(context, feature) }
    val requestUrl = remember(url) { normalizeImageUrl(url) }
    val request = remember(context, requestUrl) {
        ImageRequest.Builder(context)
            .data(requestUrl)
            .memoryCacheKey(requestUrl)
            .diskCacheKey(requestUrl)
            .setHeader("User-Agent", IMAGE_USER_AGENT)
            .setHeader("Accept", "image/avif,image/webp,image/apng,image/svg+xml,image/*,*/*;q=0.8")
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .networkCachePolicy(CachePolicy.ENABLED)
            .crossfade(true)
            .build()
    }
    AsyncImage(
        model = request,
        imageLoader = imageLoader,
        contentDescription = contentDescription,
        modifier = modifier,
        contentScale = contentScale,
        onError = { state -> onError?.invoke(state.result.throwable) }
    )
}

object FeatureImageLoaders {
    private val loaders = ConcurrentHashMap<String, ImageLoader>()

    fun get(context: android.content.Context, feature: String): ImageLoader {
        val directory = File(FeatureDownloadDirectories.cachePath(context, feature), "images")
        return loaders.getOrPut(directory.absolutePath) {
            ImageLoader.Builder(context.applicationContext)
                .diskCache { DiskCache.Builder().directory(directory).build() }
                .build()
        }
    }

    @OptIn(coil.annotation.ExperimentalCoilApi::class)
    fun clear(context: android.content.Context, feature: String) {
        val directory = File(FeatureDownloadDirectories.cachePath(context, feature), "images")
        val loader = loaders[directory.absolutePath]
        if (loader?.diskCache != null) loader.diskCache?.clear()
        else directory.deleteRecursively()
    }
}

private fun normalizeImageUrl(value: String): String = runCatching {
    URI(value.trim().replace(" ", "%20")).toASCIIString()
}.getOrElse { value.trim().replace(" ", "%20") }

private const val IMAGE_USER_AGENT =
    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

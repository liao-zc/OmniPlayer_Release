package com.github.catvod.crawler

import android.app.Activity
import android.content.Context
import android.net.Uri
import com.github.catvod.Runtime
import com.github.catvod.net.Net
import com.github.catvod.utils.Dialog
import com.github.catvod.utils.Js
import com.github.catvod.utils.Local
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

/** Binary compatibility surface required by existing Java provider extensions. */
abstract class Spider : AutoCloseable {
    @JvmField var context: Context? = null
    @JvmField var siteKey: String? = null
    @JvmField var net: Net? = null
    @JvmField var local: Local? = null
    @JvmField val js: Js = Js()

    open fun getActivity(): Activity? = Runtime.activity()

    @Throws(Exception::class)
    open fun init(context: Context) { this.context = context }

    @Throws(Exception::class)
    open fun init(context: Context, extend: String) { init(context) }

    @Throws(Exception::class)
    open fun homeContent(filter: Boolean): String = "{\"class\":[]}"

    @Throws(Exception::class)
    open fun homeVideoContent(): String = "{\"list\":[]}"

    @Throws(Exception::class)
    open fun categoryContent(tid: String, pg: String, filter: Boolean, extend: HashMap<String, String>): String = "{\"list\":[]}"

    @Throws(Exception::class)
    open fun detailContent(ids: List<String>): String = "{\"list\":[]}"

    @Throws(Exception::class)
    open fun searchContent(key: String, quick: Boolean): String = searchContent(key, quick, "1")

    @Throws(Exception::class)
    open fun searchContent(key: String, quick: Boolean, pg: String): String = "{\"list\":[]}"

    @Throws(Exception::class)
    open fun playerContent(flag: String, id: String, vipFlags: List<String>): String = "{}"

    @Throws(Exception::class)
    open fun liveContent(url: String): String = ""

    @Throws(Exception::class)
    open fun manualVideoCheck(): Boolean = false

    @Throws(Exception::class)
    open fun isVideoFormat(url: String): Boolean = false

    @Throws(Exception::class)
    open fun proxy(params: Map<String, String>): Array<Any> = arrayOf(404, "text/plain", ByteArrayInputStream(ByteArray(0)))

    @Throws(Exception::class)
    open fun action(action: String): String = "{}"

    fun danmakuUrl(id: String): String = danmakuUrl(siteKey.orEmpty(), id)
    fun proxyUrl(): String = proxyUrl(Collections.emptyMap())
    open fun proxyUrl(params: Map<String, String>): String = ""
    open fun proxyUrl(params: Map<String, String>, local: Boolean): String = proxyUrl(params)
    open fun dialog(options: JSONObject?): JSONObject = options ?: JSONObject()

    @Throws(Exception::class)
    open fun dialog(options: JSONObject?, callback: Dialog.Callback): JSONObject = dialog(options)

    fun closeDialog() = Unit
    open fun destroy() = Unit
    override fun close() {
        destroy()
        js.close()
        net?.close()
    }

    companion object {
        private val active = ConcurrentHashMap<String, Spider>()
        private val current = ThreadLocal<Spider>()

        @JvmStatic
        fun safeDns(): okhttp3.Dns = okhttp3.Dns.SYSTEM

        @JvmStatic
        fun getSpider(siteKey: String): Spider? {
            val provider = active[siteKey] ?: current.get()
            if (provider == null) {
                android.util.Log.w("MovieExtensionCompatibility", "Provider lookup used an unregistered site key: $siteKey")
            }
            return provider
        }

        @JvmStatic
        fun register(provider: Spider?) {
            if (provider == null) return
            provider.siteKey?.let { active[it] = provider }
            current.set(provider)
        }

        @JvmStatic
        fun unregister(provider: Spider?) {
            if (provider == null) return
            provider.siteKey?.let { active.remove(it, provider) }
            if (current.get() === provider) current.remove()
        }

        @JvmStatic
        fun currentContext(): Context? = current.get()?.context

        @JvmStatic
        fun danmakuUrl(siteKey: String, id: String): String =
            Uri.parse("spider://${Uri.encode(siteKey)}/${Uri.encode(id)}").toString()
    }
}

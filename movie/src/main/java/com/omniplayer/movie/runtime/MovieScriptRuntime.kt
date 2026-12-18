package com.omniplayer.movie.runtime

import com.quickjs.JSArray
import com.quickjs.JSContext
import com.quickjs.JSObject
import com.quickjs.JavaCallback
import com.quickjs.QuickJS
import com.omniplayer.movie.MovieHttpConnection
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import com.omniplayer.core.media.MediaHttpTimeouts
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Runs configured JavaScript providers and the common Drpy rule format. */
object MovieScriptRuntime {
    private const val MAX_SCRIPT_BYTES = 4 * 1024 * 1024
    private const val MAX_RESPONSE_BYTES = 8 * 1024 * 1024

    fun search(provider: MovieExtensionProvider, keyword: String, context: Context? = null): String = withSession(provider, context) { runtime ->
        runtime.runCatalog("search", keyword)
    }

    fun recommendations(provider: MovieExtensionProvider, context: Context? = null): String = withSession(provider, context) { runtime ->
        runtime.runCatalog("home", "")
    }

    fun detail(provider: MovieExtensionProvider, id: String, context: Context? = null): String = withSession(provider, context) { runtime ->
        runtime.runCatalog("detail", id)
    }

    fun player(provider: MovieExtensionProvider, flag: String, id: String, context: Context? = null): String = withSession(provider, context) { runtime ->
        runtime.runPlayer(flag, id)
    }

    private inline fun <T> withSession(provider: MovieExtensionProvider, context: Context?, block: (Session) -> T): T {
        val session = Session(provider, context)
        return try {
            block(session)
        } finally {
            session.close()
        }
    }

    private class Session(private val provider: MovieExtensionProvider, private val androidContext: Context?) {
        private val runtime = QuickJS.createRuntime()
        private val context = runtime.createContext()
        private val requestHeaders = linkedMapOf<String, String>().apply { putAll(provider.headers) }
        private val apiUrl = resolve(provider.configUrl, provider.api)
        private var currentUrl = apiUrl
        private var lastRequestError: String? = null

        init {
            installBridge()
            val extensionUrl = resolve(provider.configUrl, provider.extension)
            evaluateProviderScript(apiUrl)
            if (existsFunction("__tvDrpyInit")) {
                invoke("__tvDrpyInit", JSONArray().put(extensionUrl).toString())
            } else if (provider.extension.isNotBlank()) {
                evaluateProviderScript(extensionUrl)
            }
            evaluate(HELPERS, "omniplayer-tvbox-bridge.js")
            val rule = readRule()
            rule?.optJSONObject("headers")?.let { headers ->
                headers.keys().forEach { key -> headers.optString(key).takeIf(String::isNotBlank)?.let { requestHeaders[key] = it } }
            }
            val host = rule?.optString("host").orEmpty()
            context.set("HOST", host.ifBlank { URL(apiUrl).let { "${it.protocol}://${it.authority}" } })
            context.set("MY_HOST", context.get("HOST") as? String ?: "")
            context.set("MY_URL", apiUrl)
        }

        fun close() {
            runCatching { context.close() }
            runCatching { runtime.close() }
        }

        fun runCatalog(operation: String, value: String): String {
            val direct = when (operation) {
                "search" -> listOf("searchContent", "search")
                "home" -> listOf("homeVideoContent", "homeContent", "home")
                "detail" -> listOf("detailContent", "detail")
                else -> emptyList()
            }.firstOrNull { existsFunction(it) }
            if (direct != null) {
                val args = when (operation) {
                    "search" -> JSONArray().put(value).put(false).put("1")
                    "detail" -> JSONArray().put(JSONArray().put(value))
                    else -> JSONArray().put(false)
                }
                return invoke(direct, args.toString())
            }
            return when (operation) {
                "search" -> runRule("搜索", value)
                "home" -> runRule("推荐", value)
                "detail" -> runRule("二级", value)
                else -> "{}"
            }
        }

        fun runPlayer(flag: String, id: String): String {
            val direct = listOf("playerContent", "play", "player").firstOrNull(::existsFunction)
            if (direct != null) {
                return invoke(direct, JSONArray().put(flag).put(id).put(JSONArray()).toString())
            }
            val rule = readRule() ?: return JSONObject().put("url", id).toString()
            val lazy = rule.optString("lazy")
            if (lazy.isBlank()) return JSONObject().put("url", id).toString()
            if (lazy.startsWith("js:")) {
                context.set("input", id)
                context.set("MY_URL", id)
                context.set("MY_FLAG", flag)
                evaluate(lazy.removePrefix("js:").trim(), "tvbox-player-rule.js")
                val output = evaluateString("JSON.stringify(typeof result === 'undefined' ? input : result)", "tvbox-player-result.js")
                return if (output.startsWith('"')) JSONObject().put("url", JSONTokener(output).nextValue().toString()).toString()
                else output.ifBlank { JSONObject().put("url", id).toString() }
            }
            return JSONObject().put("url", id).toString()
        }

        fun invoke(method: String, argsJson: String): String {
            val safeMethod = JSONObject.quote(method)
            val safeArgs = JSONArray(argsJson).toString()
            lastRequestError = null
            val output = try { evaluateString("""
                (function(){
                  var f = globalThis[$safeMethod];
                  if (typeof f !== 'function') throw new Error('TVBox JS method unavailable: ' + $safeMethod);
                  var args = $safeArgs;
                  if ($safeMethod.toLowerCase().indexOf('search') >= 0) {
                    var keyword = String(args[0] == null ? '' : args[0]);
                    var page = Number(args[2] || 1) || 1;
                    globalThis.input = keyword;
                    globalThis.MY_KEY = keyword;
                    globalThis.pg = page;
                    globalThis.MY_PAGE = page;
                  }
                  var r = f.apply(globalThis, args);
                  if (r && typeof r.then === 'function') {
                    globalThis.__tvAsyncCall = {done:false, value:'', error:''};
                    r.then(function(value) {
                      globalThis.__tvAsyncCall = {done:true, value:(typeof value === 'string' ? value : JSON.stringify(value == null ? {} : value)), error:''};
                    }, function(error) {
                      globalThis.__tvAsyncCall = {done:true, value:'', error:String(error)};
                    });
                    return '__TVBOX_ASYNC_PENDING__';
                  }
                  return typeof r === 'string' ? r : JSON.stringify(r == null ? {} : r);
                })()
            """.trimIndent(), "omniplayer-tvbox-call.js") } catch (failure: Exception) {
                val cause = withRequestFailure(method, failure)
                throw IllegalStateException(
                    "TVBox JS provider " + provider.key + " method '" + method + "' failed at " + apiUrl + ": " + cause.message,
                    cause
                )
            }
            val resolved = try {
                if (output == ASYNC_RESULT_PENDING) awaitAsyncResult(method) else output
            } catch (failure: Exception) {
                val cause = withRequestFailure(method, failure)
                throw IllegalStateException(
                    "TVBox JS provider " + provider.key + " method '" + method + "' failed at " + apiUrl + ": " + cause.message,
                    cause
                )
            }
            if (resolved.isBlank() && lastRequestError != null) error("TVBox JS $method request failed: $lastRequestError")
            return resolved
        }

        private fun awaitAsyncResult(method: String): String {
            val deadlineNanos = System.nanoTime() + ASYNC_CALL_TIMEOUT_MS * 1_000_000L
            while (System.nanoTime() < deadlineNanos) {
                val state = runCatching {
                    JSONObject(evaluateString("JSON.stringify(globalThis.__tvAsyncCall || {})", "tvbox-async-result.js"))
                }.getOrNull()
                if (state?.optBoolean("done") == true) {
                    val failure = state.optString("error")
                    if (failure.isNotBlank()) error("TVBox JS $method failed: $failure")
                    return state.optString("value")
                }
                Thread.sleep(10)
            }
            error("TVBox JS $method timed out waiting for its async result")
        }

        private fun withRequestFailure(method: String, failure: Exception): Exception {
            val requestFailure = lastRequestError?.takeIf(String::isNotBlank) ?: return failure
            return IllegalStateException("TVBox JS $method failed after HTTP request error: $requestFailure", failure)
        }

        private fun runRule(fieldName: String, value: String): String {
            val rule = readRule() ?: error("TVBox JS did not define a rule object")
            val rawExpression = rule.opt(fieldName).takeUnless { it == JSONObject.NULL }
                ?: if (fieldName == "搜索") rule.opt("search") else ""
            val expression = rawExpression.toString()
            require(expression.isNotBlank()) { "TVBox JS rule has no $fieldName parser" }
            val target = when (fieldName) {
                "搜索" -> buildSearchUrl(rule, value)
                "推荐" -> resolve(apiUrl, rule.optString("homeUrl").ifBlank { rule.optString("home_url") })
                "二级" -> buildDetailUrl(rule, value)
                else -> ""
            }
            if (fieldName == "二级" && rawExpression is JSONObject) {
                return parseDetailObject(rule, rawExpression, target)
            }
            val html = fetch(target)
            context.set("input", target)
            context.set("MY_URL", target)
            context.set("MY_PAGE", 1)
            context.set("pg", 1)
            context.set("MY_KEY", value)
            context.set("MY_CATE", value)
            context.set("cateObj", JSObject(context).set("tid", value))
            context.set("VOD", JSObject(context))
            if (expression.trimStart().startsWith("js:")) {
                evaluate(expression.trimStart().removePrefix("js:").trim(), "tvbox-rule-$fieldName.js")
                val resultName = if (fieldName == "二级") "VOD" else "__tvResult"
                return evaluateString("JSON.stringify(typeof $resultName === 'undefined' || $resultName == null ? [] : $resultName)", "tvbox-result.js")
            }
            return parseSelectorRule(expression, html, target)
        }

        private fun parseDetailObject(rule: JSONObject, detailRule: JSONObject, target: String): String {
            val body = fetch(target)
            val item = JSONObject()
            item.put("vod_id", target)
            item.put("vod_name", selectorValue(body, detailRule.optString("title"), target))
            item.put("vod_pic", selectorValue(body, detailRule.optString("img"), target))
            item.put("vod_remarks", selectorValue(body, detailRule.optString("desc"), target))
            val tabsRule = detailRule.optString("tabs")
            val listsRule = detailRule.optString("lists")
            val tabs: List<String>
            val lists: List<List<String>>
            if (tabsRule.trimStart().startsWith("js:") || listsRule.trimStart().startsWith("js:")) {
                context.set("html", body)
                context.set("input", target)
                context.set("TABS", JSArray(context))
                context.set("LISTS", JSArray(context))
                if (tabsRule.trimStart().startsWith("js:")) evaluate(tabsRule.trimStart().removePrefix("js:").trim(), "tvbox-detail-tabs.js")
                if (listsRule.trimStart().startsWith("js:")) evaluate(listsRule.trimStart().removePrefix("js:").trim(), "tvbox-detail-lists.js")
                tabs = runCatching { JSONArray(evaluateString("JSON.stringify(TABS || [])", "tvbox-detail-tabs-result.js")).let { array -> (0 until array.length()).map { array.optString(it) } } }.getOrDefault(emptyList())
                lists = runCatching { JSONArray(evaluateString("JSON.stringify(LISTS || [])", "tvbox-detail-lists-result.js")).let { array ->
                    (0 until array.length()).map { index -> array.optJSONArray(index)?.let { line -> (0 until line.length()).map { line.optString(it) } }.orEmpty() }
                } }.getOrDefault(emptyList())
            } else {
                val listSelector = listsRule.substringAfter("&&", listsRule)
                val titleSelector = detailRule.optString("list_text").ifBlank { "a&&Text" }
                val urlSelector = detailRule.optString("list_url").ifBlank { "a&&href" }
                val line = Jsoup.parse(body, target).select(listSelector).mapNotNull { element ->
                    val title = selectorValue(element.outerHtml(), titleSelector, target)
                    val url = selectorValue(element.outerHtml(), urlSelector, target)
                    if (title.isBlank() || url.isBlank()) null else "$title\$${resolve(target, url)}"
                }
                tabs = listOf("播放")
                lists = listOf(line)
            }
            item.put("vod_play_from", tabs.ifEmpty { listOf("播放") }.joinToString("$$$"))
            item.put("vod_play_url", lists.joinToString("$$$") { it.joinToString("#") })
            return JSONObject().put("list", JSONArray().put(item)).toString()
        }

        private fun parseSelectorRule(expression: String, html: String, base: String): String {
            val parts = expression.split(';')
            val query = parts.first().substringAfter("&&", parts.first()).trim()
            val elements = Jsoup.parse(html, base).select(query)
            val result = JSONArray()
            elements.forEach { element ->
                val row = JSONObject()
                val values = parts.drop(1).map { selectorValue(element.outerHtml(), it, base) }
                val hasNameIdShape = parts.size >= 5
                if (hasNameIdShape) {
                    row.put("vod_name", values.getOrElse(0) { "" })
                    row.put("vod_pic", values.getOrElse(1) { "" })
                    row.put("vod_remarks", values.getOrElse(2) { "" })
                    row.put("vod_id", values.getOrElse(3) { "" })
                } else {
                    val links = element.select("a[href]")
                    row.put("vod_name", values.firstOrNull { it.isNotBlank() } ?: element.text())
                    row.put("vod_pic", element.selectFirst("img")?.let { attr(it, "src") }.orEmpty())
                    row.put("vod_remarks", "")
                    row.put("vod_id", links.firstOrNull()?.absUrl("href").orEmpty())
                }
                if (row.optString("vod_name").isNotBlank() && row.optString("vod_id").isNotBlank()) result.put(row)
            }
            return JSONObject().put("list", result).toString()
        }

        private fun selectorValue(html: String, selector: String, base: String): String {
            val query = selector.trim().removePrefix("js:")
            if (query.isBlank()) return ""
            val doc = Jsoup.parse(html, base)
            val fragments = query.split(';').filter(String::isNotBlank)
            if (fragments.size > 1) return fragments.joinToString("#") { selectorValue(html, it, base) }
            val token = fragments.first().substringAfter("&&", fragments.first()).trim()
            val split = token.split("&&", limit = 2)
            val element = doc.selectFirst(split.first()) ?: return ""
            return split.getOrNull(1)?.let { extract(element, it) } ?: element.text()
        }

        private fun buildSearchUrl(rule: JSONObject, keyword: String): String {
            val template = rule.optString("searchUrl").ifBlank { rule.optString("search_url") }
            require(template.isNotBlank()) { "TVBox JS rule has no searchUrl" }
            val urlTemplate = template.substringBefore(";post", template).substringBefore(";POST", template)
            val encoded = URLEncoder.encode(keyword, Charsets.UTF_8.name())
            val path = urlTemplate.replace("**", encoded).replace("{wd}", encoded).replace("fypage", "1")
            return resolve(apiUrl, path)
        }

        private fun buildDetailUrl(rule: JSONObject, id: String): String {
            val template = rule.optString("detailUrl").ifBlank { rule.optString("detail_url") }
            return if (template.isBlank()) resolve(apiUrl, id)
            else resolve(apiUrl, template.replace("fyid", id))
        }

        private fun readRule(): JSONObject? = runCatching {
            JSONObject(evaluateString("JSON.stringify(typeof rule === 'undefined' ? null : rule)", "tvbox-rule-info.js"))
        }.getOrNull()

        private fun existsFunction(name: String) = runCatching {
            context.executeBooleanScript("typeof globalThis[${JSONObject.quote(name)}] === 'function'", "tvbox-probe.js")
        }.getOrDefault(false)

        private fun evaluate(source: String, fileName: String) {
            val synchronous = source
                .replace(Regex("\\basync\\s+(?=(?:function\\b|[A-Za-z_$][\\w$]*\\s*\\(|\\())"), "")
                .replace(Regex("\\bawait\\s+(?=[\\w$({])"), "")
            try {
                context.executeScript(synchronous, fileName)
            } catch (error: Exception) {
                throw IllegalArgumentException("TVBox JavaScript failed in $fileName: ${error.message}", error)
            }
        }

    private data class ImportedModule(
        val url: String,
        val source: String,
        val imports: List<Pair<String, String>>,
        val bindings: List<String>
    )

        private fun evaluateProviderScript(address: String) {
            val source = fetch(address)
            val hasModuleImport = MODULE_IMPORT_STATEMENT.containsMatchIn(source)
            val hasModuleExport = MODULE_EXPORT.containsMatchIn(source)
            if (!hasModuleImport && !hasModuleExport) {
                evaluate(source, address)
                return
            }

            val modules = linkedMapOf<String, ImportedModule>()
            val order = mutableListOf<String>()
            fun collect(url: String) {
                if (url in modules) return
                val body = if (url == address) source else fetchModule(url)
                val imports = mutableListOf<Pair<String, String>>()
                val bindings = mutableListOf<String>()
                val strippedBody = MODULE_IMPORT_STATEMENT.replace(body) { match ->
                    val clause = match.groupValues[2].trim()
                    val specifier = decodeModuleSpecifier(match.groupValues[3])
                    val dependency = resolveModule(url, specifier)
                    imports += specifier to dependency
                    bindings += importBindings(clause, dependency)
                    match.groupValues[1]
                }
                modules[url] = ImportedModule(url, strippedBody, imports, bindings)
                imports.forEach { (_, dependency) -> collect(dependency) }
                order += url
            }
            collect(address)

            for (url in order) {
                val module = modules.getValue(url)
                val script = buildString {
                    appendLine("globalThis.__tvModules = globalThis.__tvModules || {};")
                    var body = module.source
                    val exports = mutableListOf<String>()
                    body = body.replace(EXPORT_DECLARATION) { match ->
                        val async = match.groupValues[1]
                        val declaration = match.groupValues[2]
                        val name = match.groupValues[3]
                        exports += name
                        listOf(async, declaration, name).filter(String::isNotBlank).joinToString(" ")
                    }
                    body = body.replace(EXPORT_DEFAULT, "__exports.default = ")
                    body = body.replace(EXPORT_LIST) { match ->
                        match.groupValues[1].split(',').mapNotNull { entry ->
                            val parts = entry.trim().split(Regex("\\s+as\\s+"))
                            parts.firstOrNull()?.takeIf(String::isNotBlank)?.let { local ->
                                val exported = parts.getOrElse(1) { local }
                                "__exports[${JSONObject.quote(exported)}] = $local;"
                            }
                        }.joinToString("\n")
                    }
                    appendLine("globalThis.__tvModules[${JSONObject.quote(url)}] = (function(){")
                    appendLine("var __exports = {};")
                    module.bindings.forEach(::appendLine)
                    appendLine(body)
                    exports.forEach { name -> appendLine("__exports[${JSONObject.quote(name)}] = $name;") }
                    appendLine("if (__exports.default && typeof __exports.default === 'object') Object.keys(__exports.default).forEach(function(k){ if (!(k in globalThis)) globalThis[k] = __exports.default[k]; });")
                    appendLine("Object.keys(__exports).forEach(function(k){ if (!(k in globalThis)) globalThis[k] = __exports[k]; });")
                    if (url == address) {
                        appendLine("['rule','searchContent','homeContent','homeVideoContent','detailContent','playerContent','search','home','detail','lazy'].forEach(function(k){ try { var value = eval(k); if (typeof value !== 'undefined') globalThis[k] = value; } catch(e) {} });")
                        appendLine("if (__exports.default && typeof __exports.default.DRPY === 'function' && typeof __exports.default.init === 'function') { globalThis.__tvDrpyInit = function(ext) { var result = __exports.default.init(ext); globalThis.rule = rule; return result; }; }")
                    }
                    appendLine("return __exports; })();")
                }
                evaluate(script, url)
            }
        }

        private fun importBindings(clause: String, dependency: String): String {
            val module = "(globalThis.__tvModules[${JSONObject.quote(dependency)}] || {})"
            if (clause.isBlank() || clause.matches(Regex("import\\s*['\"]?"))) return ""

            fun namedBindings(names: String): String = names.removePrefix("{").removeSuffix("}").split(',').mapNotNull { entry ->
                    val parts = entry.trim().split(Regex("\\s+as\\s+"))
                    parts.firstOrNull()?.takeIf(String::isNotBlank)?.let { imported ->
                        "var ${parts.getOrElse(1) { imported }} = $module[${JSONObject.quote(imported)}];"
                    }
                }.joinToString("\n")

            val clauses = clause.split(',', limit = 2)
            val defaultName = clauses.first().trim()
            val bindings = mutableListOf<String>()
            when {
                defaultName.startsWith("{") -> bindings += namedBindings(defaultName)
                defaultName.startsWith("*") -> bindings += "var ${defaultName.substringAfter("as").trim()} = $module;"
                defaultName.isNotBlank() -> bindings += "var $defaultName = $module.default;"
            }
            clauses.getOrNull(1)?.trim()?.takeIf { it.startsWith("{") }?.let { bindings += namedBindings(it) }
            return bindings.joinToString("\n")
        }

        private fun evaluateString(source: String, fileName: String): String =
            context.executeStringScript(source, fileName).orEmpty()

        private fun installBridge() {
            context.registerJavaMethod(JavaCallback { _, args ->
                val address = args.getString(0).orEmpty()
                val optionsJson = args.getString(1).orEmpty()
                runCatching { fetch(address, optionsJson) }
                    .onSuccess { lastRequestError = null }
                    .getOrElse { failure ->
                        lastRequestError = failure.message ?: failure.javaClass.simpleName
                        ""
                    }
            }, "__tvRequest")
            context.registerJavaMethod(JavaCallback { _, args ->
                val html = args.getString(0).orEmpty()
                val selector = args.getString(1).orEmpty()
                JSONArray().apply {
                    Jsoup.parse(html).select(selector.substringAfter("&&", selector)).forEach { put(it.outerHtml()) }
                }.toString()
            }, "__tvPdfa")
            context.registerJavaMethod(JavaCallback { _, args ->
                selectorValue(args.getString(0).orEmpty(), args.getString(1).orEmpty(), provider.api)
            }, "__tvPdfh")
            context.registerJavaMethod(JavaCallback { _, args ->
                val digest = java.security.MessageDigest.getInstance("MD5")
                    .digest(args.getString(0).orEmpty().toByteArray(Charsets.UTF_8))
                digest.joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
            }, "__tvMd5")
            context.executeVoidScript(HELPERS, "omniplayer-tvbox-bridge.js")
        }

        private fun fetch(address: String, optionsJson: String? = null): String {
            val absolute = try {
                resolve(URL(currentUrl).toExternalForm(), address)
            } catch (error: Exception) {
                throw IllegalArgumentException("Invalid TVBox JS request address '${address.substringBefore('?')}'", error)
            }
            val connection = try {
                MovieHttpConnection.open(absolute)
            } catch (error: Exception) {
                throw IllegalArgumentException("Invalid TVBox JS request URL '${absolute.substringBefore('?')}'", error)
            }
            val options = runCatching { JSONObject(optionsJson ?: "{}") }.getOrDefault(JSONObject())
            val method = options.optString("method").uppercase().ifBlank { "GET" }
            connection.requestMethod = method
            connection.connectTimeout = MediaHttpTimeouts.CONNECT_TIMEOUT_MS
            connection.readTimeout = MediaHttpTimeouts.READ_TIMEOUT_MS
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("User-Agent", "Mozilla/5.0 OmniPlayer TVBoxJS")
            requestHeaders.forEach(connection::setRequestProperty)
            options.optJSONObject("headers")?.let { headerObject ->
                headerObject.keys().forEach { key -> headerObject.optString(key).takeIf(String::isNotBlank)?.let { connection.setRequestProperty(key, it) } }
            }
            val body = options.opt("body")?.toString()?.takeIf(String::isNotBlank)
            if (body != null && method !in setOf("GET", "HEAD")) {
                connection.doOutput = true
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            currentUrl = absolute
            return try {
                val status = connection.responseCode
                require(status in 200..299) { "TVBox JS request failed: HTTP $status ($absolute)" }
                connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                    val output = StringBuilder()
                    val buffer = CharArray(8192)
                    while (output.length < MAX_RESPONSE_BYTES) {
                        val count = reader.read(buffer, 0, minOf(buffer.size, MAX_RESPONSE_BYTES - output.length))
                        if (count < 0) break
                        output.append(buffer, 0, count)
                    }
                    output.toString()
                }
            } finally {
                connection.disconnect()
            }
        }

        private fun resolveModule(base: String, specifier: String): String {
            if (!specifier.startsWith("assets://", ignoreCase = true)) return resolve(base, specifier)
            val assetPath = specifier.substringAfter("://").trimStart('/')
            require(assetPath.isNotBlank() && assetPath.split('/').none { it == ".." || it == "." }) {
                "Invalid TVBox bundled asset path"
            }
            return "assets://$assetPath"
        }

        private fun fetchModule(address: String): String {
            if (!address.startsWith("assets://", ignoreCase = true)) return fetch(address)
            val context = androidContext ?: error("TVBox bundled assets require an Android context")
            val path = address.substringAfter("://")
            val bytes = context.assets.open(path).use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= MAX_SCRIPT_BYTES) { "TVBox bundled JavaScript asset exceeds 4 MB" }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            return bytes.toString(Charsets.UTF_8)
        }

        private fun decodeModuleSpecifier(value: String): String = buildString {
            var index = 0
            while (index < value.length) {
                if (value[index] != '\\' || index + 1 >= value.length) {
                    append(value[index++])
                    continue
                }
                when (val escaped = value[index + 1]) {
                    'x' -> if (index + 3 < value.length) {
                        append(value.substring(index + 2, index + 4).toInt(16).toChar())
                        index += 4
                    } else {
                        append(escaped)
                        index += 2
                    }
                    'u' -> if (index + 5 < value.length) {
                        append(value.substring(index + 2, index + 6).toInt(16).toChar())
                        index += 6
                    } else {
                        append(escaped)
                        index += 2
                    }
                    else -> {
                        append(escaped)
                        index += 2
                    }
                }
            }
        }

        private fun fetch(address: String): String {
            val result = fetch(address, null)
            require(result.toByteArray(Charsets.UTF_8).size <= MAX_SCRIPT_BYTES || !address.endsWith(".js", true)) {
                "TVBox JavaScript file exceeds 4 MB"
            }
            return result
        }
    }

    private fun resolve(base: String, path: String): String {
        if (path.isBlank()) return base
        if (path.startsWith("http://", true) || path.startsWith("https://", true)) return path
        return URL(URL(base), path).toExternalForm()
    }

    private fun extract(element: Element, field: String): String {
        val key = field.trim()
        return when {
            key.equals("Text", true) -> element.text()
            key.equals("Html", true) -> element.html()
            key.equals("OwnText", true) -> element.ownText()
            key.equals("TextNodes", true) -> element.textNodes().joinToString("") { it.text() }
            key.startsWith("style:", true) -> element.attr("style").substringAfter(key.substringAfter(':') + ":", "").substringBefore(';').trim()
            key.startsWith("data-", true) || key in setOf("src", "href", "data-src", "title", "content", "value", "alt", "id") -> attr(element, key)
            else -> element.selectFirst(key)?.text() ?: element.attr(key)
        }
    }

    private fun attr(element: Element, key: String): String = when {
        key.equals("src", true) -> listOf("data-src", "data-original", "src").firstNotNullOfOrNull { element.absUrl(it).takeIf(String::isNotBlank) }
            ?: element.attr("src")
        key.equals("href", true) -> element.absUrl("href").ifBlank { element.attr("href") }
        else -> element.attr(key)
    }

    private val MODULE_EXPORT = Regex("\\bexport\\s*(?:default\\b|\\{|\\*|(?:async\\s+)?(?:function|class|const|let|var)\\b)")
    private val MODULE_IMPORT_STATEMENT = Regex("""(?s)(^|(?<=;)|(?<=\r)|(?<=\n))\s*import\s*(?:([^;]*?)\s*from\s*)?["']((?:\\.|[^"'\\])*)["']\s*;""")
    private val EXPORT_DECLARATION = Regex("\\bexport\\s+(async\\s+)?(function|class|const|let|var)\\s+([\\p{L}_$][\\w$]*)")
    private val EXPORT_DEFAULT = Regex("\\bexport\\s+default\\s*")
    private val EXPORT_LIST = Regex("\\bexport\\s*\\{([^}]+)\\}\\s*;?")
    private val ASYNC_RESULT_PENDING = "__TVBOX_ASYNC_PENDING__"
    private const val ASYNC_CALL_TIMEOUT_MS = 12_000L

    private val HELPERS = """
        var __tvResult = [];
        Array.prototype.append = function(value) { return this.push(value); };
        String.prototype.strip = function() { return this.trim(); };
        function request(url, options) { return __tvRequest(String(url), JSON.stringify(options || {})); }
        function req(url, options) { return request(url, options); }
        function pdfa(html, selector) { return JSON.parse(__tvPdfa(String(html), String(selector))); }
        function pdfh(html, selector) { return __tvPdfh(String(html), String(selector)); }
        function pd(html, selector) { return pdfh(html, selector); }
        function md5X(value) { return __tvMd5(String(value)); }
        function md5(value) { return md5X(value); }
        var jsp = {pdfa:pdfa, pdfh:pdfh, pd:pd};
        function setResult(value) { __tvResult = value || []; }
        function log(value) { console.log(String(value)); }
        var console = {log: function(value) { __tvLog(String(value)); }};
        function __tvLog(value) { return value; }
        var pg = 1, MY_PAGE = 1, MY_CATE = '', MY_KEY = '', MY_URL = '', HOST = '', input = '';
    """.trimIndent()
}

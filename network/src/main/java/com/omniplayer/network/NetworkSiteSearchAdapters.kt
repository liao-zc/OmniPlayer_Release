package com.omniplayer.network

import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.net.URLEncoder

/** Official public search endpoints used by the native catalog. No member or playback signatures are requested. */
internal object NetworkSiteSearchAdapters {
    private const val agent = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0 Mobile Safari/537.36"

    fun fetch(site: NetworkSite, query: String): List<NetworkVideo> = try {
        when (site.id) {
            "youku" -> youku(query)
            "iqiyi" -> iqiyi(query)
            "bilibili" -> bilibili(query)
            "tencent" -> tencent(query)
            "mango" -> mango(query)
            else -> emptyList()
        }
    } catch (error: Exception) {
        android.util.Log.w("NetworkSearch", "${site.id} search failed", error)
        emptyList()
    }

    internal fun parseYouku(json: JSONObject): List<NetworkVideo> {
        val items = json.optJSONArray("pageComponentList") ?: return emptyList()
        return buildList {
            for (index in 0 until items.length()) {
                val common = items.optJSONObject(index)?.optJSONObject("commonData") ?: continue
                val component = items.optJSONObject(index)
                val showId = common.optString("showId")
                val title = firstText(common.optJSONObject("titleDTO"), "displayName", "title", "text", "name")
                    .ifBlank { firstText(common, "title", "showName", "name") }
                if (title.isBlank() || showId.isBlank()) continue
                val poster = common.optJSONObject("posterDTO")?.optString("vThumbUrl").orEmpty()
                    .ifBlank { common.optString("sourceImg") }
                val episodes = youkuEpisodes(component)
                val detailUrl = https(common.optJSONObject("leftButtonDTO")?.optJSONObject("action")?.optString("value").orEmpty())
                    .ifBlank { episodes.firstOrNull()?.pageUrl ?: "https://v.youku.com/v_show/id_${showId}.html" }
                add(NetworkVideo("youku:$showId", clean(title), detailUrl, https(poster), common.optString("feature"), episodeCount = common.optInt("episodeTotal"), siteId = "youku", episodes = episodes))
            }
        }.distinctBy { it.url }
    }

    internal fun parseIqiyi(json: JSONObject): List<NetworkVideo> {
        val docs = json.optJSONObject("data")?.optJSONArray("docinfos") ?: return emptyList()
        return buildList {
            for (index in 0 until docs.length()) {
                val album = docs.optJSONObject(index)?.optJSONObject("albumDocInfo") ?: continue
                val id = album.optString("albumId")
                val title = album.optString("albumTitle")
                val target = https(album.optString("albumLink"))
                if (id.isBlank() || title.isBlank() || !target.startsWith("https://")) continue
                val episodeItems = album.optJSONArray("videoinfos")
                val episodes = buildList {
                    if (episodeItems != null) for (episodeIndex in 0 until episodeItems.length()) {
                        val item = episodeItems.optJSONObject(episodeIndex) ?: continue
                        val episodeUrl = https(item.optString("itemLink"))
                        if (episodeUrl.startsWith("https://")) {
                            val label = item.optString("itemTitle").ifBlank { item.optString("itemNumber") }
                            add(NetworkEpisode("iqiyi:$id:${item.optString("itemNumber").ifBlank { episodeIndex.toString() }}", label, episodeUrl))
                        }
                    }
                }
                add(NetworkVideo("iqiyi:$id", clean(title), target, https(album.optString("albumImg")), album.optString("description"), episodeCount = album.optInt("itemTotalNumber"), siteId = "iqiyi", episodes = episodes))
            }
        }.distinctBy { it.url }
    }

    internal fun parseBilibili(json: JSONObject): List<NetworkVideo> {
        val groups = json.optJSONObject("data")?.optJSONArray("result") ?: return emptyList()
        return buildList {
            for (groupIndex in 0 until groups.length()) {
                val group = groups.optJSONObject(groupIndex) ?: continue
                if (group.optString("result_type") !in setOf("video", "media_bangumi", "media_ft")) continue
                val items = group.optJSONArray("data") ?: continue
                for (index in 0 until items.length()) {
                    val item = items.optJSONObject(index) ?: continue
                    val title = clean(item.optString("title"))
                    val target = https(item.optString("arcurl").ifBlank { item.optString("url") })
                    if (title.isBlank() || !target.startsWith("https://")) continue
                    val id = item.optString("bvid").ifBlank { item.optString("season_id") }.ifBlank { target.substringAfterLast('/') }
                    val poster = item.optString("pic").let { if (it.startsWith("//")) "https:$it" else https(it) }
                    val episodes = episodeArray(item.optJSONArray("episodes"), "title", "url")
                    add(NetworkVideo("bilibili:$id", title, target, poster, item.optString("desc"), episodeCount = item.optInt("episodeCount", episodes.size), siteId = "bilibili", episodes = episodes))
                }
            }
        }.distinctBy { it.url }
    }

    internal fun parseTencent(json: JSONObject): List<NetworkVideo> {
        val itemList = json.optJSONObject("data")?.optJSONObject("normalList")?.optJSONArray("itemList") ?: return emptyList()
        return buildList {
            for (index in 0 until itemList.length()) {
                val info = itemList.optJSONObject(index)?.optJSONObject("videoInfo") ?: continue
                val subject = info.optJSONObject("subjectDoc")
                val title = clean(firstText(info, "title", "name").ifBlank { firstText(subject, "title", "name") })
                val id = firstText(info, "id", "vid", "videoId").ifBlank { itemList.optJSONObject(index)?.optJSONObject("doc")?.optString("id").orEmpty() }
                if (title.isBlank() || id.isBlank()) continue
                val target = firstText(info, "url", "link", "vUrl").let(::https)
                    .ifBlank { "https://v.qq.com/x/cover/$id.html" }
                val count = subject?.optInt("videoNum") ?: info.optInt("videoNum")
                val poster = https(firstText(info, "cover", "image", "pic").ifBlank { firstText(info.optJSONObject("coverDoc"), "imgUrl", "cover") })
                val episodeGroups = info.optJSONArray("episodeSites")
                val episodes = buildList {
                    if (episodeGroups != null) for (groupIndex in 0 until episodeGroups.length()) {
                        val list = episodeGroups.optJSONObject(groupIndex)?.optJSONArray("episodeInfoList") ?: continue
                        for (episodeIndex in 0 until list.length()) {
                            val episode = list.optJSONObject(episodeIndex) ?: continue
                            val episodeUrl = https(episode.optString("url"))
                            if (episodeUrl.startsWith("https://")) add(NetworkEpisode("tencent:${episode.optString("id")}", episode.optString("title"), episodeUrl))
                        }
                    }
                }.distinctBy { it.pageUrl }
                add(NetworkVideo("tencent:$id", title, target, poster, firstText(subject, "description", "desc"), episodeCount = count.coerceAtLeast(episodes.size), siteId = "tencent", episodes = episodes))
            }
        }.distinctBy { it.url }
    }

    internal fun parseMango(json: JSONObject): List<NetworkVideo> {
        val contents = json.optJSONObject("data")?.optJSONArray("contents") ?: return emptyList()
        val output = linkedMapOf<String, NetworkVideo>()
        for (index in 0 until contents.length()) {
            val block = contents.optJSONObject(index) ?: continue
            val items = block.optJSONArray("data") ?: block.optJSONArray("list") ?: JSONArray().put(block)
            for (itemIndex in 0 until items.length()) {
                val item = items.optJSONObject(itemIndex) ?: continue
                val title = clean(firstText(item, "title", "name", "videoName", "t1"))
                val target = https(firstText(item, "url", "href", "link", "pc", "playUrl"))
                if (title.isBlank() || !target.startsWith("https://")) continue
                val id = firstText(item, "vid", "id", "videoId", "cid").ifBlank { target.substringAfterLast('/') }
                output.putIfAbsent(target, NetworkVideo("${siteIdFor(target)}:$id", title, target, https(firstText(item, "img", "image", "cover", "pic")), firstText(item, "desc", "description"), episodeCount = item.optInt("videoCount", item.optInt("episodeCount")), siteId = siteIdFor(target)))
            }
        }
        return output.values.toList()
    }

    private fun youku(query: String): List<NetworkVideo> = parseYouku(
        getJson("https://search.youku.com/api/search?keyword=${enc(query)}", "https://so.youku.com/")
    )
    private fun iqiyi(query: String): List<NetworkVideo> = parseIqiyi(getJson("https://mesh.if.iqiyi.com/portal/lw/search/homePage?key=${enc(query)}"))
    private fun bilibili(query: String): List<NetworkVideo> = parseBilibili(getJson("https://api.bilibili.com/x/web-interface/search/all/v2?keyword=${enc(query)}", "https://www.bilibili.com/"))

    private fun tencent(query: String): List<NetworkVideo> {
        val body = JSONObject().put("version", "26022601").put("clientType", 1).put("filterValue", "")
            .put("uuid", java.util.UUID.randomUUID().toString()).put("retry", 0).put("pagenum", 0)
            .put("pagesize", 30).put("queryFrom", 0).put("query", query).put("isneedQc", true)
            .put("featureList", JSONArray().put("DEFAULT_FEFEATURE").put("PC_SHORT_VIDEOS_WATERFALL")
                .put("PC_WANT_EPISODE_V2").put("PC_WANT_EPISODE").put("RECOMMEND_AI_QUERY"))
        val connection = Jsoup.connect("https://pbaccess.video.qq.com/trpc.videosearch.mobile_search.MultiTerminalSearch/MbSearch?vversion_platform=2")
            .userAgent(agent).header("Referer", "https://v.qq.com/").header("Origin", "https://v.qq.com")
            .header("Content-Type", "application/json").ignoreContentType(true).timeout(20_000).method(org.jsoup.Connection.Method.POST)
            .requestBody(body.toString()).execute()
        return parseTencent(JSONObject(connection.body()))
    }

    private fun mango(query: String): List<NetworkVideo> {
        val url = "https://mobileso.bz.mgtv.com/pc/search/v1?q=${enc(query)}&pn=1&pc=10&uid=&corr=0"
        return parseMango(getJson(url, "https://so.mgtv.com/so?k=${enc(query)}"))
    }

    private fun getJson(url: String, referer: String = ""): JSONObject {
        val connection = Jsoup.connect(url).userAgent(agent).header("Accept-Language", "zh-CN,zh;q=0.9")
            .ignoreContentType(true).timeout(20_000)
        if (referer.isNotBlank()) connection.header("Referer", referer)
        return JSONObject(connection.execute().body())
    }

    private fun firstText(value: JSONObject?, vararg keys: String): String = value?.let { obj ->
        keys.asSequence().map { obj.optString(it).trim() }.firstOrNull { it.isNotBlank() && it != "null" }.orEmpty()
    }.orEmpty()

    private fun episodeArray(items: JSONArray?, titleKey: String, urlKey: String): List<NetworkEpisode> {
        if (items == null) return emptyList()
        return buildList {
            for (index in 0 until items.length()) {
                val item = items.optJSONObject(index) ?: continue
                val url = https(item.optString(urlKey))
                val title = item.optString(titleKey).ifBlank { item.optString("itemNumber") }
                if (url.startsWith("https://") && title.isNotBlank()) add(NetworkEpisode("episode:${url.substringBefore('?')}", title, url))
            }
        }.distinctBy { it.pageUrl }
    }

    private fun youkuEpisodes(component: JSONObject?): List<NetworkEpisode> {
        val map = component?.optJSONObject("componentMap") ?: return emptyList()
        val found = linkedMapOf<String, NetworkEpisode>()
        val componentKeys = map.keys()
        while (componentKeys.hasNext()) {
            val rows = map.optJSONObject(componentKeys.next())?.optJSONArray("data") ?: continue
            for (index in 0 until rows.length()) {
                val row = rows.optJSONObject(index) ?: continue
                val videoId = row.optString("videoId")
                val title = row.optString("title").ifBlank { row.optString("displayName") }
                if (videoId.isBlank() || title.isBlank()) continue
                val url = "https://v.youku.com/v_show/id_${videoId}.html"
                found.putIfAbsent(videoId, NetworkEpisode("youku:$videoId", title, url))
            }
        }
        return found.values.toList()
    }

    private fun https(value: String): String = when {
        value.startsWith("//") -> "https:$value"
        value.startsWith("http://", true) -> "https://${value.substringAfter("http://")}"
        value.startsWith("https://", true) -> value
        else -> ""
    }

    private fun clean(value: String): String = Jsoup.parse(value, "", Parser.htmlParser()).text().trim()
    private fun siteIdFor(url: String): String = when {
        url.contains("iqiyi.com", true) -> "iqiyi"
        url.contains("v.qq.com", true) -> "tencent"
        url.contains("youku.com", true) -> "youku"
        url.contains("bilibili.com", true) || url.contains("b23.tv", true) -> "bilibili"
        else -> "mango"
    }
    private fun enc(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")
}

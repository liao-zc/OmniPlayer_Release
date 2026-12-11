package com.omniplayer.movie

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** User-managed CMS and TVBox source endpoints. */
data class MovieSource(
    val id: String,
    val name: String,
    val url: String,
    val enabled: Boolean = true,
    val available: Boolean? = null,
    val checkMessage: String = ""
)

object MovieSources {
    val defaults = listOf(
        MovieSource("dxawi", "dxawi", "https://dxawi.github.io/0/0.json"),
        MovieSource("ft", "饭太硬", "http://www.饭太硬.net/tv"),
        MovieSource("feimao", "肥猫", "http://肥猫.net"),
        MovieSource("maoyu", "摸鱼儿", "http://我不是.摸鱼儿.top"),
        MovieSource("wangexiao", "王二小放牛娃", "http://tvbox.王二小放牛娃.top"),
        MovieSource("wangexiao-new", "王二小放牛娃新接口", "https://9280.kstore.vip/newwex.json"),
        MovieSource("hjm", "哈基米", "https://17264.kstore.space/哈基米.png"),
        MovieSource("dm", "动漫城", "https://www.yingm.cc/dm/dm.json"),
        MovieSource("jundie", "俊佬", "http://home.jundie.top:81/top98.json"),
        MovieSource("daozhang", "道长", "https://cdn.gitmirror.com/bb/xduo/libs/master/index.json"),
        MovieSource("nanfeng", "南风", "https://raw.githubusercontent.com/yoursmile66/TVBox/main/XC.json"),
        MovieSource("cainisi", "菜妮丝", "https://tv.菜妮丝.top"),
        MovieSource("hgyx", "HG", "https://api.hgyx.vip/hgyx.json"),
        MovieSource("xhz", "小盒子", "http://xhztv.top/xhz"),
        MovieSource("xhz-4k", "小盒子4K", "http://xhztv.top/4k.json"),
        MovieSource("xyq", "香雅情", "https://raw.githubusercontent.com/xyq254245/xyqonlinerule/main/XYQTVBox.json"),
        MovieSource("baohui", "宝盒VIP", "https://raw.githubusercontent.com/guot55/YGBH/main/vip2.json"),
        MovieSource("zhenxin", "真心", "https://www.252035.xyz/z/FongMi.json"),
        MovieSource("gaotian", "高天流云", "https://raw.githubusercontent.com/gaotianliuyun/gao/master/js.json"),
        MovieSource("fenxiang", "分享", "https://raw.githubusercontent.com/maoystv/6/main/000.json"),
        MovieSource("duanju", "短剧", "http://box.ufuzi.com/tv/qq/短剧频道/api.json"),
        MovieSource("dongli", "东篱线路", "https://raw.githubusercontent.com/chitue/dongliTV/main/api.json"),
        MovieSource("aowu", "嗷呜线路", "https://9763.kstore.vip/aowu.json"),
        MovieSource("l-lao", "L佬线路", "https://android.lushunming.qzz.io/json/index.json"),
        MovieSource("apple-cms", "苹果CMS资源站", "https://pastebin.com/raw/gtbKvnE1"),
        MovieSource("xkyk", "星光影库", "https://xkykmovie.com/api/tvbox/config"),
        MovieSource("yh", "游魂多仓", "https://www.iyouhun.com/tv/dc", true),
        MovieSource("yh-backup", "游魂多仓（备）", "https://www.iyouhun.com/tv/yh", true),
        MovieSource("xiaosa", "潇洒接口", "https://9877.kstore.space/AnotherDS/api.json", true),
        MovieSource("xhztv-dc", "小盒子多仓", "http://xhztv.top/dc/", true),
        MovieSource("xhztv-backup", "小盒子多仓（备）", "http://xhztv.top/DC.txt", true),
        MovieSource("shiguang", "拾光多仓", "http://xmbjm.fh4u.org/dc.txt", true)
    )

    fun load(context: Context): List<MovieSource> {
        val raw = context.getSharedPreferences(PREFS, 0).getString(KEY, null) ?: return defaults
        return runCatching {
            val rows = JSONArray(raw)
            (0 until rows.length()).map { i -> rows.getJSONObject(i).let { row ->
                MovieSource(
                    id = row.getString("id"),
                    name = row.getString("name"),
                    url = row.getString("url"),
                    enabled = row.optBoolean("enabled", true),
                    available = if (row.has("available") && !row.isNull("available")) row.optBoolean("available") else null,
                    checkMessage = row.optString("checkMessage")
                )
            } }
                .filter { it.id.isNotBlank() && it.name.isNotBlank() && isHttp(it.url) }
        }.getOrDefault(defaults)
    }

    fun save(context: Context, sources: List<MovieSource>) {
        require(sources.map { it.id }.distinct().size == sources.size) { "接口源 ID 重复" }
        val rows = JSONArray()
        sources.forEach { source ->
            require(source.name.isNotBlank() && isHttp(source.url)) { "接口源名称或 HTTP 地址无效" }
            rows.put(JSONObject().put("id", source.id).put("name", source.name).put("url", source.url).put("enabled", source.enabled)
                .put("available", source.available ?: JSONObject.NULL).put("checkMessage", source.checkMessage))
        }
        val prefs = context.getSharedPreferences(PREFS, 0)
        prefs.edit().putString(KEY, rows.toString()).apply()
        if (sources.none { it.id == prefs.getString(KEY_SELECTED, null) && it.enabled && it.available != false }) {
            prefs.edit().putString(KEY_SELECTED, sources.firstOrNull { it.enabled && it.available != false }?.id.orEmpty()).apply()
        }
    }

    fun selected(context: Context, sources: List<MovieSource> = load(context)): MovieSource? {
        val selectedId = context.getSharedPreferences(PREFS, 0).getString(KEY_SELECTED, null)
        return sources.firstOrNull { it.enabled && it.available != false && it.id == selectedId }
            ?: sources.firstOrNull { it.enabled && it.available == true }
            ?: sources.firstOrNull { it.enabled && it.available == null && it.id == "dongli" }
            ?: sources.firstOrNull { it.enabled && it.available == null }
    }

    fun select(context: Context, id: String) {
        require(load(context).any { it.enabled && it.available != false && it.id == id }) { "所选影视接口源不存在或已停用" }
        context.getSharedPreferences(PREFS, 0).edit().putString(KEY_SELECTED, id).apply()
    }

    private fun isHttp(url: String) = url.startsWith("http://", true) || url.startsWith("https://", true)
    private const val PREFS = "movie-player-settings"
    private const val KEY = "sources"
    private const val KEY_SELECTED = "selected-source"
}

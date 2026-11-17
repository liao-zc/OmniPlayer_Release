package com.omniplayer.network

import org.json.JSONObject
import com.omniplayer.network.model.NetworkEpisode
import org.jsoup.nodes.Document

/** Shared access-label parsing for provider search and episode payloads. */
internal object NetworkAccessMetadata {
    private val vipTerms = listOf("vip", "\u5927\u4f1a\u5458", "\u4f1a\u5458\u4e13\u4eab", "\u4f1a\u5458\u62a2\u5148", "\u4ed8\u8d39", "\u9700\u8981\u4f1a\u5458", "\u4ec5\u4f1a\u5458")
    private val freeTerms = listOf("\u514d\u8d39\u89c2\u770b", "\u65e0\u9700\u4f1a\u5458", "\u975e\u4f1a\u5458", "\u514d\u8d39\u8bd5\u770b")
    private val flagKeys = listOf(
        "payMark", "pay_mark", "vipMark", "vip_mark", "isVip", "is_vip", "vip", "needVip", "need_vip",
        "needPay", "need_pay", "isPay", "is_pay", "paid", "prePaid", "chargeType", "charge_type", "payType", "pay_type"
    )
    private val labelKeys = listOf("badge", "mark", "payText", "pay_text", "vipLabel", "vip_label", "subtitle", "long_title", "index_title")

    fun requiresVip(text: String): Boolean {
        val normalized = text.lowercase()
        if (vipTerms.any(normalized::contains)) return true
        if (freeTerms.any(normalized::contains)) return false
        return false
    }

    fun restrictionForHttpStatus(responseCode: Int): String = when (responseCode) {
        401, 403 -> "视频网站要求登录或站点授权，当前无法获取公开播放地址"
        451 -> "该内容受到视频网站版权或地区限制，当前无法公开播放"
        else -> ""
    }

    /** Recognizes explicit provider gates without treating a generic VIP badge as a denial. */
    fun restriction(document: Document): String {
        val gateText = document.select(
            "[role=dialog], [aria-modal=true], [class*=vip], [class*=pay], [class*=login], [class*=trial], [class*=restrict], [class*=copyright]"
        ).asSequence().map { element ->
            listOf(element.text(), element.attr("aria-label"), element.attr("title")).joinToString(" ")
        }.joinToString(" ").lowercase()
        val membershipGate = listOf(
            "登录后观看", "登录后继续", "请先登录", "需要登录", "登录即可观看", "会员专享",
            "vip专享", "vip会员观看", "开通会员观看", "开通vip观看", "付费观看", "会员抢先看"
        ).any(gateText::contains)
        if (membershipGate) return "该内容需要登录或会员权限，无法获取公开播放地址"
        val rightsGate = listOf(
            "版权原因无法播放", "因版权无法播放", "播放受限", "已限制播放", "内容不可在当前地区播放",
            "地区限制", "content unavailable in your region", "playback restricted"
        ).any(gateText::contains)
        if (rightsGate) return "该内容受到视频站点版权或地区限制，无法获取公开播放地址"
        if (hasExpiredYoukuCopyright(document)) return "优酷详情数据标记该视频版权授权已失效，当前无法读取公开剧集信息"
        val verificationPage = document.title().contains("verification page", ignoreCase = true) ||
            document.title().contains("验证页面") ||
            document.select(".cf-browser-verification, .cf-im-under-attack, #challenge-form, #sufei-captcha").isNotEmpty() ||
            document.text().contains("请点击下面按钮以继续访问")
        if (verificationPage) return "视频网站要求完成访问验证，应用不会自动提交或绕过验证，当前无法读取公开剧集信息"
        return ""
    }

    private fun hasExpiredYoukuCopyright(document: Document): Boolean {
        if (!document.location().contains("youku.com", ignoreCase = true)) return false
        return document.select("script").any { script ->
            script.data().ifBlank { script.html() }.contains("\"copyright_status\":\"expired\"", ignoreCase = true)
        }
    }

    fun requiresVip(value: JSONObject): Boolean {
        if (flagKeys.any { key -> value.has(key) && isPositiveAccessFlag(value.opt(key)) }) return true
        return labelKeys.any { key -> requiresVip(value.optString(key)) }
    }

    private fun isPositiveAccessFlag(value: Any?): Boolean = when (value) {
        is Boolean -> value
        is Number -> value.toDouble() > 0.0
        is String -> {
            val normalized = value.trim().lowercase()
            when {
                normalized.isBlank() || normalized in setOf("0", "false", "no", "free", "normal", "none", "null") -> false
                normalized in setOf("1", "true", "yes", "vip", "paid") -> true
                normalized.toDoubleOrNull() != null -> normalized.toDouble() > 0.0
                else -> requiresVip(normalized)
            }
        }
        else -> false
    }
}

/** The playback branch for episodes marked as VIP by the provider or title. */
internal object NetworkVipVideoProcessor {
    fun isVipVideo(episode: NetworkEpisode): Boolean =
        episode.vipRequired || NetworkAccessMetadata.requiresVip(episode.title)

    fun processVipVideo(): ResolvedMedia.Restricted =
        ResolvedMedia.Restricted(
            "\u8be5\u5267\u96c6\u9700\u8981\u89c6\u9891\u7f51\u7ad9\u4f1a\u5458\u6743\u9650\uff0c\u8bf7\u5728\u539f\u7ad9\u6309\u8981\u6c42\u767b\u5f55\u6216\u5f00\u901a\u4f1a\u5458\uff1b\u5e94\u7528\u4e0d\u4f1a\u7ed5\u8fc7\u4f1a\u5458\u6216 DRM \u9650\u5236\u3002"
        )

    fun classifyPublicAccessFailure(error: androidx.media3.common.PlaybackException): String {
        val responseCode = generateSequence(error.cause) { it.cause }
            .filterIsInstance<androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException>()
            .firstOrNull()?.responseCode
        if (responseCode in setOf(401, 402, 403)) {
            return "视频站点拒绝了公开播放请求（HTTP $responseCode），该内容可能需要登录、会员或站点授权。"
        }
        return when (error.errorCode) {
            androidx.media3.common.PlaybackException.ERROR_CODE_DRM_CONTENT_ERROR,
            androidx.media3.common.PlaybackException.ERROR_CODE_DRM_LICENSE_ACQUISITION_FAILED,
            androidx.media3.common.PlaybackException.ERROR_CODE_DRM_PROVISIONING_FAILED ->
                "视频站点要求 DRM 授权，当前无法通过公开媒体地址播放。"
            else -> ""
        }
    }
}

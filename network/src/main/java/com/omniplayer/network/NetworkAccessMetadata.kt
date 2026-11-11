package com.omniplayer.network

import org.json.JSONObject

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

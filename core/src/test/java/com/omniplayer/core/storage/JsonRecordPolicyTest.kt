package com.omniplayer.core.storage

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class JsonRecordPolicyTest {
    @Test fun upsertMovesMatchingIdentityToFrontAndHonorsLimit() {
        val old = JSONObject().put("id", "same").put("title", "old")
        val other = JSONObject().put("id", "other")
        val replacement = JSONObject().put("id", "same").put("title", "new")

        val result = JsonRecordPolicy.upsert(listOf(old, other), replacement, { it.getString("id") }, 2)

        assertEquals(listOf("new", null), result.map { it.optString("title").ifEmpty { null } })
    }

    @Test fun removeUsesFeatureProvidedIdentity() {
        val rows = listOf(JSONObject().put("url", "one"), JSONObject().put("url", "two"))

        val result = JsonRecordPolicy.remove(rows, "one") { it.getString("url") }

        assertEquals(listOf("two"), result.map { it.getString("url") })
    }
}

package com.cloudnest.app.data

import org.json.JSONObject

internal fun readWebShareAccess(list: JSONObject, token: String, verified: String, previous: WebShareAccess?): WebShareAccess {
    val owner = previous?.owner?.takeIf(String::isNotEmpty)
        ?: list.shareIdentifier("uk", "share_uk")
    val shareId = previous?.shareId?.takeIf(String::isNotEmpty)
        ?: list.shareIdentifier("share_id", "shareid", "shareId")
    return WebShareAccess(owner, shareId, token, verified)
}

private fun JSONObject.shareIdentifier(vararg fields: String): String = fields.asSequence().map(::optString)
    .firstOrNull { it.toULongOrNull()?.let { id -> id > 0u } == true }.orEmpty()

internal fun webShareListLocation(dir: String): Array<Pair<String, String>> =
    if (dir == "/") arrayOf("root" to "1") else arrayOf("root" to "0", "dir" to dir)

internal fun shareTransferTaskId(response: JSONObject): String? =
    sequenceOf("task_id", "taskid").mapNotNull { field ->
        response.optString(field).takeIf { id -> id.toULongOrNull()?.let { it > 0u } == true }
    }.firstOrNull()

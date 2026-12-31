package com.cloudnest.app.data

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BaiduDownloadTest {
    @Test
    fun selectsAnUnencryptedBaiduLinkAndUpgradesItToHttps() {
        val result = JSONObject("""{"urls":[
            {"url":"https://pcs.baidu.com.example.com/file","encrypt":0},
            {"url":"https://pcs.baidu.com:8443/file","encrypt":0},
            {"url":"https://nb.cache.baidupcs.com/file","encrypt":0},
            {"url":"https://pcs.baidu.com/encrypted","encrypt":1},
            {"url":"http://d.pcs.baidu.com/download?sign=a%2Bb","encrypt":0}
        ]}""")
        assertEquals("https://d.pcs.baidu.com/download?sign=a%2Bb", locatedDownloadUrls(result).single().toString())
    }

    @Test
    fun retainsDistinctTrustedAlternativesInServerOrder() {
        val reply = JSONObject("""{"urls":[
            {"url":"https://a.pcs.baidu.com/file","encrypt":0},
            {"url":"http://a.pcs.baidu.com/file","encrypt":0},
            {"url":"https://pcs.baidu.com.example.org/file","encrypt":0},
            {"url":"https://b.baidupcs.com/file","encrypt":0}
        ]}""")
        assertEquals(listOf("a.pcs.baidu.com", "b.baidupcs.com"), locatedDownloadUrls(reply).map { it.host })
    }

    @Test
    fun unavailableDirectLinksLeaveTheLegacySourceAvailable() {
        assertTrue(locatedDownloadUrls(JSONObject("""{"urls":[{"url":"https://pcs.baidu.com/encrypted","encrypt":1}]}""")).isEmpty())
        assertTrue(locatedDownloadUrls(JSONObject()).isEmpty())
    }

    @Test
    fun exportedLinksExcludeAccountCredentials() {
        assertTrue("https://d.pcs.baidu.com/file?sign=download-signature".toHttpUrl().canExport())
        assertFalse("https://d.pcs.baidu.com/file?ACCESS_TOKEN=credential".toHttpUrl().canExport())
        assertFalse("https://d.pcs.baidu.com/file?BDUSS=credential".toHttpUrl().canExport())
    }
}

package com.cloudnest.app.data

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BaiduThumbnailTest {
    @Test
    fun acceptsLegacyBaiduThumbnailUrlsAndPreservesSignatures() {
        val video = DriveFile.from(JSONObject("""{"path":"/clip.mp4","thumbs":{
            "url2":"https://thumbnail0.baidupcs.com.example.org/thumb",
            "url1":"http://thumbnail0.baidupcs.com/thumb?sign=a%2Bb"
        }}"""))
        val photo = DriveFile.from(JSONObject("""{"path":"/image.jpg","thumb":"//pcsdata.baidu.com/preview"}"""))
        assertEquals("https://thumbnail0.baidupcs.com/thumb?sign=a%2Bb", video.thumbnail)
        assertEquals("https://pcsdata.baidu.com/preview", photo.thumbnail)
        assertNull(baiduThumbnailUrl("https://thumbnail0.baidupcs.com:8443/thumb"))
    }

    @Test
    fun keepsUsableAlternativesWhenThePreferredThumbnailFails() {
        val video = JSONObject("""{"thumbs":{
            "url2":"https://thumbnail0.baidupcs.com/expired",
            "url1":"http://thumbnail1.baidupcs.com/available",
            "url3":"https://thumbnail1.baidupcs.com/available"
        },"thumb":"//pcsdata.baidu.com/small"}""")
        val file = DriveFile.from(video)
        assertEquals("https://thumbnail0.baidupcs.com/expired", file.thumbnail)
        assertEquals(listOf("https://thumbnail1.baidupcs.com/available", "https://pcsdata.baidu.com/small"),
            file.alternateThumbnails)
    }

    @Test
    fun sendsCookieToPcsAndKeepsItOffTheThumbnailCdnAfterRedirect() {
        val requests = mutableListOf<Request>()
        val cookie = "BDUSS=test-session"
        val client = OkHttpClient().baiduMediaClient(DriveSession("test", cookie = cookie), thumbnail = true)
            .newBuilder().addInterceptor { chain ->
                val request = chain.request()
                requests += request
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("Test")
                    .body(ByteArray(0).toResponseBody()).apply {
                        if (request.url.host == "pcsdata.baidu.com") {
                            code(302).header("Location", "https://thumbnail0.baidupcs.com/preview")
                        } else code(200)
                    }.build()
            }.build()

        client.newCall(Request.Builder().url("https://pcsdata.baidu.com/preview").build()).execute().use {
            assertEquals(200, it.code)
        }
        assertEquals(listOf("pcsdata.baidu.com", "thumbnail0.baidupcs.com"), requests.map { it.url.host })
        assertEquals(listOf(cookie, null), requests.map { it.header("Cookie") })
        assertEquals(listOf("https://pan.baidu.com/", "https://pan.baidu.com/"), requests.map { it.header("Referer") })
    }

    @Test
    fun keepsTheShareVerificationCookieOnTheShareHost() {
        val requests = mutableListOf<Request>()
        val accountCookie = "BDUSS=test-session"
        val sharePage = "https://pan.baidu.com/s/1preview"
        val client = OkHttpClient().baiduMediaClient(DriveSession("test", cookie = accountCookie), thumbnail = true,
            referer = sharePage, verifiedShareCookie = "verified")
            .newBuilder().addInterceptor { chain ->
                val request = chain.request()
                requests += request
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("Test")
                    .body(ByteArray(0).toResponseBody()).apply {
                        when (request.url.host) {
                            "pan.baidu.com" -> code(302).header("Location", "https://pcsdata.baidu.com/signed-preview")
                            "pcsdata.baidu.com" -> code(302).header("Location", "https://thumbnail0.baidupcs.com/preview")
                            else -> code(200)
                        }
                    }.build()
            }.build()

        client.newCall(Request.Builder().url("https://pan.baidu.com/share/preview").build()).execute().use {
            assertEquals(200, it.code)
        }
        assertEquals(listOf("pan.baidu.com", "pcsdata.baidu.com", "thumbnail0.baidupcs.com"), requests.map { it.url.host })
        assertEquals(listOf("$accountCookie; BDCLND=verified", accountCookie, null), requests.map { it.header("Cookie") })
        assertEquals(List(3) { sharePage }, requests.map { it.header("Referer") })
    }
}

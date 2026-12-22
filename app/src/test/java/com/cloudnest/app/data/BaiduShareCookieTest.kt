package com.cloudnest.app.data

import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BaiduShareCookieTest {
    private val verifyUrl = "https://pan.baidu.com/share/verify".toHttpUrl()

    @Test
    fun usesCookieVerbatimWhenBaiduSuppliesOne() {
        val cookie = requireNotNull(Cookie.parse(verifyUrl, "BDCLND=A%2BB%3D; Path=/share; Secure"))
        assertEquals("A%2BB%3D", verifiedShareCookie(listOf(cookie), "other"))
    }

    @Test
    fun encodesRawVerificationTokenWhenCookieIsAbsentOrExpired() {
        val expired = requireNotNull(Cookie.parse(verifyUrl, "BDCLND=old; Path=/; Max-Age=0; Secure"))
        assertEquals("A%2B%2FB%3D", verifiedShareCookie(listOf(expired), "A+/B="))
        assertNull(verifiedShareCookie(emptyList(), ""))
    }

    @Test
    fun rootRequestsOmitDirectoryAndSubfoldersKeepTheServerPath() {
        assertEquals(mapOf("root" to "1"), webShareListLocation("/").toMap())
        assertEquals(mapOf("root" to "0", "dir" to "/分享/子目录"), webShareListLocation("/分享/子目录").toMap())
    }

    @Test
    fun keepsExactShareIdentifiersFromTheListWhenEnteringASubfolder() {
        val list = JSONObject("""{"uk":"21474836480","share_id":9007199254740993,"list":[]}""")
        val expected = WebShareAccess("21474836480", "9007199254740993", "exampleToken", "verified")
        assertEquals(expected, readWebShareAccess(list, "exampleToken", "verified", null))
        assertEquals(expected, readWebShareAccess(JSONObject("""{"list":[]}"""), "exampleToken", "verified", expected))
    }
}

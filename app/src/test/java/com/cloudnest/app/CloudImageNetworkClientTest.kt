package com.cloudnest.app

import coil3.Extras
import coil3.network.NetworkRequest
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CloudImageNetworkClientTest {
    @Test
    fun accountClientIsUsedOnlyForItsThumbnailRequest() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val url = server.url("/image").toString()
            val accountClient = OkHttpClient.Builder().addInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().header("X-Test-Account", "account-client").build())
            }.build()
            val client = CloudImageNetworkClient(OkHttpClient())
            val extras = Extras.Builder().apply { this[ThumbnailHttpClient] = accountClient }.build()

            server.enqueue(MockResponse())
            client.executeRequest(NetworkRequest(url = url, extras = extras)) { assertEquals(200, it.code) }
            assertEquals("account-client", server.takeRequest().headers["X-Test-Account"])

            server.enqueue(MockResponse())
            client.executeRequest(NetworkRequest(url = url)) { assertEquals(200, it.code) }
            assertNull(server.takeRequest().headers["X-Test-Account"])
        }
    }
}

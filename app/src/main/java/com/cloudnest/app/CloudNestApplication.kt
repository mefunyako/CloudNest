package com.cloudnest.app

import android.app.Application
import android.content.Context
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.lifecycleScope
import coil3.Extras
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.NetworkClient
import coil3.network.NetworkFetcher
import coil3.network.NetworkRequest
import coil3.network.NetworkResponse
import coil3.network.okhttp.asNetworkClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File

internal val ThumbnailHttpClient = Extras.Key<OkHttpClient?>(default = null)

internal class CloudImageNetworkClient(defaultClient: OkHttpClient) : NetworkClient {
    private val fallback = defaultClient.asNetworkClient()

    override suspend fun <T> executeRequest(
        request: NetworkRequest,
        block: suspend (NetworkResponse) -> T,
    ): T {
        val client = request.extras[ThumbnailHttpClient]?.asNetworkClient() ?: fallback
        return client.executeRequest(request, block)
    }
}

@OptIn(coil3.annotation.ExperimentalCoilApi::class)
class CloudNestApplication : Application(), SingletonImageLoader.Factory, DefaultLifecycleObserver {
    private val images = lazy {
        ImageLoader.Builder(this).diskCache(null).components {
            add(NetworkFetcher.Factory(networkClient = { CloudImageNetworkClient(OkHttpClient()) }))
        }.build()
    }

    override fun newImageLoader(context: Context): ImageLoader = images.value

    override fun onCreate() {
        super<Application>.onCreate()
        if (getProcessName() != packageName) return
        val process = ProcessLifecycleOwner.get()
        process.lifecycle.addObserver(this)
        process.lifecycleScope.launch(Dispatchers.IO) {
            // Older releases used Coil's shared disk cache for avatars and thumbnails.
            File(cacheDir, "image_cache").deleteRecursively()
        }
    }

    override fun onStop(owner: LifecycleOwner) {
        if (images.isInitialized()) images.value.memoryCache?.clear()
    }
}

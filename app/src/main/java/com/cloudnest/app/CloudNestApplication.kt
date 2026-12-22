package com.cloudnest.app

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.lifecycleScope
import coil.ImageLoader
import coil.ImageLoaderFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.OkHttpClient
import java.io.File

class CloudNestApplication : Application(), ImageLoaderFactory, DefaultLifecycleObserver {
    private val images = lazy {
        val defaultClient = OkHttpClient()
        ImageLoader.Builder(this).diskCache(null).callFactory(Call.Factory { request ->
            (request.tag(OkHttpClient::class.java) ?: defaultClient).newCall(request)
        }).build()
    }

    override fun newImageLoader(): ImageLoader = images.value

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

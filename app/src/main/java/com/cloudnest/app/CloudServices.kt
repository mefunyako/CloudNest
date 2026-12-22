package com.cloudnest.app

import android.content.Context
import com.cloudnest.app.data.BaiduApi
import com.cloudnest.app.data.SessionStore
import com.cloudnest.app.player.PlaybackPreferences
import com.cloudnest.app.transfer.Transfers

internal class CloudServices(context: Context) {
    val store = SessionStore(context)
    val api = BaiduApi(store)
    val transfers by lazy { Transfers(context) }
    val playback by lazy { PlaybackPreferences(context) }

    companion object {
        @Volatile private var instance: CloudServices? = null

        fun get(context: Context): CloudServices = instance ?: synchronized(this) {
            instance ?: CloudServices(context.applicationContext).also { instance = it }
        }
    }
}

package com.tubo.android

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import com.tubo.android.data.Settings
import com.tubo.android.net.Http
import com.tubo.android.net.NewPipeDownloader
import org.schabi.newpipe.extractor.NewPipe

class TuboApp : Application(), SingletonImageLoader.Factory {

    override fun onCreate() {
        super.onCreate()
        CrashReporter.install(this)
        Settings.init(this)
        com.tubo.android.data.SearchHistory.init(this)
        com.tubo.android.data.Library.init(this)
        com.tubo.android.cast.CastController.init(this)
        com.tubo.android.data.Discover.init(this)
        com.tubo.android.data.PremiereReminders.init(this)
        com.tubo.android.data.Updater.schedule(this)
        NewPipe.init(
            NewPipeDownloader(Http.client),
            Settings.localization(),
            Settings.country(),
        )
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { Http.client })) }
            .crossfade(true)
            .build()
}

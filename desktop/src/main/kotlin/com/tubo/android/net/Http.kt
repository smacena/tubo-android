package com.tubo.android.net

import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

object Http {
    /** Mesmo tipo de navegador que o NewPipe usa: o YouTube trata como um Firefox de desktop. */
    const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:153.0) Gecko/20100101 Firefox/153.0"

    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }
}

package com.seven.sins

import android.app.Application
import androidx.compose.ui.ComposeUiFlags
import androidx.compose.ui.ExperimentalComposeUiApi
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.VideoFrameDecoder

class SevensinsApp : Application(), ImageLoaderFactory {
    @OptIn(ExperimentalComposeUiApi::class)
    override fun onCreate() {
        ComposeUiFlags.isInitialFocusOnFocusableAvailable = false
        ComposeUiFlags.isFocusRestorationEnabled = false
        super.onCreate()
    }

    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .components {
                add(VideoFrameDecoder.Factory())
            }
            .crossfade(true)
            .build()
    }
}

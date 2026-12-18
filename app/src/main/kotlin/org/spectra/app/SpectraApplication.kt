package org.spectra.app

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import org.spectra.app.core.SpectraErrors
import org.spectra.app.core.SpectraFetcher
import org.spectra.app.core.SpectraKeyer
import org.spectra.app.service.NodeStarter
import org.spectra.app.ui.theme.Appearance

class SpectraApplication : Application(), SingletonImageLoader.Factory {
    override fun onCreate() {
        super.onCreate()
        SpectraErrors.attach(this)
        Appearance.load(this)
        NodeStarter.start(this)
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components {
                add(SpectraKeyer())
                add(SpectraFetcher.Factory())
            }
            .build()
}

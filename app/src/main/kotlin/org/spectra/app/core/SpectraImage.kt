package org.spectra.app.core

import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.key.Keyer
import coil3.request.Options
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.Buffer
import okio.FileSystem

data class SpectraRef(val kind: String, val persona: String, val hash: String)

class SpectraFetcher(private val ref: SpectraRef) : Fetcher {
    override suspend fun fetch(): FetchResult? {
        val bytes = withContext(DecodeDispatcher.io) {
            Node.blob(ref.kind, ref.persona, ref.hash)
        } ?: return null
        return SourceFetchResult(
            source = ImageSource(source = Buffer().write(bytes), fileSystem = FileSystem.SYSTEM),
            mimeType = null,
            dataSource = DataSource.NETWORK,
        )
    }

    class Factory : Fetcher.Factory<SpectraRef> {
        override fun create(data: SpectraRef, options: Options, imageLoader: ImageLoader): Fetcher =
            SpectraFetcher(data)
    }
}

object DecodeDispatcher {
    val io = Dispatchers.IO.limitedParallelism(4)
}

class SpectraKeyer : Keyer<SpectraRef> {
    override fun key(data: SpectraRef, options: Options): String =
        "spectra:${data.kind}:${data.persona}:${data.hash}"
}

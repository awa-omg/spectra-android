package org.spectra.app.core

object SpectraCore {
    init {
        System.loadLibrary("spectra_android")
    }

    external fun start(dataDir: String, samAddress: String): String

    external fun invoke(op: String, args: String): String

    external fun importImage(name: String, tags: String, board: String, data: ByteArray): String

    external fun blob(kind: String, persona: String, hash: String): ByteArray?
}

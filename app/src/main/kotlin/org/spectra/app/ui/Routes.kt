package org.spectra.app.ui

object Routes {
    const val DISCOVER = "discover"
    const val LIBRARY = "library"
    const val NETWORK = "network"
    const val SETTINGS = "settings"
    const val UPLOAD = "upload?board={board}"
    const val PIN = "pin/{persona}/{hash}"
    const val IMAGE = "image/{hash}"
    const val BOARD = "board/{id}"

    val tabs = setOf(DISCOVER, LIBRARY, NETWORK, SETTINGS)

    fun upload(board: String = "") = "upload?board=$board"

    fun pin(persona: String, hash: String) = "pin/$persona/$hash"

    fun image(hash: String) = "image/$hash"

    fun board(id: String) = "board/$id"
}

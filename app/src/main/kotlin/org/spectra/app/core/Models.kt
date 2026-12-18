package org.spectra.app.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
class Empty

@Serializable
data class Status(
    val started: Boolean = false,
    val error: String = "",
    val locked: Boolean = false,
    @SerialName("protected") val protectedKeys: Boolean = false,
    val setupDone: Boolean = false,
    val link: String = "",
    val problem: String = "",
    val samAddress: String = "",
    val myAddress: String? = null,
    val livePeers: Int = 0,
    val pins: Int = 0,
    val library: Int = 0,
    val boards: Int = 0,
)

@Serializable
data class Settings(
    val samAddress: String = "",
    val samPinned: Boolean = false,
    val httpProxy: String = "",
    val tunnelHops: Int = 3,
    val announceMe: Boolean = false,
    val displayName: String = "",
    val stripMetadata: Boolean = true,
    val timestampPrecision: String = "hour",
    val shareNsfwList: Boolean = false,
    val discoverAuto: Boolean = true,
    val nsfwMode: String = "blur",
    val nsfwTags: String = "",
    val i2pName: String = "",
    @SerialName("protected") val protectedKeys: Boolean = false,
    val setupDone: Boolean = false,
)

@Serializable
data class Reason(
    val kind: String = "none",
    val tags: List<String> = emptyList(),
    val tag: String = "",
    val via: String = "",
)

@Serializable
data class Card(
    val persona: String,
    val author: String = "",
    val hash: String,
    val preview: String = "",
    val placeholder: String = "",
    val title: String = "",
    val tags: List<String> = emptyList(),
    val board: String = "",
    val width: Int = 0,
    val height: Int = 0,
    val firstSeen: Long = 0,
    val saved: Boolean = false,
    val nsfw: Boolean = false,
    val reason: Reason = Reason(),
    val suggestion: Boolean = false,
)

@Serializable
data class Taste(
    val top: List<String> = emptyList(),
    val related: List<String> = emptyList(),
    val leftOut: Int = 0,
)

@Serializable
data class FeedPage(
    val items: List<Card> = emptyList(),
    val more: Boolean = false,
    val seed: Long = 0,
    val page: Int = 0,
    val hidden: Int = 0,
    val matching: Int = 0,
    val total: Int = 0,
    val follows: Int = 0,
    val taste: Taste? = null,
)

@Serializable
data class Image(
    val hash: String,
    val preview: String = "",
    val mime: String = "",
    val width: Int = 0,
    val height: Int = 0,
    val size: Long = 0,
    val title: String = "",
    val note: String = "",
    val originalName: String = "",
    val addedAt: Long = 0,
    val stripped: Boolean = false,
    val placeholder: String = "",
    val share: String = "private",
    val tags: List<String> = emptyList(),
    val source: String? = null,
    val nsfw: Boolean = false,
)

@Serializable
data class Board(
    val id: String,
    val title: String = "",
    val description: String = "",
    val itemCount: Int = 0,
    val share: String = "private",
    val covers: List<String> = emptyList(),
    val createdAt: Long = 0,
)

@Serializable
data class BoardRef(
    val id: String,
    val title: String = "",
    val pinned: Boolean = false,
)

@Serializable
data class PinDetail(
    val card: Card,
    val size: Long = 0,
    val addr: String = "",
    val fingerprint: String = "",
    val followed: Boolean = false,
    val trust: String = "stranger",
    val boards: List<Board> = emptyList(),
)

@Serializable
data class SaveResult(
    val saved: Boolean = false,
    val pending: Boolean = false,
    val hash: String = "",
    val error: String = "",
)

@Serializable
data class LibraryPage(
    val images: List<Image> = emptyList(),
    val more: Boolean = false,
    val total: Long = 0,
)

@Serializable
data class ImageDetail(
    val image: Image,
    val boards: List<BoardRef> = emptyList(),
)

@Serializable
data class BoardList(
    val boards: List<Board> = emptyList(),
)

@Serializable
data class BoardPage(
    val board: Board,
    val images: List<Image> = emptyList(),
)

@Serializable
data class CreatedId(
    val id: String = "",
)

@Serializable
data class Merged(
    val moved: Int = 0,
)

@Serializable
data class Peer(
    val persona: String,
    val label: String = "",
    val nickname: String = "",
    val fingerprint: String = "",
    val addr: String = "",
    val trust: String = "known",
    val source: String = "",
    val lastSeen: Long? = null,
    val online: Boolean = false,
    val error: String = "",
    val theirName: String = "",
    val followed: Boolean = false,
)

@Serializable
data class FailedNode(
    val label: String = "",
    val error: String = "",
)

@Serializable
data class Discovery(
    val running: Boolean = false,
    val phase: String = "",
    val asked: Int = 0,
    val answered: Int = 0,
    @SerialName("new") val found: Int = 0,
    val startedAt: Long = 0,
    val finishedAt: Long = 0,
    val nextAt: Long = 0,
    val reseed: String = "",
    val failed: List<FailedNode> = emptyList(),
)

@Serializable
data class PeersPage(
    val peers: List<Peer> = emptyList(),
    val myAddress: String? = null,
    val reachable: Boolean = false,
    val discovery: Discovery = Discovery(),
)

@Serializable
data class PeerAdded(
    val persona: String = "",
    val label: String = "",
)

@Serializable
data class Download(
    val hash: String = "",
    val title: String = "",
    val peer: String = "",
    val state: String = "",
    val error: String = "",
    val done: Long = 0,
    val total: Long = 0,
)

@Serializable
data class DownloadList(
    val items: List<Download> = emptyList(),
    val active: Boolean = false,
)

@Serializable
data class ImportResult(
    val hash: String = "",
    val added: Boolean = false,
)

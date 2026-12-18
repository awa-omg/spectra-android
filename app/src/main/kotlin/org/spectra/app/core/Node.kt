package org.spectra.app.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.serializer

class SpectraException(message: String) : Exception(message)

fun args(vararg pairs: Pair<String, Any?>): JsonObject =
    JsonObject(pairs.associate { (key, value) -> key to value.toJsonElement() })

private fun Any?.toJsonElement(): JsonElement = when (this) {
    null -> JsonNull
    is JsonElement -> this
    is Boolean -> JsonPrimitive(this)
    is Number -> JsonPrimitive(this)
    is String -> JsonPrimitive(this)
    is Iterable<*> -> JsonArray(map { it.toJsonElement() })
    else -> JsonPrimitive(toString())
}

object Node {
    @PublishedApi
    internal val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        explicitNulls = false
    }

    @PublishedApi
    internal fun unwrap(raw: String): JsonElement {
        val root = json.parseToJsonElement(raw).jsonObject
        if (root["ok"]?.jsonPrimitive?.booleanOrNull == true) {
            return root["data"] ?: JsonObject(emptyMap())
        }
        throw SpectraException(SpectraErrors.localize(root["error"]?.jsonPrimitive?.contentOrNull))
    }

    @PublishedApi
    internal suspend inline fun <reified T> call(op: String, params: JsonObject = JsonObject(emptyMap())): T =
        withContext(Dispatchers.IO) {
            json.decodeFromJsonElement(serializer<T>(), unwrap(SpectraCore.invoke(op, params.toString())))
        }

    suspend fun status(): Status = call("status")

    suspend fun setup(
        passphrase: String,
        displayName: String,
        stripMetadata: Boolean,
        announceMe: Boolean,
        addressBooks: Boolean,
    ): Empty = call(
        "setup",
        args(
            "passphrase" to passphrase,
            "displayName" to displayName,
            "stripMetadata" to stripMetadata,
            "announceMe" to announceMe,
            "addressBooks" to addressBooks,
        ),
    )

    suspend fun unlock(passphrase: String): Empty =
        call("unlock", args("passphrase" to passphrase))

    suspend fun lock(): Empty = call("lock")

    suspend fun protect(passphrase: String): Empty =
        call("protect", args("passphrase" to passphrase))

    suspend fun changePassphrase(old: String, passphrase: String): Empty =
        call("change_passphrase", args("old" to old, "passphrase" to passphrase))

    suspend fun settings(): Settings = call("settings")

    suspend fun saveSettings(changes: JsonObject): Settings = call("settings_save", changes)

    suspend fun feed(
        following: Boolean,
        query: String,
        sort: String,
        seed: Long?,
        page: Int,
    ): FeedPage = call(
        "feed",
        args("following" to following, "q" to query, "sort" to sort, "seed" to seed, "page" to page),
    )

    suspend fun feedRefresh(): Empty = call("feed_refresh")

    suspend fun pin(persona: String, hash: String): PinDetail =
        call("pin", args("persona" to persona, "hash" to hash))

    suspend fun savePin(
        persona: String,
        hash: String,
        title: String,
        tags: List<String>,
        board: String,
        newBoard: String,
    ): SaveResult = call(
        "save_pin",
        args(
            "persona" to persona,
            "hash" to hash,
            "title" to title,
            "tags" to tags,
            "board" to board,
            "newBoard" to newBoard,
        ),
    )

    suspend fun library(query: String, page: Int): LibraryPage =
        call("library", args("q" to query, "page" to page))

    suspend fun image(hash: String): ImageDetail = call("image", args("hash" to hash))

    suspend fun updateImage(hash: String, title: String, note: String, tags: String): Empty =
        call("image_update", args("hash" to hash, "title" to title, "note" to note, "tags" to tags))

    suspend fun deleteImage(hash: String): Empty = call("image_delete", args("hash" to hash))

    suspend fun shareImage(hash: String, share: String): Empty =
        call("image_share", args("hash" to hash, "share" to share))

    suspend fun imageBoard(hash: String, board: String, newBoard: String, remove: Boolean): Empty =
        call(
            "image_board",
            args("hash" to hash, "board" to board, "newBoard" to newBoard, "remove" to remove),
        )

    suspend fun setNsfw(hash: String, on: Boolean): Empty =
        call("nsfw", args("hash" to hash, "on" to on))

    suspend fun boards(): BoardList = call("boards")

    suspend fun board(id: String): BoardPage = call("board", args("id" to id))

    suspend fun createBoard(title: String, description: String): CreatedId =
        call("board_create", args("title" to title, "description" to description))

    suspend fun updateBoard(id: String, title: String, description: String): Empty =
        call("board_update", args("id" to id, "title" to title, "description" to description))

    suspend fun deleteBoard(id: String): Empty = call("board_delete", args("id" to id))

    suspend fun shareBoard(id: String, share: String): Empty =
        call("board_share", args("id" to id, "share" to share))

    suspend fun mergeBoards(into: String, from: List<String>): Merged =
        call("boards_merge", args("into" to into, "from" to from))

    suspend fun peers(): PeersPage = call("peers")

    suspend fun addPeer(address: String, nickname: String, friend: Boolean): PeerAdded =
        call("peer_add", args("address" to address, "nickname" to nickname, "friend" to friend))

    suspend fun peerTrust(persona: String, trust: String): Empty =
        call("peer_trust", args("persona" to persona, "trust" to trust))

    suspend fun peerRename(persona: String, nickname: String): Empty =
        call("peer_rename", args("persona" to persona, "nickname" to nickname))

    suspend fun peerFollow(persona: String, on: Boolean): Empty =
        call("peer_follow", args("persona" to persona, "on" to on))

    suspend fun peerDelete(persona: String): Empty =
        call("peer_delete", args("persona" to persona))

    suspend fun discoverNow(): Empty = call("discover_now")

    suspend fun downloads(): DownloadList = call("downloads")

    suspend fun importImage(name: String, tags: String, board: String, bytes: ByteArray): ImportResult =
        withContext(Dispatchers.IO) {
            json.decodeFromJsonElement(
                serializer<ImportResult>(),
                unwrap(SpectraCore.importImage(name, tags, board, bytes)),
            )
        }

    fun blob(kind: String, persona: String, hash: String): ByteArray? =
        SpectraCore.blob(kind, persona, hash)
}

/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.spotify

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.content.TextContent
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class SpotifyPlaylist(
    val id: String,
    val name: String,
    val trackCount: Int = 0,
)

@Serializable
data class SpotifyTrack(
    val id: String,
    val name: String,
    val artists: List<String>,
    val album: String,
    val durationMs: Long?,
    val uri: String,
)

@Serializable
data class SpotifyPlaylistWithTracks(
    val id: String,
    val name: String,
    val trackCount: Int,
    val tracks: List<SpotifyTrack>,
)

@Singleton
class SpotifyApiClient @Inject constructor() {

    companion object {
        private const val PATHFINDER_URL = "https://api-partner.spotify.com/pathfinder/v2/query"
        private const val INITIAL_DELAY_MS = 500L
        private const val BETWEEN_REQUESTS_MS = 200L

        private const val LIBRARY_V3_HASH = "2de10199b2441d6e4ae875f27d2db361020c399fb10b03951120223fbed10b08"
        private const val FETCH_PLAYLIST_HASH = "bb67e0af06e8d6f52b531f97468ee4acd44cd0f82b988e15c2ea47b1148efc77"
    }

    private val httpClient = HttpClient(CIO) {
        install(ContentNegotiation) {
            json(
                Json {
                    ignoreUnknownKeys = true
                    isLenient = true
                },
            )
        }
        install(io.ktor.client.plugins.HttpTimeout) {
            requestTimeoutMillis = 30_000
            connectTimeoutMillis = 15_000
            socketTimeoutMillis = 15_000
        }
    }

    private val userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.120.0 Safari/537.36"

    suspend fun fetchPlaylists(accessToken: String): List<SpotifyPlaylist> = runCatching {
        delay(INITIAL_DELAY_MS)

        val playlists = mutableListOf<SpotifyPlaylist>()
        var offset = 0
        var total = Int.MAX_VALUE

        while (offset < total) {
            val variables = """
                {
                    "filters": ["Playlists"],
                    "order": null,
                    "textFilter": "",
                    "features": ["LIKED_SONGS", "YOUR_EPISODES_V2", "PRERELEASES", "EVENTS"],
                    "limit": 50,
                    "offset": $offset,
                    "flatten": false,
                    "expandedFolders": [],
                    "folderUri": null,
                    "includeFoldersWhenFlattening": true
                }
            """.trimIndent()

            val response = pathfinderQuery(
                accessToken = accessToken,
                operationName = "libraryV3",
                sha256Hash = LIBRARY_V3_HASH,
                variablesJson = variables,
            )

            val library = response["data"]?.jsonObject?.get("me")?.jsonObject?.get("libraryV3")?.jsonObject
            val items = library?.get("items")?.jsonArray ?: emptyList()
            val pagingInfo = library?.get("pagingInfo")?.jsonObject
            val totalCount = library?.get("totalCount")?.jsonPrimitive?.content?.toIntOrNull() ?: playlists.size

            for (item in items) {
                try {
                    val wrapper = item.jsonObject["item"]?.jsonObject ?: continue
                    val typename = wrapper["__typename"]?.jsonPrimitive?.content ?: continue
                    if (typename != "PlaylistResponseWrapper") continue

                    val data = wrapper["data"]?.jsonObject ?: continue
                    val dataTypename = data["__typename"]?.jsonPrimitive?.content ?: continue
                    if (dataTypename != "Playlist") continue

                    val uri = item.jsonObject["item"]?.jsonObject?.get("_uri")?.jsonPrimitive?.content ?: continue
                    val id = uri.split(":").lastOrNull() ?: continue
                    val name = data["name"]?.jsonPrimitive?.content ?: continue
                    val trackCount = try {
                        data["content"]?.jsonObject?.get("totalCount")?.jsonPrimitive?.content?.toIntOrNull()
                            ?: data["attributes"]?.jsonObject?.get("numTracks")?.jsonPrimitive?.content?.toIntOrNull()
                            ?: 0
                    } catch (_: Exception) { 0 }

                    playlists.add(SpotifyPlaylist(id = id, name = name, trackCount = trackCount))
                } catch (e: Exception) {
                    Timber.w(e, "SpotifyApi: Failed to parse playlist item")
                }
            }

            val pageLimit = pagingInfo?.get("limit")?.jsonPrimitive?.content?.toIntOrNull() ?: 50
            total = totalCount
            offset += pageLimit

            if (items.isEmpty() || offset >= total) break
            delay(BETWEEN_REQUESTS_MS)
        }

        Timber.d("SpotifyApi: Found ${playlists.size} playlists")
        playlists
    }.getOrElse { e ->
        Timber.e(e, "SpotifyApi: Failed to fetch playlists")
        throw e
    }

    suspend fun fetchPlaylistTracks(
        accessToken: String,
        playlistId: String,
    ): List<SpotifyTrack> = runCatching {
        val allTracks = mutableListOf<SpotifyTrack>()
        var offset = 0
        var totalCount = Int.MAX_VALUE

        while (offset < totalCount) {
            Timber.d("SpotifyApi: fetchPlaylistTracks: fetching offset=$offset for $playlistId")
            val variables = """
                {
                    "uri": "spotify:playlist:$playlistId",
                    "offset": $offset,
                    "limit": 50,
                    "enableWatchFeedEntrypoint": false
                }
            """.trimIndent()

            val response = pathfinderQuery(
                accessToken = accessToken,
                operationName = "fetchPlaylist",
                sha256Hash = FETCH_PLAYLIST_HASH,
                variablesJson = variables,
            )

            val playlist = response["data"]?.jsonObject?.get("playlistV2")?.jsonObject
            val content = playlist?.get("content")?.jsonObject
            val items = content?.get("items")?.jsonArray ?: emptyList()
            totalCount = content?.get("totalCount")?.jsonPrimitive?.content?.toIntOrNull() ?: allTracks.size
            Timber.d("SpotifyApi: fetchPlaylistTracks: got ${items.size} items, totalCount=$totalCount for $playlistId")

            for (item in items) {
                try {
                    val trackData = item.jsonObject["itemV2"]?.jsonObject?.get("data")?.jsonObject ?: continue
                    val typename = trackData["__typename"]?.jsonPrimitive?.content ?: continue
                    if (typename != "Track") continue

                    val id = trackData["uri"]?.jsonPrimitive?.content?.split(":")?.lastOrNull() ?: continue
                    val name = trackData["name"]?.jsonPrimitive?.content ?: continue
                    val artists = trackData["artists"]?.jsonObject?.get("items")?.jsonArray?.mapNotNull { artist ->
                        artist.jsonObject["profile"]?.jsonObject?.get("name")?.jsonPrimitive?.content
                    } ?: emptyList()
                    val album = trackData["albumOfTrack"]?.jsonObject?.get("name")?.jsonPrimitive?.content ?: ""
                    val durationMs = trackData["duration"]?.jsonObject?.get("totalMilliseconds")?.jsonPrimitive?.content?.toLongOrNull()
                    val uri = trackData["uri"]?.jsonPrimitive?.content ?: ""

                    allTracks.add(
                        SpotifyTrack(
                            id = id,
                            name = name,
                            artists = artists,
                            album = album,
                            durationMs = durationMs,
                            uri = uri,
                        ),
                    )
                } catch (e: Exception) {
                    Timber.w(e, "SpotifyApi: Failed to parse track item")
                }
            }

            offset += items.size
            if (items.isEmpty() || offset >= totalCount) break
            if (offset < totalCount) delay(BETWEEN_REQUESTS_MS)
        }

        Timber.d("SpotifyApi: Fetched ${allTracks.size} tracks for playlist $playlistId")
        allTracks
    }.getOrElse { e ->
        Timber.e(e, "SpotifyApi: Failed to fetch tracks for playlist $playlistId")
        throw e
    }

    private suspend fun pathfinderQuery(
        accessToken: String,
        operationName: String,
        sha256Hash: String,
        variablesJson: String,
    ): JsonObject {
        val body = """
            {
                "operationName": "$operationName",
                "variables": $variablesJson,
                "extensions": {
                    "persistedQuery": {
                        "version": 1,
                        "sha256Hash": "$sha256Hash"
                    }
                }
            }
        """.trimIndent()

        Timber.d("SpotifyApi: pathfinderQuery: $operationName")
        val response = httpClient.post(PATHFINDER_URL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer $accessToken")
            header("Content-Type", "application/json")
            header("User-Agent", userAgent)
            setBody(TextContent(body, ContentType.Application.Json))
        }

        val responseBody = response.bodyAsText()
        Timber.d("SpotifyApi: pathfinderQuery: $operationName response status=${response.status}")
        val json = Json.parseToJsonElement(responseBody).jsonObject

        json["errors"]?.jsonArray?.let { errors ->
            if (errors.isNotEmpty()) {
                val errorMsg = errors.first().jsonObject["message"]?.jsonPrimitive?.content ?: "Unknown error"
                Timber.e("SpotifyApi: pathfinderQuery: $operationName error: $errorMsg")
                throw IllegalStateException("Pathfinder error: $errorMsg")
            }
        }

        return json
    }
}

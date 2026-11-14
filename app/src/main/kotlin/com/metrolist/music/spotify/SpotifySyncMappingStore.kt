/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.spotify

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class SpotifyTrackMapping(
    val spotifyTrackId: String,
    val ytmSongId: String,
)

@Singleton
class SpotifySyncMappingStore @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
    }

    private val baseDir: File
        get() = File(context.filesDir, "spotify_sync_mappings").also { it.mkdirs() }

    private fun mappingFile(playlistId: String): File =
        File(baseDir, "$playlistId.json")

    fun loadMapping(playlistId: String): Map<String, String> =
        runCatching {
            val file = mappingFile(playlistId)
            if (!file.exists()) return emptyMap()
            val entries = json.decodeFromString<List<SpotifyTrackMapping>>(file.readText())
            entries.associate { it.spotifyTrackId to it.ytmSongId }
        }.getOrElse { e ->
            Timber.e(e, "SpotifySyncMappingStore: Failed to load mapping for $playlistId")
            emptyMap()
        }

    fun saveMapping(playlistId: String, mapping: Map<String, String>) {
        runCatching {
            val entries = mapping.map { (spotifyId, ytmId) ->
                SpotifyTrackMapping(spotifyTrackId = spotifyId, ytmSongId = ytmId)
            }
            mappingFile(playlistId).writeText(json.encodeToString(entries))
            Timber.d("SpotifySyncMappingStore: Saved mapping for $playlistId (${mapping.size} tracks)")
        }.getOrElse { e ->
            Timber.e(e, "SpotifySyncMappingStore: Failed to save mapping for $playlistId")
        }
    }

    fun removeMapping(playlistId: String) {
        runCatching {
            mappingFile(playlistId).delete()
            Timber.d("SpotifySyncMappingStore: Removed mapping for $playlistId")
        }.getOrElse { e ->
            Timber.e(e, "SpotifySyncMappingStore: Failed to remove mapping for $playlistId")
        }
    }

    fun getSyncablePlaylistIds(): List<String> =
        runCatching {
            baseDir.listFiles()
                ?.filter { it.extension == "json" }
                ?.map { it.nameWithoutExtension }
                ?: emptyList()
        }.getOrElse { e ->
            Timber.e(e, "SpotifySyncMappingStore: Failed to list syncable playlists")
            emptyList()
        }

    fun clearAll() {
        runCatching {
            baseDir.deleteRecursively()
            baseDir.mkdirs()
            Timber.d("SpotifySyncMappingStore: Cleared all mappings")
        }.getOrElse { e ->
            Timber.e(e, "SpotifySyncMappingStore: Failed to clear all mappings")
        }
    }
}

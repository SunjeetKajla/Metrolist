/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.spotify

import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.SongItem
import com.metrolist.music.db.MusicDatabase
import com.metrolist.music.db.entities.PlaylistEntity
import com.metrolist.music.db.entities.PlaylistSongMap
import com.metrolist.music.models.toMediaMetadata
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.time.LocalDateTime
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SpotifyPlaylistImporter @Inject constructor(
    private val authManager: SpotifyAuthManager,
    private val apiClient: SpotifyApiClient,
    private val database: MusicDatabase,
    private val syncMappingStore: SpotifySyncMappingStore,
) {
    data class ImportProgress(
        val currentPlaylist: Int,
        val totalPlaylists: Int,
        val currentTrack: Int,
        val totalTracks: Int,
        val playlistName: String,
        val phase: ImportPhase,
    )

    enum class ImportPhase {
        AUTHENTICATING,
        FETCHING_PLAYLISTS,
        IMPORTING,
        SYNCING,
        COMPLETE,
    }

    data class ImportResult(
        val playlistsImported: Int,
        val tracksImported: Int,
    )

    data class SyncResult(
        val playlistsSynced: Int,
        val tracksAdded: Int,
        val tracksRemoved: Int,
        val failedPlaylists: List<String>,
    )

    suspend fun fetchPlaylists(): List<SpotifyPlaylist> = withContext(Dispatchers.IO) {
        Timber.d("SpotifyImport: Fetching playlist list")
        val accessToken = authManager.getAccessToken()
        apiClient.fetchPlaylists(accessToken)
    }

    suspend fun importSelected(
        selectedIds: Set<String>,
        onProgress: (ImportProgress) -> Unit = {},
    ): ImportResult = withContext(Dispatchers.IO) {
        Timber.d("SpotifyImport: Starting import for ${selectedIds.size} selected playlists")

        onProgress(
            ImportProgress(
                currentPlaylist = 0,
                totalPlaylists = 0,
                currentTrack = 0,
                totalTracks = 0,
                playlistName = "",
                phase = ImportPhase.AUTHENTICATING,
            ),
        )

        val accessToken = authManager.getAccessToken()

        onProgress(
            ImportProgress(
                currentPlaylist = 0,
                totalPlaylists = 0,
                currentTrack = 0,
                totalTracks = 0,
                playlistName = "",
                phase = ImportPhase.FETCHING_PLAYLISTS,
            ),
        )

        val allPlaylists = apiClient.fetchPlaylists(accessToken)
        val playlistsToImport = allPlaylists.filter { it.id in selectedIds }

        val playlistsWithTracks = mutableListOf<SpotifyPlaylistWithTracks>()
        for ((index, playlist) in playlistsToImport.withIndex()) {
            onProgress(
                ImportProgress(
                    currentPlaylist = index + 1,
                    totalPlaylists = playlistsToImport.size,
                    currentTrack = 0,
                    totalTracks = 0,
                    playlistName = playlist.name,
                    phase = ImportPhase.FETCHING_PLAYLISTS,
                ),
            )

            try {
                val tracks = apiClient.fetchPlaylistTracks(accessToken, playlist.id)
                playlistsWithTracks.add(
                    SpotifyPlaylistWithTracks(
                        id = playlist.id,
                        name = playlist.name,
                        trackCount = tracks.size,
                        tracks = tracks,
                    ),
                )
            } catch (e: Exception) {
                Timber.e(e, "SpotifyImport: Failed to fetch tracks for ${playlist.name}, skipping")
            }
        }

        var totalTracksImported = 0

        onProgress(
            ImportProgress(
                currentPlaylist = 0,
                totalPlaylists = playlistsWithTracks.size,
                currentTrack = 0,
                totalTracks = playlistsWithTracks.sumOf { it.trackCount },
                playlistName = "",
                phase = ImportPhase.IMPORTING,
            ),
        )

        for ((playlistIndex, spotifyPlaylist) in playlistsWithTracks.withIndex()) {
            onProgress(
                ImportProgress(
                    currentPlaylist = playlistIndex + 1,
                    totalPlaylists = playlistsWithTracks.size,
                    currentTrack = 0,
                    totalTracks = spotifyPlaylist.trackCount,
                    playlistName = spotifyPlaylist.name,
                    phase = ImportPhase.IMPORTING,
                ),
            )

            val playlistEntity = PlaylistEntity(
                id = spotifyPlaylist.id,
                name = spotifyPlaylist.name,
                isLocal = true,
                bookmarkedAt = LocalDateTime.now(),
            )
            database.withTransaction {
                insert(playlistEntity)
                update(playlistEntity)
                clearPlaylist(playlistEntity.id)
            }

            val trackMapping = mutableMapOf<String, String>()
            var playlistTrackPosition = 0
            for ((trackIndex, track) in spotifyPlaylist.tracks.withIndex()) {
                onProgress(
                    ImportProgress(
                        currentPlaylist = playlistIndex + 1,
                        totalPlaylists = playlistsWithTracks.size,
                        currentTrack = trackIndex + 1,
                        totalTracks = spotifyPlaylist.trackCount,
                        playlistName = spotifyPlaylist.name,
                        phase = ImportPhase.IMPORTING,
                    ),
                )

                try {
                    val query = "${track.name} ${track.artists.joinToString(" ")}".trim()
                    val songItem = YouTube.search(query, YouTube.SearchFilter.FILTER_SONG)
                        .getOrNull()
                        ?.items
                        ?.filterIsInstance<SongItem>()
                        ?.firstOrNull()

                    if (songItem != null) {
                        val mediaMetadata = songItem.toMediaMetadata()
                        database.withTransaction {
                            insert(mediaMetadata)
                            inLibrary(mediaMetadata.id, LocalDateTime.now())
                            insert(
                                PlaylistSongMap(
                                    songId = mediaMetadata.id,
                                    playlistId = playlistEntity.id,
                                    position = playlistTrackPosition,
                                ),
                            )
                        }
                        trackMapping[track.id] = mediaMetadata.id
                        playlistTrackPosition++
                        totalTracksImported++
                    } else {
                        Timber.w("SpotifyImport: Could not match ${track.name}")
                    }
                } catch (e: Exception) {
                    Timber.w(e, "SpotifyImport: Failed to import ${track.name}")
                }

                delay(100)
            }

            syncMappingStore.saveMapping(playlistEntity.id, trackMapping)

            database.withTransaction {
                updatePlaylistLastUpdated(playlistEntity.id)
            }
        }

        authManager.updateLastSyncTime()

        Timber.d("SpotifyImport: Import complete. ${playlistsWithTracks.size} playlists, $totalTracksImported tracks linked")

        ImportResult(
            playlistsImported = playlistsWithTracks.size,
            tracksImported = totalTracksImported,
        )
    }

    suspend fun syncImportedPlaylists(
        onProgress: (ImportProgress) -> Unit = {},
    ): SyncResult = withContext(Dispatchers.IO) {
        Timber.d("SpotifySync: Starting sync")

        val syncableIds = syncMappingStore.getSyncablePlaylistIds()
        if (syncableIds.isEmpty()) {
            Timber.d("SpotifySync: No playlists to sync")
            return@withContext SyncResult(0, 0, 0, emptyList())
        }

        onProgress(
            ImportProgress(
                currentPlaylist = 0,
                totalPlaylists = syncableIds.size,
                currentTrack = 0,
                totalTracks = 0,
                playlistName = "",
                phase = ImportPhase.AUTHENTICATING,
            ),
        )

        val accessToken = authManager.getAccessToken()

        var totalAdded = 0
        var totalRemoved = 0
        val failedPlaylists = mutableListOf<String>()

        for ((index, playlistId) in syncableIds.withIndex()) {
            onProgress(
                ImportProgress(
                    currentPlaylist = index + 1,
                    totalPlaylists = syncableIds.size,
                    currentTrack = 0,
                    totalTracks = 0,
                    playlistName = playlistId,
                    phase = ImportPhase.SYNCING,
                ),
            )

            try {
                val remoteTracks = apiClient.fetchPlaylistTracks(accessToken, playlistId)
                val storedMapping = syncMappingStore.loadMapping(playlistId)

                val remoteIds = remoteTracks.map { it.id }.toSet()
                val mappedIds = storedMapping.keys

                val newTrackIds = remoteIds - mappedIds
                val removedSpotifyIds = mappedIds - remoteIds

                var addedCount = 0
                var removedCount = 0
                val newMappings = mutableMapOf<String, String>()

                if (newTrackIds.isNotEmpty()) {
                    val newTracks = remoteTracks.filter { it.id in newTrackIds }

                    for (track in newTracks) {
                        onProgress(
                            ImportProgress(
                                currentPlaylist = index + 1,
                                totalPlaylists = syncableIds.size,
                                currentTrack = addedCount + removedCount + 1,
                                totalTracks = newTrackIds.size + removedSpotifyIds.size,
                                playlistName = playlistId,
                                phase = ImportPhase.SYNCING,
                            ),
                        )

                        try {
                            val query = "${track.name} ${track.artists.joinToString(" ")}".trim()
                            val songItem = YouTube.search(query, YouTube.SearchFilter.FILTER_SONG)
                                .getOrNull()
                                ?.items
                                ?.filterIsInstance<SongItem>()
                                ?.firstOrNull()

                            if (songItem != null) {
                                val mediaMetadata = songItem.toMediaMetadata()
                                database.withTransaction {
                                    insert(mediaMetadata)
                                    inLibrary(mediaMetadata.id, LocalDateTime.now())
                                    val existingSongs = playlistSongIds(playlistId)
                                    insert(
                                        PlaylistSongMap(
                                            songId = mediaMetadata.id,
                                            playlistId = playlistId,
                                            position = existingSongs.size,
                                        ),
                                    )
                                }
                                newMappings[track.id] = songItem.id
                                addedCount++
                            } else {
                                Timber.w("SpotifySync: Could not match ${track.name} in playlist $playlistId")
                            }
                        } catch (e: Exception) {
                            Timber.w(e, "SpotifySync: Failed to import ${track.name}")
                        }

                        delay(100)
                    }
                }

                if (removedSpotifyIds.isNotEmpty()) {
                    val ytmIdsToRemove = removedSpotifyIds.mapNotNull { storedMapping[it] }
                    for (ytmSongId in ytmIdsToRemove) {
                        database.query {
                            removeSongFromPlaylist(playlistId, ytmSongId)
                        }
                        removedCount++
                    }
                }

                if (addedCount > 0 || removedCount > 0) {
                    val updatedMapping = storedMapping.toMutableMap()
                    updatedMapping.putAll(newMappings)
                    for (removedId in removedSpotifyIds) {
                        updatedMapping.remove(removedId)
                    }
                    syncMappingStore.saveMapping(playlistId, updatedMapping)

                    database.withTransaction {
                        updatePlaylistLastUpdated(playlistId)
                    }
                }

                totalAdded += addedCount
                totalRemoved += removedCount

                Timber.d("SpotifySync: Playlist $playlistId - added $addedCount, removed $removedCount")
            } catch (e: Exception) {
                Timber.e(e, "SpotifySync: Failed to sync playlist $playlistId")
                failedPlaylists.add(playlistId)
            }
        }

        authManager.updateLastSyncTime()

        Timber.d("SpotifySync: Sync complete. Added $totalAdded, removed $totalRemoved. ${failedPlaylists.size} failed.")

        SyncResult(
            playlistsSynced = syncableIds.size - failedPlaylists.size,
            tracksAdded = totalAdded,
            tracksRemoved = totalRemoved,
            failedPlaylists = failedPlaylists,
        )
    }
}

/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.viewmodels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metrolist.music.spotify.SpotifyAuthManager
import com.metrolist.music.spotify.SpotifyPlaylist
import com.metrolist.music.spotify.SpotifyPlaylistImporter
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

@HiltViewModel
class SpotifyImportViewModel @Inject constructor(
    private val authManager: SpotifyAuthManager,
    private val importer: SpotifyPlaylistImporter,
) : ViewModel() {
    private val _isLoggedIn = MutableStateFlow(authManager.isLoggedIn)
    val isLoggedIn = _isLoggedIn.asStateFlow()

    private val _isFetching = MutableStateFlow(false)
    val isFetching = _isFetching.asStateFlow()

    private val _fetchedPlaylists = MutableStateFlow<List<SpotifyPlaylist>>(emptyList())
    val fetchedPlaylists = _fetchedPlaylists.asStateFlow()

    private val _selectedIds = MutableStateFlow<Set<String>>(emptySet())
    val selectedIds = _selectedIds.asStateFlow()

    private val _isImporting = MutableStateFlow(false)
    val isImporting = _isImporting.asStateFlow()

    private val _progress = MutableStateFlow<SpotifyPlaylistImporter.ImportProgress?>(null)
    val progress = _progress.asStateFlow()

    private val _result = MutableStateFlow<SpotifyPlaylistImporter.ImportResult?>(null)
    val result = _result.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()

    private val _autoSync = MutableStateFlow(authManager.isAutoSyncEnabled())
    val autoSync = _autoSync.asStateFlow()

    private val _lastSyncTime = MutableStateFlow(authManager.getLastSyncTime())
    val lastSyncTime = _lastSyncTime.asStateFlow()

    private val _isSyncing = MutableStateFlow(false)
    val isSyncing = _isSyncing.asStateFlow()

    private val _syncResult = MutableStateFlow<SpotifyPlaylistImporter.SyncResult?>(null)
    val syncResult = _syncResult.asStateFlow()

    fun syncPlaylists() {
        if (_isSyncing.value || _isImporting.value) return
        if (!authManager.isLoggedIn) return

        _isSyncing.value = true
        _error.value = null
        _syncResult.value = null

        viewModelScope.launch {
            try {
                val result = importer.syncImportedPlaylists { progress ->
                    _progress.value = progress
                }
                _syncResult.value = result
                _lastSyncTime.value = authManager.getLastSyncTime()
                Timber.d("SpotifyImport: Sync completed successfully")
            } catch (e: Exception) {
                Timber.e(e, "SpotifyImport: Sync failed")
                _error.value = "Sync failed: ${e.message}"
            } finally {
                _isSyncing.value = false
            }
        }
    }

    fun fetchPlaylists() {
        if (_isFetching.value || _isImporting.value || _isSyncing.value) return
        if (!authManager.isLoggedIn) {
            _error.value = "Not logged in to Spotify"
            return
        }

        _isFetching.value = true
        _error.value = null
        _result.value = null
        _selectedIds.value = emptySet()

        viewModelScope.launch {
            try {
                val playlists = importer.fetchPlaylists()
                _fetchedPlaylists.value = playlists
                Timber.d("SpotifyImport: Fetched ${playlists.size} playlists")
            } catch (e: Exception) {
                Timber.e(e, "SpotifyImport: Failed to fetch playlists")
                _error.value = "Failed to fetch playlists: ${e.message}"
            } finally {
                _isFetching.value = false
            }
        }
    }

    fun toggleSelection(playlistId: String) {
        val current = _selectedIds.value.toMutableSet()
        if (current.contains(playlistId)) {
            current.remove(playlistId)
        } else {
            current.add(playlistId)
        }
        _selectedIds.value = current
    }

    fun selectAll() {
        _selectedIds.value = _fetchedPlaylists.value.map { it.id }.toSet()
    }

    fun deselectAll() {
        _selectedIds.value = emptySet()
    }

    fun startImport() {
        val selected = _selectedIds.value
        if (selected.isEmpty()) return
        if (_isImporting.value || _isSyncing.value) return

        _isImporting.value = true
        _error.value = null
        _result.value = null

        viewModelScope.launch {
            try {
                val importResult = importer.importSelected(selected) { progress ->
                    _progress.value = progress
                }
                _result.value = importResult
                _lastSyncTime.value = authManager.getLastSyncTime()
                _fetchedPlaylists.value = emptyList()
                _selectedIds.value = emptySet()
                Timber.d("SpotifyImport: Import completed successfully")
            } catch (e: Exception) {
                Timber.e(e, "SpotifyImport: Import failed")
                _error.value = "Import failed: ${e.message}"
            } finally {
                _isImporting.value = false
            }
        }
    }

    fun setAutoSync(enabled: Boolean) {
        viewModelScope.launch {
            authManager.setAutoSync(enabled)
            _autoSync.value = enabled
        }
    }

    fun clearResult() {
        _result.value = null
        _progress.value = null
    }

    fun clearSyncResult() {
        _syncResult.value = null
        _progress.value = null
    }

    fun clearError() {
        _error.value = null
    }

    fun refreshLoginState() {
        _isLoggedIn.value = authManager.isLoggedIn
    }

    fun logout() {
        viewModelScope.launch {
            authManager.clearCredentials()
            _isLoggedIn.value = false
            _fetchedPlaylists.value = emptyList()
            _selectedIds.value = emptySet()
            Timber.d("SpotifyImport: Logged out")
        }
    }
}

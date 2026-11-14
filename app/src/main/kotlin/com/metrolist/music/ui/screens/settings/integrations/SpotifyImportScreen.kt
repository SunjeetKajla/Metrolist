/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.ui.screens.settings.integrations

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.navigation.NavController
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metrolist.music.LocalPlayerAwareWindowInsets
import com.metrolist.music.R
import com.metrolist.music.spotify.SpotifyPlaylistImporter
import com.metrolist.music.ui.component.IconButton
import com.metrolist.music.ui.component.Material3SettingsGroup
import com.metrolist.music.ui.component.Material3SettingsItem
import com.metrolist.music.ui.utils.backToMain
import com.metrolist.music.viewmodels.SpotifyImportViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpotifyImportScreen(
    navController: NavController,
    viewModel: SpotifyImportViewModel = hiltViewModel(),
) {
    val isLoggedIn by viewModel.isLoggedIn.collectAsStateWithLifecycle()
    val isFetching by viewModel.isFetching.collectAsStateWithLifecycle()
    val fetchedPlaylists by viewModel.fetchedPlaylists.collectAsStateWithLifecycle()
    val selectedIds by viewModel.selectedIds.collectAsStateWithLifecycle()
    val isImporting by viewModel.isImporting.collectAsStateWithLifecycle()
    val isSyncing by viewModel.isSyncing.collectAsStateWithLifecycle()
    val progress by viewModel.progress.collectAsStateWithLifecycle()
    val result by viewModel.result.collectAsStateWithLifecycle()
    val syncResult by viewModel.syncResult.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val autoSync by viewModel.autoSync.collectAsStateWithLifecycle()
    val lastSyncTime by viewModel.lastSyncTime.collectAsStateWithLifecycle()

    val hasFetched = fetchedPlaylists.isNotEmpty()

    LaunchedEffect(isLoggedIn) {
        viewModel.refreshLoginState()
    }

    Column(
        modifier = Modifier
            .windowInsetsPadding(LocalPlayerAwareWindowInsets.current)
            .padding(horizontal = 16.dp),
    ) {
        Spacer(modifier = Modifier.height(8.dp))

        Material3SettingsGroup(
            title = stringResource(R.string.spotify_integration),
            items =
                listOf(
                    Material3SettingsItem(
                        title = { Text(stringResource(R.string.spotify_login)) },
                        description = {
                            Text(
                                if (isLoggedIn) stringResource(R.string.spotify_logged_in)
                                else stringResource(R.string.spotify_login_desc),
                            )
                        },
                        trailingContent = {
                            if (isLoggedIn) {
                                OutlinedButton(
                                    onClick = { viewModel.logout() },
                                ) {
                                    Text(stringResource(R.string.spotify_logout))
                                }
                            }
                        },
                        onClick = {
                            if (!isLoggedIn) {
                                navController.navigate("settings/integrations/spotify/login")
                            }
                        },
                    ),
                ),
        )

        Spacer(modifier = Modifier.height(8.dp))

        Material3SettingsGroup(
            title = stringResource(R.string.spotify_playlists),
            items =
                listOf(
                    Material3SettingsItem(
                        title = { Text(stringResource(R.string.spotify_fetch_playlists)) },
                        description = {
                            Text(
                                if (hasFetched) {
                                    stringResource(R.string.spotify_playlists_fetched, fetchedPlaylists.size)
                                } else {
                                    stringResource(R.string.spotify_fetch_playlists_desc)
                                },
                            )
                        },
                        trailingContent = {
                            OutlinedButton(
                                onClick = { viewModel.fetchPlaylists() },
                                enabled = isLoggedIn && !isFetching && !isImporting,
                            ) {
                                Text(
                                    if (isFetching) stringResource(R.string.spotify_fetching)
                                    else stringResource(R.string.spotify_fetch_playlists),
                                )
                            }
                        },
                        enabled = isLoggedIn && !isFetching && !isImporting,
                        onClick = { viewModel.fetchPlaylists() },
                    ),
                    Material3SettingsItem(
                        title = { Text(stringResource(R.string.spotify_auto_sync)) },
                        description = { Text(stringResource(R.string.spotify_auto_sync_desc)) },
                        trailingContent = {
                            Switch(
                                checked = autoSync,
                                onCheckedChange = { viewModel.setAutoSync(it) },
                                enabled = isLoggedIn && !isImporting,
                                thumbContent = {
                                    Icon(
                                        painter =
                                            painterResource(
                                                id = if (autoSync) R.drawable.check else R.drawable.close,
                                            ),
                                        contentDescription = null,
                                        modifier = Modifier.size(SwitchDefaults.IconSize),
                                    )
                                },
                            )
                        },
                        enabled = isLoggedIn && !isImporting,
                        onClick = { if (isLoggedIn) viewModel.setAutoSync(!autoSync) },
                    ),
                ),
        )

        if (isLoggedIn && !isImporting && !isFetching) {
            Spacer(modifier = Modifier.height(8.dp))

            Material3SettingsGroup(
                title = stringResource(R.string.spotify_sync),
                items =
                    listOf(
                        Material3SettingsItem(
                            title = { Text(stringResource(R.string.spotify_sync_now)) },
                            description = {
                                Text(
                                    if (isSyncing) {
                                        stringResource(R.string.spotify_syncing)
                                    } else {
                                        stringResource(R.string.spotify_sync_now_desc)
                                    },
                                )
                            },
                            trailingContent = {
                                OutlinedButton(
                                    onClick = { viewModel.syncPlaylists() },
                                    enabled = isLoggedIn && !isSyncing,
                                ) {
                                    Text(
                                        if (isSyncing) stringResource(R.string.spotify_syncing)
                                        else stringResource(R.string.spotify_sync_now),
                                    )
                                }
                            },
                            enabled = isLoggedIn && !isSyncing,
                            onClick = { viewModel.syncPlaylists() },
                        ),
                    ),
            )
        }

        if (isSyncing && progress != null) {
            Spacer(modifier = Modifier.height(16.dp))

            Column(
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text =
                        when (progress?.phase) {
                            SpotifyPlaylistImporter.ImportPhase.AUTHENTICATING ->
                                stringResource(R.string.spotify_syncing)
                            SpotifyPlaylistImporter.ImportPhase.SYNCING ->
                                stringResource(
                                    R.string.spotify_sync_progress,
                                    progress?.currentPlaylist ?: 0,
                                    progress?.totalPlaylists ?: 0,
                                )
                            else -> stringResource(R.string.spotify_syncing)
                        },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )

                Spacer(modifier = Modifier.height(8.dp))

                LinearProgressIndicator(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                )
            }
        }

        if (syncResult != null) {
            Spacer(modifier = Modifier.height(16.dp))

            Material3SettingsGroup(
                title = stringResource(R.string.spotify_sync_complete),
                items =
                    listOf(
                        Material3SettingsItem(
                            title = {
                                Text(
                                    stringResource(
                                        R.string.spotify_sync_complete_summary,
                                        syncResult?.playlistsSynced ?: 0,
                                        syncResult?.tracksAdded ?: 0,
                                        syncResult?.tracksRemoved ?: 0,
                                    ),
                                )
                            },
                        ),
                        if (syncResult?.failedPlaylists?.isNotEmpty() == true) {
                            Material3SettingsItem(
                                title = {
                                    Text(
                                        stringResource(
                                            R.string.spotify_sync_failed,
                                            syncResult?.failedPlaylists?.size ?: 0,
                                        ),
                                    )
                                },
                            )
                        } else {
                            null
                        },
                    ).filterNotNull(),
            )

            Spacer(modifier = Modifier.height(8.dp))

            OutlinedButton(
                onClick = { viewModel.clearSyncResult() },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.cancel))
            }
        }

        if (isFetching) {
            Spacer(modifier = Modifier.height(16.dp))
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth(),
            )
        }

        AnimatedVisibility(
            visible = hasFetched && !isImporting && result == null,
            enter = expandVertically(),
            exit = shrinkVertically(),
        ) {
            Column(modifier = Modifier.padding(top = 16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.spotify_selected_count, selectedIds.size, fetchedPlaylists.size),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )

                    Row {
                        OutlinedButton(
                            onClick = {
                                if (selectedIds.size == fetchedPlaylists.size) {
                                    viewModel.deselectAll()
                                } else {
                                    viewModel.selectAll()
                                }
                            },
                        ) {
                            Text(
                                if (selectedIds.size == fetchedPlaylists.size) {
                                    stringResource(R.string.spotify_deselect_all)
                                } else {
                                    stringResource(R.string.spotify_select_all)
                                },
                            )
                        }

                        Spacer(modifier = Modifier.width(8.dp))

                        OutlinedButton(
                            onClick = { viewModel.startImport() },
                            enabled = selectedIds.isNotEmpty(),
                        ) {
                            Text(stringResource(R.string.spotify_import_selected))
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(400.dp),
                ) {
                    items(
                        items = fetchedPlaylists,
                        key = { it.id },
                    ) { playlist ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { viewModel.toggleSelection(playlist.id) }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = playlist.id in selectedIds,
                                onCheckedChange = { viewModel.toggleSelection(playlist.id) },
                            )

                            Spacer(modifier = Modifier.width(8.dp))

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = playlist.name,
                                    style = MaterialTheme.typography.bodyLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (playlist.trackCount > 0) {
                                    Text(
                                        text = stringResource(R.string.spotify_track_count, playlist.trackCount),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (isImporting && progress != null) {
            Spacer(modifier = Modifier.height(16.dp))

            Column(
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text =
                        when (progress?.phase) {
                            SpotifyPlaylistImporter.ImportPhase.AUTHENTICATING ->
                                stringResource(R.string.spotify_importing)
                            SpotifyPlaylistImporter.ImportPhase.FETCHING_PLAYLISTS ->
                                stringResource(
                                    R.string.spotify_fetching_tracks_progress,
                                    progress?.currentPlaylist ?: 0,
                                    progress?.totalPlaylists ?: 0,
                                    progress?.playlistName ?: "",
                                )
                            SpotifyPlaylistImporter.ImportPhase.IMPORTING ->
                                stringResource(
                                    R.string.spotify_import_progress,
                                    progress?.currentPlaylist ?: 0,
                                    progress?.totalPlaylists ?: 0,
                                    progress?.currentTrack ?: 0,
                                    progress?.totalTracks ?: 0,
                                )
                            SpotifyPlaylistImporter.ImportPhase.SYNCING ->
                                stringResource(
                                    R.string.spotify_sync_progress,
                                    progress?.currentPlaylist ?: 0,
                                    progress?.totalPlaylists ?: 0,
                                )
                            else -> stringResource(R.string.spotify_importing)
                        },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )

                Spacer(modifier = Modifier.height(8.dp))

                LinearProgressIndicator(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                )
            }
        }

        if (result != null) {
            Spacer(modifier = Modifier.height(16.dp))

            Material3SettingsGroup(
                title = stringResource(R.string.spotify_import_complete),
                items =
                    listOf(
                        Material3SettingsItem(
                            title = {
                                Text(
                                    stringResource(
                                        R.string.spotify_import_complete_summary,
                                        result?.playlistsImported ?: 0,
                                        result?.tracksImported ?: 0,
                                    ),
                                )
                            },
                        ),
                    ),
            )

            Spacer(modifier = Modifier.height(8.dp))

            OutlinedButton(
                onClick = { viewModel.clearResult() },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.cancel))
            }
        }

        if (lastSyncTime > 0) {
            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text =
                    stringResource(
                        R.string.spotify_last_synced,
                        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(lastSyncTime)),
                    ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (error != null) {
            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = error ?: "",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )

            Spacer(modifier = Modifier.height(8.dp))

            OutlinedButton(
                onClick = { viewModel.clearError() },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.cancel))
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
    }

    TopAppBar(
        title = { Text(stringResource(R.string.spotify_integration)) },
        navigationIcon = {
            IconButton(
                onClick = navController::navigateUp,
                onLongClick = navController::backToMain,
            ) {
                Icon(
                    painterResource(R.drawable.arrow_back),
                    contentDescription = null,
                )
            }
        },
    )
}

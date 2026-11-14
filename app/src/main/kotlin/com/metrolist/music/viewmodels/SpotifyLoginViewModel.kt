/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.viewmodels

import android.webkit.CookieManager
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metrolist.music.spotify.SpotifyAuthManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

@HiltViewModel
class SpotifyLoginViewModel @Inject constructor(
    private val authManager: SpotifyAuthManager,
) : ViewModel() {
    private val _isLoggedIn = MutableStateFlow(authManager.isLoggedIn)
    val isLoggedIn = _isLoggedIn.asStateFlow()

    private val _isSaving = MutableStateFlow(false)
    val isSaving = _isSaving.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()

    fun extractAndSaveSpdcCookie() {
        if (_isSaving.value) return
        _isSaving.value = true
        _error.value = null

        viewModelScope.launch {
            try {
                val cookieManager = CookieManager.getInstance()
                val allCookies = cookieManager.getCookie("https://open.spotify.com").orEmpty()

                val spdcCookie = allCookies.split(";")
                    .map { it.trim() }
                    .firstOrNull { it.startsWith("sp_dc=") }
                    ?.removePrefix("sp_dc=")
                    ?.trim()

                if (spdcCookie.isNullOrEmpty()) {
                    _error.value = "sp_dc cookie not found. Please log in to Spotify."
                    _isSaving.value = false
                    return@launch
                }

                authManager.saveSpdcCookie(spdcCookie)
                _isLoggedIn.value = true
                Timber.d("SpotifyLogin: Saved sp_dc cookie successfully")
            } catch (e: Exception) {
                Timber.e(e, "SpotifyLogin: Failed to save cookie")
                _error.value = "Failed to save credentials: ${e.message}"
            } finally {
                _isSaving.value = false
            }
        }
    }

    fun logout() {
        viewModelScope.launch {
            authManager.clearCredentials()
            _isLoggedIn.value = false
            CookieManager.getInstance().removeAllCookies(null)
            Timber.d("SpotifyLogin: Logged out")
        }
    }

    fun clearError() {
        _error.value = null
    }
}

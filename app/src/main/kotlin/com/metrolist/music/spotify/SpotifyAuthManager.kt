/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.spotify

import android.content.Context
import com.metrolist.music.constants.SpotifyAutoSyncKey
import com.metrolist.music.constants.SpotifyCookieKey
import com.metrolist.music.constants.SpotifyLastSyncKey
import com.metrolist.music.utils.dataStore
import com.metrolist.music.utils.get
import com.metrolist.music.utils.safeDataStoreEdit
import dagger.hilt.android.qualifiers.ApplicationContext
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import timber.log.Timber
import java.nio.ByteBuffer
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SpotifyAuthManager @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    companion object {
        private const val SERVER_TIME_URL = "https://open.spotify.com/api/server-time"
        private const val TOKEN_URL = "https://open.spotify.com/api/token"
        private const val NUANCE_URL =
            "https://gist.githubusercontent.com/sonic-liberation/22ed9c6ba463899e933427f7de1f0eef/raw"
        private const val BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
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
    }

    val isLoggedIn: Boolean
        get() = getSpdcCookie() != null

    fun getSpdcCookie(): String? = context.dataStore[SpotifyCookieKey]

    fun isAutoSyncEnabled(): Boolean = context.dataStore[SpotifyAutoSyncKey] ?: false

    fun getLastSyncTime(): Long = context.dataStore[SpotifyLastSyncKey] ?: 0L

    suspend fun saveSpdcCookie(cookie: String) {
        context.safeDataStoreEdit { it[SpotifyCookieKey] = cookie }
    }

    suspend fun clearCredentials() {
        context.safeDataStoreEdit {
            it.remove(SpotifyCookieKey)
            it[SpotifyLastSyncKey] = 0L
        }
    }

    suspend fun setAutoSync(enabled: Boolean) {
        context.safeDataStoreEdit { it[SpotifyAutoSyncKey] = enabled }
    }

    suspend fun updateLastSyncTime() {
        context.safeDataStoreEdit { it[SpotifyLastSyncKey] = System.currentTimeMillis() }
    }

    suspend fun getAccessToken(): String = withContext(Dispatchers.IO) {
        val spdc = getSpdcCookie() ?: throw IllegalStateException("Not logged in to Spotify")

        val nuances = fetchNuances()
        val latestNuance = nuances.maxByOrNull { it.version }
            ?: throw IllegalStateException("Failed to fetch TOTP nuances")

        val serverTimeMs = fetchServerTime()
        val totp = generateTotp(latestNuance.secret, serverTimeMs)

        val tokenUrl = "$TOKEN_URL?reason=transport&productType=web-player&totp=$totp&totpServer=$totp&totpVer=${latestNuance.version}"
        val response = httpClient.get(tokenUrl) {
            header("Cookie", "sp_dc=$spdc")
            header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.120.0 Safari/537.36")
        }

        val body = response.bodyAsText()
        val json = Json.parseToJsonElement(body).jsonObject
        val accessToken = json["accessToken"]?.jsonPrimitive?.content
            ?: throw IllegalStateException("No access token in response")

        Timber.d("SpotifyAuth: Successfully obtained access token")
        accessToken
    }

    private data class Nuance(val secret: String, val version: Int)

    private suspend fun fetchNuances(): List<Nuance> {
        val response = httpClient.get(NUANCE_URL) {
            header("User-Agent", "Spotube-Extractor/1.0")
        }
        val body = response.bodyAsText()

        val nuancesJson = try {
            val element = Json.parseToJsonElement(body)
            if (element is kotlinx.serialization.json.JsonArray) {
                element
            } else {
                val obj = element.jsonObject
                val files = obj["files"]?.jsonObject
                val nuancesFile = files?.get("nuances.json")?.jsonObject
                val content = nuancesFile?.get("content")?.jsonPrimitive?.content
                Json.parseToJsonElement(content ?: "[]").jsonArray
            }
        } catch (e: Exception) {
            Timber.e(e, "SpotifyAuth: Failed to parse nuances")
            throw IllegalStateException("Failed to parse TOTP nuances")
        }

        return nuancesJson.map { element ->
            val obj = element.jsonObject
            Nuance(
                secret = obj["s"]?.jsonPrimitive?.content ?: "",
                version = obj["v"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0,
            )
        }
    }

    private suspend fun fetchServerTime(): Long {
        val response = httpClient.get(SERVER_TIME_URL)
        val body = response.bodyAsText()
        val element = Json.parseToJsonElement(body)

        return when {
            element is kotlinx.serialization.json.JsonPrimitive -> {
                val value = element.content.toDoubleOrNull()
                    ?: throw IllegalStateException("Invalid server time")
                if (value > 1e12) value.toLong() else (value * 1000).toLong()
            }
            element is JsonObject -> {
                val serverTime = element["serverTime"]?.jsonPrimitive?.content?.toDoubleOrNull()
                    ?: element["timestamp"]?.jsonPrimitive?.content?.toDoubleOrNull()
                    ?: throw IllegalStateException("Invalid server time response")
                if (serverTime > 1e12) serverTime.toLong() else (serverTime * 1000).toLong()
            }
            else -> throw IllegalStateException("Unexpected server time format")
        }
    }

    private fun generateTotp(secret: String, timestampMs: Long): String {
        val decodedSecret = base32Decode(secret)
        val counter = timestampMs / 30000
        val buffer = ByteBuffer.allocate(8)
        buffer.putLong(counter)

        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(decodedSecret, "HmacSHA1"))
        val hmac = mac.doFinal(buffer.array())

        val offset = hmac[hmac.size - 1].toInt() and 0x0f
        var code = (hmac[offset].toInt() and 0x7f) shl 24
        code = code or ((hmac[offset + 1].toInt() and 0xff) shl 16)
        code = code or ((hmac[offset + 2].toInt() and 0xff) shl 8)
        code = code or (hmac[offset + 3].toInt() and 0xff)

        return (code % 1000000).toString().padStart(6, '0')
    }

    private fun base32Decode(encoded: String): ByteArray {
        val bits = mutableListOf<Int>()
        for (char in encoded) {
            val index = BASE32_ALPHABET.indexOf(char)
            if (index == -1) throw IllegalArgumentException("Invalid base32 character: $char")
            bits.addAll(index.toString(2).padStart(5, '0').map { it - '0' })
        }

        val bytes = mutableListOf<Byte>()
        var i = 0
        while (i + 8 <= bits.size) {
            val byte = bits.subList(i, i + 8).joinToString("") { it.toString() }
            bytes.add(Integer.parseInt(byte, 2).toByte())
            i += 8
        }

        return bytes.toByteArray()
    }
}

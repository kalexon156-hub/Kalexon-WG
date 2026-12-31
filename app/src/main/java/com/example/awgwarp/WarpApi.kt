package com.example.awgwarp

import android.util.Base64
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom

/** Данные зарегистрированного WARP-аккаунта. */
data class WarpAccount(
    val privateKeyB64: String,
    val publicKeyB64: String,
    val addressV4: String,
    val addressV6: String,
    val serverPublicKeyB64: String,
    val endpointHost: String,
    val ports: List<Int>,
    val clientId: String,
    val token: String,
    val license: String,
    val createdAt: Long
)

/** Ошибка общения с API Cloudflare. */
class ApiException(val code: Int, message: String) : Exception(message)

/**
 * Регистрация бесплатного WARP-аккаунта через API Cloudflare
 * (тот же протокол, что использует официальный клиент).
 *
 * 1. Генерируем пару ключей X25519.
 * 2. POST /reg — регистрируем устройство с нашим публичным ключом.
 * 3. PATCH /reg/{id} — включаем WARP (warp_enabled = true).
 */
object WarpApi {

    private const val API = "https://api.cloudflareclient.com/v0a2169"
    private const val CLIENT_VERSION = "a-7.21-4101"
    private const val TOS = "2023-07-28T00:00:00.000+00:00"
    private const val TIMEOUT_MS = 15000

    /** Блокирующий вызов — запускать НЕ в главном потоке. */
    fun register(random: SecureRandom = SecureRandom()): WarpAccount {
        // --- 1. Ключи WireGuard (X25519) ---
        val privateKey = ByteArray(32).also { random.nextBytes(it) }
        privateKey[0] = (privateKey[0].toInt() and 248).toByte()
        privateKey[31] = ((privateKey[31].toInt() and 127) or 64).toByte()
        val publicKey = Curve25519.scalarMultBase(privateKey)
        val privB64 = Base64.encodeToString(privateKey, Base64.NO_WRAP)
        val pubB64 = Base64.encodeToString(publicKey, Base64.NO_WRAP)

        // --- 2. Регистрация ---
        val regBody = JSONObject().apply {
            put("key", pubB64)
            put("install_id", "")
            put("tos", TOS)
            put("model", "Linux")
            put("serial_number", "")
            put("locale", "en_US")
        }
        val (regCode, regText) = http("$API/reg", "POST", regBody.toString(), null)
        if (regCode != 200) {
            throw ApiException(regCode, "Регистрация не удалась (HTTP $regCode): ${regText.take(200)}")
        }
        val root = JSONObject(regText)
        val id = root.optString("id")
        val token = root.optString("token")
        if (id.isEmpty() || token.isEmpty()) {
            throw ApiException(regCode, "API вернул неожиданный ответ")
        }
        val config = root.getJSONObject("config")
        val peer = config.getJSONArray("peers").getJSONObject(0)
        val endpoint = peer.getJSONObject("endpoint")
        val addressV4 = config.getJSONObject("interface").getJSONObject("addresses").getString("v4")
        val addressV6 = config.getJSONObject("interface").getJSONObject("addresses").getString("v6")
        val license = root.optJSONObject("account")?.optString("license") ?: ""

        // --- 3. Активация ---
        val actBody = JSONObject().apply {
            put("warp_enabled", true)
            put("tos", TOS)
        }
        val (actCode, actText) = http("$API/reg/$id", "PATCH", actBody.toString(), token)
        if (actCode != 200) {
            throw ApiException(actCode, "Активация не удалась (HTTP $actCode): ${actText.take(200)}")
        }

        return WarpAccount(
            privateKeyB64 = privB64,
            publicKeyB64 = pubB64,
            addressV4 = addressV4,
            addressV6 = addressV6,
            serverPublicKeyB64 = peer.getString("public_key"),
            endpointHost = endpoint.optString("host", "engage.cloudflareclient.com")
                .substringBefore(':'),
            ports = endpoint.optJSONArray("ports")?.let { arr ->
                (0 until arr.length()).map { arr.optInt(it, 2408) }
            }?.takeIf { it.isNotEmpty() } ?: listOf(2408, 500, 1701, 4500),
            clientId = config.optString("client_id"),
            token = token,
            license = license,
            createdAt = System.currentTimeMillis()
        )
    }

    private fun http(
        url: String,
        method: String,
        body: String?,
        bearer: String?
    ): Pair<Int, String> {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                requestMethod = method
                doOutput = body != null
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("CF-Client-Version", CLIENT_VERSION)
                setRequestProperty("Accept", "application/json")
                bearer?.let { setRequestProperty("Authorization", "Bearer $it") }
            }
            body?.let { json ->
                conn.outputStream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = try {
                stream?.bufferedReader()?.readText() ?: ""
            } catch (e: IOException) {
                ""
            }
            return code to text
        } finally {
            conn?.disconnect()
        }
    }
}

package com.luncher.launcher.accounts

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import com.luncher.domain.accounts.RealDebridAccount
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.KeyStore
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Public device OAuth flow: only the publicly documented client identifier is shipped.
 * The per-device client secret and tokens are obtained after the user consents, encrypted with
 * Android Keystore, and stored in a no-backup private file. No user info other than expiry is kept.
 * All network operations happen on a screen-owned worker; no Android service or periodic job.
 */
class AndroidRealDebridAccount(context: Context) : RealDebridAccount {
    private val vault = RdVault(context.applicationContext)
    private val now get() = System.currentTimeMillis()

    @Synchronized override fun refresh(force: Boolean): RealDebridAccount.Status {
        val auth = vault.read() ?: return RealDebridAccount.Status()
        val previous = status(auth)
        if (!force && previous.checkedAt?.let { now >= it && now - it < DAY } == true) return previous
        return runCatching {
            var latest = auth
            if (latest.optLong("tokenUntil") <= now + 60_000L) {
                latest = renew(latest) ?: return previous.copy(unavailable = true)
                vault.write(latest)
            }
            var response = get("/rest/1.0/user", bearer = latest.getString("access"))
            if (response.code == 401) {
                latest = renew(latest) ?: return previous.copy(needsLink = true, unavailable = true)
                vault.write(latest)
                response = get("/rest/1.0/user", bearer = latest.getString("access"))
            }
            if (response.code != 200) return previous.copy(unavailable = true, needsLink = response.code == 401)
            val result = parseRdStatus(response.json, now) ?: return previous.copy(unavailable = true)
            latest.put("premium", result.premium == true).put("expiresAt", result.expiresAt ?: 0L).put("checkedAt", now)
            vault.write(latest)
            result
        }.getOrElse { previous.copy(unavailable = true) }
    }

    override fun begin(): RealDebridAccount.DeviceCode? = runCatching {
        if (Build.VERSION.SDK_INT < 23) return null
        val res = get("/oauth/v2/device/code", mapOf("client_id" to PUBLIC_CLIENT, "new_credentials" to "yes"))
        if (res.code != 200) return null
        val code = res.json
        val display = code.getString("user_code")
        val device = code.getString("device_code")
        require(display.isNotBlank() && device.isNotBlank())
        // The UI always shows the verified, official real-debrid.com/device URL.
        RealDebridAccount.DeviceCode(display, device, code.optInt("interval", 5).coerceIn(5, 120),
            now + code.getLong("expires_in").coerceIn(1, 3600) * 1000L)
    }.getOrNull()

    @Synchronized override fun poll(code: RealDebridAccount.DeviceCode, stopped: () -> Boolean): RealDebridAccount.Poll {
        if (stopped() || now >= code.expiresAt) return RealDebridAccount.Poll.Failed
        return runCatching {
            val res = get("/oauth/v2/device/credentials", mapOf("client_id" to PUBLIC_CLIENT, "code" to code.deviceCode))
            if (res.code == 429 || res.json.optInt("error_code") == 5) return RealDebridAccount.Poll.SlowDown
            if (res.code in listOf(400,403,404)) return RealDebridAccount.Poll.Pending
            if (res.code != 200 || stopped()) return RealDebridAccount.Poll.Failed
            val auth = JSONObject().put("client", res.json.getString("client_id"))
                .put("secret", res.json.getString("client_secret"))
            val tokens = requestToken(auth, code.deviceCode)
            if (tokens == null || stopped()) return RealDebridAccount.Poll.Failed
            if (!vault.write(tokens)) return RealDebridAccount.Poll.Failed
            RealDebridAccount.Poll.Linked(refresh(true))
        }.getOrElse { RealDebridAccount.Poll.Failed }
    }

    @Synchronized override fun disconnect() { vault.clear() }

    private fun status(auth: JSONObject) = RealDebridAccount.Status(
        linked = true, premium = if (auth.has("premium")) auth.optBoolean("premium") else null,
        expiresAt = auth.optLong("expiresAt").takeIf { it > 0L },
        checkedAt = auth.optLong("checkedAt").takeIf { it > 0L }
    )

    private fun renew(auth: JSONObject): JSONObject? {
        val token = auth.optString("refresh").takeIf { it.isNotBlank() } ?: return null
        return requestToken(auth, token)
    }

    private fun requestToken(auth: JSONObject, code: String): JSONObject? {
        val response = post("/oauth/v2/token", mapOf("client_id" to auth.getString("client"),
            "client_secret" to auth.getString("secret"), "code" to code,
            "grant_type" to DEVICE_GRANT))
        if (response.code != 200) return null
        val access = response.json.getString("access_token")
        val refresh = response.json.getString("refresh_token")
        if (access.isBlank() || refresh.isBlank()) return null
        return JSONObject(auth.toString()).put("access", access).put("refresh", refresh)
            .put("tokenUntil", now + response.json.getLong("expires_in").coerceIn(1, 365L * 86_400L) * 1000L)
    }

    private data class Reply(val code: Int, val json: JSONObject)
    private fun get(path: String, parameters: Map<String, String> = emptyMap(), bearer: String? = null) =
        http(path + if (parameters.isEmpty()) "" else "?" + encoded(parameters), null, bearer)
    private fun post(path: String, parameters: Map<String, String>) = http(path, encoded(parameters), null)
    private fun encoded(params: Map<String, String>) = params.entries.joinToString("&") {
        URLEncoder.encode(it.key, "UTF-8") + "=" + URLEncoder.encode(it.value, "UTF-8")
    }

    private fun http(path: String, form: String?, bearer: String?): Reply {
        val conn = URL("https://api.real-debrid.com$path").openConnection() as HttpURLConnection
        try {
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 6000
            conn.readTimeout = 8000
            conn.useCaches = false
            conn.setRequestProperty("Accept", "application/json")
            bearer?.let { conn.setRequestProperty("Authorization", "Bearer $it") }
            if (form != null) {
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                conn.outputStream.use { it.write(form.toByteArray(Charsets.UTF_8)) }
            }
            val status = conn.responseCode
            val contents = (if (status in 200..299) conn.inputStream else conn.errorStream)?.use { stream ->
                val bytes = ByteArray(65536)
                var n = 0
                while (n < bytes.size) {
                    val got = stream.read(bytes, n, bytes.size - n)
                    if (got <= 0) break
                    n += got
                }
                require(n < bytes.size)
                String(bytes, 0, n, Charsets.UTF_8)
            }.orEmpty()
            return Reply(status, runCatching { JSONObject(contents) }.getOrDefault(JSONObject()))
        } finally { conn.disconnect() }
    }

    private companion object {
        const val PUBLIC_CLIENT = "X245A4XAIBGVM"
        const val DEVICE_GRANT = "http://oauth.net/grant_type/device/1.0"
        const val DAY = 86_400_000L
    }
}

/** Parse the provider's date, not the token's expiry. Use only the documented account fields. */
internal fun parseRdStatus(json: JSONObject, now: Long): RealDebridAccount.Status? {
    val premium = when (json.optString("type")) {
        "premium" -> true
        "free" -> false
        else -> return null
    }
    val raw = json.optString("expiration")
    val parsed = listOf("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", "yyyy-MM-dd'T'HH:mm:ssXXX").firstNotNullOfOrNull {
        runCatching { SimpleDateFormat(it, Locale.US).apply { isLenient = false; timeZone = TimeZone.getTimeZone("UTC") }.parse(raw)?.time }.getOrNull()
    }
    val expiry = parsed ?: if (premium && json.has("premium")) now + json.optLong("premium").coerceIn(0, 315_576_000L) * 1000L else null
    if (premium && expiry == null) return null
    return RealDebridAccount.Status(true, premium, expiry, now)
}

private class RdVault(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "rd-auth.bin"))
    private fun key(create: Boolean): SecretKey? {
        if (Build.VERSION.SDK_INT < 23) return null
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        if (!create) return null
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).setKeySize(256).build())
        }.generateKey()
    }

    fun read(): JSONObject? = runCatching {
        if (!file.baseFile.isFile) return null
        val bytes = file.readFully().takeIf { it.size in 29..65536 } ?: return null
        val secret = key(false) ?: return null
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secret, GCMParameterSpec(128, bytes.copyOfRange(0,12)))
        JSONObject(String(cipher.doFinal(bytes,12,bytes.size - 12), Charsets.UTF_8))
    }.getOrNull()

    fun write(value: JSONObject): Boolean = runCatching {
        val secret = key(true) ?: return false
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secret)
        require(cipher.iv.size == 12)
        val bytes = cipher.iv + cipher.doFinal(value.toString().toByteArray(Charsets.UTF_8))
        val output = file.startWrite()
        try { output.write(bytes); file.finishWrite(output); true }
        catch (e: Exception) { file.failWrite(output); false }
    }.getOrDefault(false)

    fun clear() { runCatching { file.delete() } }
    private companion object { const val ALIAS = "luncher-rd-oauth-v1" }
}

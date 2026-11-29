package app.xicolab.studio.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import app.xicolab.studio.ui.i18n.AppLanguage
import java.net.URI
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class AppThemeMode(val wireKey: String) {
    AUTUMN_TECHO("autumn_techo"),
    OBSIDIAN_LUXE("obsidian_luxe"),
    PEACH_SOUFFLE("peach_souffle");

    companion object {
        fun fromWireKey(raw: String?): AppThemeMode =
            entries.firstOrNull { it.wireKey == raw } ?: AUTUMN_TECHO
    }
}

enum class ConnectionMode(val wireKey: String) {
    REMOTE("remote"),
    LOCAL_DIRECT("local_direct");

    companion object {
        fun fromWireKey(raw: String?): ConnectionMode =
            entries.firstOrNull { it.wireKey == raw } ?: REMOTE
    }
}

object ServerConfigValidator {
    const val DEFAULT_SERVER_URL = "http://127.0.0.1:8765"
    private val TOKEN_REGEX = Regex("^[A-Za-z0-9_-]{32,128}$")

    fun isValidToken(token: String): Boolean = TOKEN_REGEX.matches(token.trim())

    fun normalizeAndValidateOrigin(raw: String, en: Boolean = false): Result<URI> {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException(if (en) "Please enter the server address." else "请输入控制端服务地址"))
        }
        return runCatching {
            val uri = URI.create(trimmed)
            val scheme = uri.scheme?.lowercase()
            val host = uri.host
            val path = uri.rawPath.orEmpty()
            val validHttp = scheme == "http" && xi.xicolab.XIcolabClient.isAllowedPrivateHttpHost(host)
            val validHttps = scheme == "https" && !host.isNullOrBlank()
            require(
                host != null &&
                    uri.rawUserInfo == null &&
                    uri.rawQuery == null &&
                    uri.rawFragment == null &&
                    (path.isEmpty() || path == "/") &&
                    (validHttps || validHttp)
            ) {
                if (en) "Use an HTTPS domain, a Tailscale/private LAN IP, or localhost."
                else "请使用 HTTPS 域名、Tailscale / 局域网私有 IP 或本机地址"
            }
            uri
        }
    }
}

/**
 * Encrypts the XIcolab pairing token using Android Keystore (AES-256-GCM).
 */
class SecureTokenStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadServerUrl(): String =
        prefs.getString(KEY_SERVER_URL, ServerConfigValidator.DEFAULT_SERVER_URL)
            ?.takeIf { it.isNotBlank() }
            ?: ServerConfigValidator.DEFAULT_SERVER_URL

    fun saveServerUrl(url: String) {
        prefs.edit().putString(KEY_SERVER_URL, url.trim().trimEnd('/')).apply()
    }

    fun loadThemeMode(): AppThemeMode =
        AppThemeMode.fromWireKey(prefs.getString(KEY_THEME_MODE, null))

    fun saveThemeMode(mode: AppThemeMode) {
        prefs.edit().putString(KEY_THEME_MODE, mode.wireKey).apply()
    }

    fun loadLanguage(): AppLanguage =
        AppLanguage.fromWireKey(prefs.getString(KEY_LANGUAGE, null))

    fun saveLanguage(language: AppLanguage) {
        prefs.edit().putString(KEY_LANGUAGE, language.wireKey).apply()
    }

    fun loadConnectionMode(): ConnectionMode =
        ConnectionMode.fromWireKey(prefs.getString(KEY_CONNECTION_MODE, null))

    fun saveConnectionMode(mode: ConnectionMode) {
        prefs.edit().putString(KEY_CONNECTION_MODE, mode.wireKey).apply()
    }

    fun loadLocalDevMode(): Boolean = prefs.getBoolean(KEY_LOCAL_DEV_MODE, false)

    fun saveLocalDevMode(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_LOCAL_DEV_MODE, enabled).apply()
    }

    fun loadToken(): String? {
        val blob = prefs.getString(KEY_ENCRYPTED_TOKEN, null) ?: return null
        val ivEncoded = prefs.getString(KEY_TOKEN_IV, null) ?: return null
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val iv = Base64.decode(ivEncoded, Base64.NO_WRAP)
            val ciphertext = Base64.decode(blob, Base64.NO_WRAP)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8)
        }.getOrNull()?.takeIf { ServerConfigValidator.isValidToken(it) }
    }

    fun saveToken(token: String) {
        val cleaned = token.trim()
        require(ServerConfigValidator.isValidToken(cleaned)) {
            "Token must be 32–128 URL-safe characters."
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val encrypted = cipher.doFinal(cleaned.toByteArray(StandardCharsets.UTF_8))
        val iv = cipher.iv
        prefs.edit()
            .putString(KEY_ENCRYPTED_TOKEN, Base64.encodeToString(encrypted, Base64.NO_WRAP))
            .putString(KEY_TOKEN_IV, Base64.encodeToString(iv, Base64.NO_WRAP))
            .apply()
    }

    fun clearToken() {
        prefs.edit()
            .remove(KEY_ENCRYPTED_TOKEN)
            .remove(KEY_TOKEN_IV)
            .apply()
    }

    fun loadLogsClearedBefore(): String? =
        prefs.getString(KEY_LOGS_CLEARED_BEFORE, null)?.takeIf { it.isNotBlank() }

    fun saveLogsClearedBefore(cutoff: String?) {
        prefs.edit().apply {
            if (cutoff.isNullOrBlank()) remove(KEY_LOGS_CLEARED_BEFORE)
            else putString(KEY_LOGS_CLEARED_BEFORE, cutoff.trim())
        }.apply()
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "xicolab_pairing_token_v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_TAG_BITS = 128
        const val PREFS_NAME = "xicolab_secure_prefs"
        const val KEY_SERVER_URL = "server_url"
        const val KEY_THEME_MODE = "theme_mode"
        const val KEY_LANGUAGE = "language"
        const val KEY_CONNECTION_MODE = "connection_mode"
        const val KEY_LOCAL_DEV_MODE = "local_dev_mode"
        const val KEY_ENCRYPTED_TOKEN = "token_ciphertext"
        const val KEY_TOKEN_IV = "token_iv"
        const val KEY_LOGS_CLEARED_BEFORE = "logs_cleared_before"
    }
}

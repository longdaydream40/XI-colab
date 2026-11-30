package app.xicolab.studio.local

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class LocalProblemException(
    val code: String,
    override val message: String,
    val status: Int = 409
) : RuntimeException(message)

/**
 * Thread-safe local JSON state store for Android Local Direct Mode.
 * Sensitive files (OAuth grants, Drive client credentials, download secrets, sessions, token)
 * are encrypted at rest with Android Keystore AES-256-GCM.
 */
class LocalStateStore(context: Context) {
    val rootDir: File = File(context.applicationContext.filesDir, "local-state").apply { mkdirs() }
    private val lock = Any()

    fun getObject(name: String): JSONObject = synchronized(lock) {
        val file = File(rootDir, name)
        if (!file.exists()) return@synchronized JSONObject()
        runCatching {
            val raw = file.readText(StandardCharsets.UTF_8)
            val text = if (name in SENSITIVE_FILES) decryptText(raw) else raw
            JSONObject(text)
        }.getOrElse { JSONObject() }
    }

    fun putObject(name: String, value: JSONObject) = synchronized(lock) {
        val file = File(rootDir, name)
        val tmp = File(rootDir, "$name.tmp")
        val json = value.toString()
        val payload = if (name in SENSITIVE_FILES) encryptText(json) else json
        tmp.writeText(payload, StandardCharsets.UTF_8)
        if (!tmp.renameTo(file)) {
            file.writeText(payload, StandardCharsets.UTF_8)
            tmp.delete()
        }
    }

    fun remove(name: String) = synchronized(lock) {
        File(rootDir, name).delete()
        Unit
    }

    fun getOrCreateLocalToken(): String = synchronized(lock) {
        val existing = getObject("local-token.json").optString("token", "")
        if (existing.length >= 32) return@synchronized existing
        val token = randomUrlSafe(36)
        putObject("local-token.json", JSONObject().put("token", token))
        token
    }

    fun appendEvent(sessionId: String?, event: String, extra: JSONObject? = null) = synchronized(lock) {
        val row = JSONObject()
            .put("at", utcStamp())
            .put("session_id", sessionId ?: JSONObject.NULL)
            .put("event", event)
        if (extra != null) {
            val it = extra.keys()
            while (it.hasNext()) {
                val k = it.next()
                row.put(k, extra.get(k))
            }
        }
        val file = File(rootDir, "events.jsonl")
        file.appendText(row.toString() + "\n", StandardCharsets.UTF_8)
        if (file.length() > MAX_EVENTS_BYTES) {
            rotateEventsFileLocked(file)
        }
    }

    private fun rotateEventsFileLocked(file: File) {
        runCatching {
            val lines = file.readLines(StandardCharsets.UTF_8)
            val kept = if (lines.size > MAX_EVENTS_RETAIN_LINES) {
                lines.subList(lines.size - MAX_EVENTS_RETAIN_LINES, lines.size)
            } else {
                lines
            }
            val payload = kept.joinToString("\n", postfix = "\n")
            val tmp = File(rootDir, "events.jsonl.tmp")
            tmp.writeText(payload, StandardCharsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(payload, StandardCharsets.UTF_8)
                tmp.delete()
            }
        }
    }

    fun readEvents(limit: Int): JSONArray = synchronized(lock) {
        val arr = JSONArray()
        val f = File(rootDir, "events.jsonl")
        if (!f.exists()) return@synchronized arr
        val lines = f.readLines(StandardCharsets.UTF_8)
        val start = (lines.size - limit.coerceIn(1, 250)).coerceAtLeast(0)
        for (i in start until lines.size) {
            runCatching { arr.put(JSONObject(lines[i])) }
        }
        arr
    }

    private fun encryptText(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val ct = cipher.doFinal(plain.toByteArray(StandardCharsets.UTF_8))
        return JSONObject()
            .put("iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .put("ct", Base64.encodeToString(ct, Base64.NO_WRAP))
            .toString()
    }

    private fun decryptText(envelope: String): String {
        val obj = JSONObject(envelope)
        val iv = Base64.decode(obj.getString("iv"), Base64.NO_WRAP)
        val ct = Base64.decode(obj.getString("ct"), Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(ct), StandardCharsets.UTF_8)
    }

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        gen.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return gen.generateKey()
    }

    companion object {
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "xicolab_local_engine_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val MAX_EVENTS_BYTES = 5L * 1024L * 1024L
        private const val MAX_EVENTS_RETAIN_LINES = 1000
        private val SENSITIVE_FILES = setOf(
            "grants.json",
            "drive-oauth.json",
            "download-secrets.json",
            "local-token.json",
            "sessions.json"
        )

        fun utcStamp(): String {
            val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'+00:00'", Locale.US)
            fmt.timeZone = TimeZone.getTimeZone("UTC")
            return fmt.format(Date())
        }

        fun randomUrlSafe(numBytes: Int): String {
            val buf = ByteArray(numBytes)
            SecureRandom().nextBytes(buf)
            return Base64.encodeToString(buf, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        }
    }
}

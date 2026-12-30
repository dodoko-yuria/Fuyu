// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.lock

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec

internal class AppLockStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("fuyu_app_lock", Context.MODE_PRIVATE)
    val enabled: Boolean get() = prefs.contains("verifier")
    var biometric: Boolean
        get() = enabled && prefs.getBoolean("biometric", false)
        set(value) { check(prefs.edit().putBoolean("biometric", value && enabled).commit()) }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    private fun derive(pin: CharArray, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(pin, salt, 210_000, 256)
        return try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded }
        finally { spec.clearPassword() }
    }
    @Synchronized fun setPin(pin: CharArray) {
        try {
            require(pin.size in 4..12 && pin.all { it in '0'..'9' })
            val salt = ByteArray(32).also { SecureRandom().nextBytes(it) }
            val hash = derive(pin, salt)
            val plain = salt + hash
            hash.fill(0)
            try {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, key())
                val data = cipher.iv + cipher.doFinal(plain)
                check(prefs.edit().putString("verifier", Base64.encodeToString(data, Base64.NO_WRAP))
                    .remove("failures").remove("until").commit())
            } finally { plain.fill(0); salt.fill(0) }
        } finally { pin.fill('\u0000') }
    }
    fun waitMillis(): Long = PinThrottle(prefs.getInt("failures", 0), prefs.getLong("until", 0))
        .delayMillis(System.currentTimeMillis())

    @Synchronized fun verify(pin: CharArray): Boolean {
        try {
            if (!enabled || waitMillis() > 0) return false
            val data = Base64.decode(prefs.getString("verifier", "") ?: "", Base64.NO_WRAP)
            require(data.size >= 12 + 64 + 16)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data.copyOfRange(0, 12)))
            val plain = cipher.doFinal(data.copyOfRange(12, data.size))
            val ok = try {
                val salt = plain.copyOfRange(0, 32)
                val expected = plain.copyOfRange(32, 64)
                val actual = derive(pin, salt)
                try { MessageDigest.isEqual(expected, actual) }
                finally { salt.fill(0); expected.fill(0); actual.fill(0) }
            } finally { plain.fill(0) }
            val next = if (ok) PinThrottle() else PinThrottle(prefs.getInt("failures", 0),
                prefs.getLong("until", 0)).failed(System.currentTimeMillis())
            check(prefs.edit().putInt("failures", next.failures).putLong("until", next.until).commit())
            return ok
        } finally { pin.fill('\u0000') }
    }
    @Synchronized fun disable() {
        check(prefs.edit().clear().commit())
        runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(ALIAS) }
    }
    companion object { private const val ALIAS = "fuyu_app_lock_v1" }
}

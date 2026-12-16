package com.vendguard.sdk.internal

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.vendguard.sdk.model.VendGuardRegistration
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class SecureRegistrationStore(context: Context) {
    private val preferences = context.getSharedPreferences("vendguard.secure", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val alias = "vendguard.registration.aes"

    fun save(registration: VendGuardRegistration) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val ciphertext = cipher.doFinal(json.encodeToString(registration).toByteArray(Charsets.UTF_8))
        val packed = cipher.iv + ciphertext
        preferences.edit().putString("registration", Base64.encodeToString(packed, Base64.NO_WRAP)).apply()
    }

    fun hasSavedRegistration(): Boolean = preferences.contains("registration")

    fun load(): VendGuardRegistration? {
        val encoded = preferences.getString("registration", null) ?: return null
        return runCatching {
            val packed = Base64.decode(encoded, Base64.NO_WRAP)
            require(packed.size > 12)
            val iv = packed.copyOfRange(0, 12)
            val ciphertext = packed.copyOfRange(12, packed.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(create = false), GCMParameterSpec(128, iv))
            json.decodeFromString<VendGuardRegistration>(cipher.doFinal(ciphertext).toString(Charsets.UTF_8))
        }.getOrNull() // Keystore may be temporarily unavailable after boot. Never erase on read.
    }

    fun clear() {
        preferences.edit().clear().apply()
    }

    private fun key(create: Boolean = true): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        check(create) { "Kunci registrasi belum tersedia" }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return generator.generateKey()
    }
}


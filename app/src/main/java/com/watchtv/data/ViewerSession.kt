package com.watchtv.data

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.spec.AlgorithmParameterSpec
import java.util.Calendar
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

// Not part of the preferences exported by SettingsTransfer. A missing key always requires a new login.
internal class ViewerSession(private val context: Context) {
    private val prefs = context.getSharedPreferences("viewer_session", Context.MODE_PRIVATE)
    private val alias = "watchtv.viewer.v1"

    @android.annotation.TargetApi(23)
    private fun key(store: KeyStore): SecretKey =
        store.getKey(alias, null) as? SecretKey ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }

    // Android 5.x has no symmetric AndroidKeyStore keys. Wrap a fresh AES key with a device RSA key.
    @Suppress("DEPRECATION")
    private fun legacyKey(store: KeyStore, editor: android.content.SharedPreferences.Editor?): SecretKey {
        val rsa = "$alias.rsa"
        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        if (editor == null) {
            cipher.init(Cipher.DECRYPT_MODE, store.getKey(rsa, null))
            return SecretKeySpec(cipher.doFinal(decode("wrapped")), "AES")
        }
        if (!store.containsAlias(rsa)) {
            val spec: AlgorithmParameterSpec = android.security.KeyPairGeneratorSpec.Builder(context)
                .setAlias(rsa).setKeySize(2048).setSerialNumber(java.math.BigInteger.ONE)
                .setSubject(javax.security.auth.x500.X500Principal("CN=WatchTV"))
                .setStartDate(java.util.Date()).setEndDate(Calendar.getInstance().apply { add(Calendar.YEAR, 20) }.time).build()
            KeyPairGenerator.getInstance("RSA", "AndroidKeyStore").apply { initialize(spec) }.generateKeyPair()
        }
        cipher.init(Cipher.ENCRYPT_MODE, store.getCertificate(rsa).publicKey)
        val secret = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        editor.putString("wrapped", Base64.encodeToString(cipher.doFinal(secret.encoded), Base64.NO_WRAP))
        return secret
    }

    private fun secret(editor: android.content.SharedPreferences.Editor? = null): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return if (Build.VERSION.SDK_INT >= 23) key(store) else legacyKey(store, editor)
    }
    private fun decode(name: String) = Base64.decode(requireNotNull(prefs.getString(name, null)), Base64.NO_WRAP)
    @Synchronized fun clear() = prefs.edit().clear().apply()
    @Synchronized fun save(origin: String, session: String): Boolean {
        clear()
        return runCatching {
            val editor = prefs.edit()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, secret(editor))
            cipher.updateAAD(origin.toByteArray())
            val encrypted = cipher.doFinal(session.toByteArray())
            editor.putString("iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
                .putString("cookie", Base64.encodeToString(encrypted, Base64.NO_WRAP)).commit()
        }.getOrDefault(false)
    }
    @Synchronized fun load(origin: String): String? {
        if (!prefs.contains("cookie")) return null
        return runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, decode("iv")))
            cipher.updateAAD(origin.toByteArray())
            String(cipher.doFinal(decode("cookie")))
        }.getOrNull()
    }
}
package io.github.makahar.donamail

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Accounts, encrypted with a key that never leaves the phone's Keystore. */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("donamail", Context.MODE_PRIVATE)

    fun accounts(): List<Account> = runCatching {
        val saved = prefs.getString("accounts", null) ?: return emptyList()
        val list = JSONArray(decrypt(saved))
        List(list.length()) { i -> list.getJSONObject(i).let { a ->
            Account(a.getString("address"), a.getString("name"), a.getString("password"),
                server(a.getJSONObject("imap")), server(a.getJSONObject("smtp")), a.optString("username"))
        } }
    }.getOrDefault(emptyList())        // the key is gone (phone reset): the account has to be added again

    fun save(accounts: List<Account>) {
        val list = JSONArray()
        accounts.forEach {
            list.put(JSONObject().put("address", it.address).put("name", it.name).put("password", it.password)
                .put("username", it.username).put("imap", json(it.imap)).put("smtp", json(it.smtp)))
        }
        prefs.edit().putString("accounts", encrypt(list.toString())).apply()
    }

    /** The newest message already announced, so a notification is shown once. */
    fun lastSeen(address: String) = prefs.getLong("seen:$address", -1)
    fun setLastSeen(address: String, uid: Long) = prefs.edit().putLong("seen:$address", uid).apply()
    fun forget(address: String) = prefs.edit().remove("seen:$address").apply()

    private fun server(o: JSONObject) = Server(o.getString("host"), o.getInt("port"), o.getString("security"))
    private fun json(s: Server) = JSONObject().put("host", s.host).put("port", s.port).put("security", s.security)

    private fun key(): SecretKey {
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keys.getKey("donamail", null) as SecretKey?)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder("donamail", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    private fun encrypt(text: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(cipher.iv + cipher.doFinal(text.toByteArray()), Base64.NO_WRAP)
    }

    private fun decrypt(saved: String): String {
        val data = Base64.decode(saved, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 0, 12))
        return cipher.doFinal(data, 12, data.size - 12).decodeToString()
    }
}

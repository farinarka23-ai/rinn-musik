package com.auvalys.music.feature.account

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.auvalys.music.AppGraph
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The YouTube Music sign-in. It is kept in its own private file ("yt_session"), encrypted with a key that never leaves
 * the phone's keystore, and is never part of a backup (DECISIONS 2): a restore on a new phone needs a new sign-in.
 */
object YtSession {
    @Serializable
    data class Data(
        val cookie: String,
        val visitorData: String? = null,
        /** As the page reported it ("<channel>||<user>"). */
        val dataSyncId: String? = null,
        val authUser: Int = 0,
        val name: String? = null,
        val email: String? = null,
        val handle: String? = null,
        val avatarUrl: String? = null,
    ) {
        /** "Signed in" everywhere means the stored cookie contains SAPISID. */
        val signedIn: Boolean get() = cookie.contains("SAPISID")

        /** Identifies the account and channel, so a changed account can be noticed (history merge). */
        val fingerprint: String get() = (dataSyncId ?: email ?: name ?: "").hashCode().toString()
    }

    private const val FILE = "yt_session"
    private const val KEY = "data"
    private const val KEY_ALIAS = "auvalys_yt_session"
    private val json = Json { ignoreUnknownKeys = true }

    private val _state = MutableStateFlow<Data?>(null)

    /** The current session (null = signed out). Updated by [save] and [clear]. */
    val state: StateFlow<Data?> = _state

    val current: Data? get() = _state.value

    val signedIn: Boolean get() = _state.value?.signedIn == true

    /** Reads the stored session once at start and hands it to the engine. A broken stored session signs out. */
    fun init(context: Context, graph: AppGraph) {
        val data =
            runCatching { read(context) }.getOrElse {
                android.util.Log.w("Auvalys", "stored YouTube session unreadable; signing out", it)
                wipe(context)
                null
            }?.takeIf { it.signedIn }
        _state.value = data
        applyTo(graph, data)
    }

    fun save(context: Context, graph: AppGraph, data: Data) {
        val plain = json.encodeToString(Data.serializer(), data)
        val sealed = encrypt(plain.toByteArray())
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY, sealed).apply()
        _state.value = data.takeIf { it.signedIn }
        applyTo(graph, _state.value)
    }

    /** Updates the shown account details without touching the secrets. */
    fun updateProfile(context: Context, graph: AppGraph, name: String?, email: String?, handle: String?, avatarUrl: String?) {
        val d = _state.value ?: return
        save(context, graph, d.copy(name = name ?: d.name, email = email ?: d.email, handle = handle ?: d.handle, avatarUrl = avatarUrl ?: d.avatarUrl))
    }

    fun clear(context: Context, graph: AppGraph) {
        wipe(context)
        _state.value = null
        applyTo(graph, null)
    }

    private fun wipe(context: Context) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().clear().apply()
    }

    private fun applyTo(graph: AppGraph, data: Data?) {
        val tube = graph.youtube.innerTube
        tube.cookie = data?.cookie
        tube.authUser = data?.authUser ?: 0
        tube.dataSyncId = data?.dataSyncId
    }

    private fun read(context: Context): Data? {
        val sealed = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, null) ?: return null
        return json.decodeFromString(Data.serializer(), String(decrypt(sealed)))
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return gen.generateKey()
    }

    private fun encrypt(plain: ByteArray): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val out = cipher.iv + cipher.doFinal(plain)
        return Base64.encodeToString(out, Base64.NO_WRAP)
    }

    private fun decrypt(sealed: String): ByteArray {
        val all = Base64.decode(sealed, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, all, 0, 12))
        return cipher.doFinal(all, 12, all.size - 12)
    }
}

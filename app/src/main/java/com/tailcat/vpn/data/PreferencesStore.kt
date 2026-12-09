package com.tailcat.vpn.data

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONArray
import java.io.File
import java.security.InvalidKeyException
import java.security.KeyStore
import java.security.KeyStoreException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface PreferencesStorage {
    var activeProfileId: String?
    var defaultMtu: Int
    var defaultDns: String
    var splitTunnelExcludedApps: Set<String>
    /**
     * ISO 3166-1 alpha-2 codes (upper case) of the countries whose IP ranges the
     * tunnel refuses to connect to. Applied when the tunnel starts; empty = off.
     */
    var blockedCountries: Set<String>
    var savedProfilesJson: String?
    var vpnWanted: Boolean
    /**
     * Debug diagnostics: failure banners carry a raw telemetry snapshot
     * (state, transport, health age, counters). Off by default; user-facing
     * messages stay short either way. Never gates routing or lockdown.
     */
    var debugMode: Boolean

    /** The saved profile array; a failure when one is stored but cannot be decrypted. */
    fun readSavedProfilesJson(): Result<String?> = Result.success(savedProfilesJson)

    /** The blocked countries, or null when a selection is stored but cannot be read. */
    fun readBlockedCountries(): Set<String>? = blockedCountries

    fun saveProfilesJson(json: String?): Boolean {
        savedProfilesJson = json
        return true
    }

    fun saveActiveProfileId(id: String?): Boolean {
        activeProfileId = id
        return true
    }
}

/** Only upper-case ISO 3166-1 alpha-2 shaped values are ever stored or read back as countries. */
private fun isCountryCode(value: String): Boolean =
    value.length == 2 && value.all { it in 'A'..'Z' }

/**
 * Copies an older preferences store and deletes it. A store that cannot be
 * read, or values that cannot be sealed, stay where they are for the next
 * start. Returns true once the old store is gone.
 */
internal fun migrateOldStore(
    read: () -> Map<String, Any?>,
    importMissing: (Map<String, Any?>) -> Boolean,
    delete: () -> Unit,
    onUnreadable: (Exception) -> Unit = {}
): Boolean {
    val old = try {
        read()
    } catch (e: Exception) {
        onUnreadable(e)
        return false
    }
    if (!importMissing(old)) return false
    delete()
    return true
}

/**
 * Preferences sealed with an AES-256-GCM key in the Android Keystore. If the
 * key is lost, values read as missing (the user pairs again) rather than
 * crashing the app at start, which the deprecated EncryptedSharedPreferences
 * did. Data from that store (1.2–1.4) and from the plaintext store before it
 * is migrated once and removed.
 */
class PreferencesStore internal constructor(
    context: Context,
    storeName: String,
    keyAlias: String,
    private val encryptedName: String,
    private val legacyName: String
) : PreferencesStorage {

    constructor(context: Context) : this(
        context, STORE_NAME, KEY_ALIAS, ENCRYPTED_PREFERENCES_NAME, LEGACY_PREFERENCES_NAME
    )

    private val store = SealedPreferences(
        SharedPreferencesBacking(context.getSharedPreferences(storeName, Context.MODE_PRIVATE)),
        KeystoreValueCipher(keyAlias)
    )

    init {
        migrate(context)
    }

    // Profile writes commit synchronously: with apply() a process killed right
    // after a delete could bring the deleted profile and its token back.
    override var activeProfileId: String?
        get() = store.getString(KEY_ACTIVE_PROFILE_ID)
        set(value) { store.putString(KEY_ACTIVE_PROFILE_ID, value, commit = true) }

    override fun saveActiveProfileId(id: String?): Boolean =
        store.putString(KEY_ACTIVE_PROFILE_ID, id, commit = true)

    override var defaultMtu: Int
        get() = store.getString(KEY_DEFAULT_MTU)?.toIntOrNull() ?: 1280
        set(value) { store.putString(KEY_DEFAULT_MTU, value.coerceIn(MIN_MTU, MAX_MTU).toString()) }

    override var defaultDns: String
        get() = store.getString(KEY_DEFAULT_DNS) ?: "1.1.1.1"
        set(value) { store.putString(KEY_DEFAULT_DNS, value) }

    override var splitTunnelExcludedApps: Set<String>
        get() = store.getString(KEY_SPLIT_TUNNEL_EXCLUDED)?.let { json ->
            runCatching {
                val array = JSONArray(json)
                (0 until array.length()).map { array.getString(it) }.toSet()
            }.getOrNull()
        } ?: emptySet()
        set(value) { store.putString(KEY_SPLIT_TUNNEL_EXCLUDED, SealedPreferences.encode(value)) }

    override var blockedCountries: Set<String>
        get() = readBlockedCountries() ?: emptySet()
        set(value) {
            store.putString(
                KEY_BLOCKED_COUNTRIES,
                SealedPreferences.encode(value.filter(::isCountryCode).toSet()),
                commit = true
            )
        }

    override fun readBlockedCountries(): Set<String>? = when (val read = store.read(KEY_BLOCKED_COUNTRIES)) {
        SealedPreferences.Read.Absent -> emptySet()
        SealedPreferences.Read.Unreadable -> null
        is SealedPreferences.Read.Value -> runCatching {
            val array = JSONArray(read.text)
            (0 until array.length()).map { array.getString(it) }.filter(::isCountryCode).toSet()
        }.getOrNull()
    }

    override var savedProfilesJson: String?
        get() = store.getString(KEY_SAVED_PROFILES)
        set(value) { store.putString(KEY_SAVED_PROFILES, value, commit = true) }

    override fun saveProfilesJson(json: String?): Boolean =
        store.putString(KEY_SAVED_PROFILES, json, commit = true)

    override fun readSavedProfilesJson(): Result<String?> = when (val read = store.read(KEY_SAVED_PROFILES)) {
        SealedPreferences.Read.Absent -> Result.success(null)
        SealedPreferences.Read.Unreadable -> Result.failure(IllegalStateException("Saved gateways cannot be decrypted"))
        is SealedPreferences.Read.Value -> Result.success(read.text)
    }

    // Only the newest intent matters, so an unreadable old value is replaced:
    // refusing a Disconnect here could restore the VPN later.
    override var vpnWanted: Boolean
        get() = store.getString(KEY_VPN_WANTED).toBoolean()
        set(value) {
            store.putString(KEY_VPN_WANTED, value.toString(), commit = true, overwriteUnreadable = true)
        }

    override var debugMode: Boolean
        get() = store.getString(KEY_DEBUG_MODE).toBoolean()
        set(value) { store.putString(KEY_DEBUG_MODE, value.toString()) }

    /**
     * Moves the plaintext store (before 1.2) and EncryptedSharedPreferences
     * (1.2–1.4) into this one, for keys it lacks, then deletes them. A file
     * that cannot be opened is kept and retried on the next start. Nothing
     * here is logged beyond the exception type: the values hold tokens.
     */
    private fun migrate(context: Context) {
        val legacy = context.getSharedPreferences(legacyName, Context.MODE_PRIVATE)
        if (legacy.all.isNotEmpty()) {
            migrateOldStore(
                read = { legacy.all },
                importMissing = store::importMissing,
                delete = { context.deleteSharedPreferences(legacyName) }
            )
        }

        val sharedPrefsDir = File(context.applicationInfo.dataDir, "shared_prefs")
        if (!File(sharedPrefsDir, "$encryptedName.xml").exists()) return
        migrateOldStore(
            read = {
                EncryptedSharedPreferences.create(
                    context,
                    encryptedName,
                    MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                ).all
            },
            importMissing = store::importMissing,
            delete = { context.deleteSharedPreferences(encryptedName) },
            onUnreadable = { e ->
                Log.w(TAG, "Previous encrypted preferences are unreadable (${e.javaClass.simpleName})")
            }
        )
    }

    companion object {
        private const val TAG = "PreferencesStore"
        private const val STORE_NAME = "tailcat_keystore_preferences"
        private const val KEY_ALIAS = "tailcat_preferences_v2"
        private const val LEGACY_PREFERENCES_NAME = "tailcat_preferences"
        private const val ENCRYPTED_PREFERENCES_NAME = "tailcat_secure_preferences"

        private const val KEY_ACTIVE_PROFILE_ID = "key_active_profile_id"
        private const val KEY_DEFAULT_MTU = "key_default_mtu"
        private const val KEY_DEFAULT_DNS = "key_default_dns"
        private const val KEY_SPLIT_TUNNEL_EXCLUDED = "key_split_tunnel_excluded"
        private const val KEY_BLOCKED_COUNTRIES = "key_blocked_countries"
        private const val KEY_SAVED_PROFILES = "key_saved_profiles"
        private const val KEY_VPN_WANTED = "key_vpn_wanted"
        private const val KEY_DEBUG_MODE = "key_debug_mode"

        private const val MIN_MTU = 1_280
        private const val MAX_MTU = 1_500
    }
}

private class SharedPreferencesBacking(private val prefs: SharedPreferences) : SealedPreferences.Backing {
    override fun get(key: String): String? = prefs.getString(key, null)

    override fun put(values: Map<String, String?>, commit: Boolean): Boolean {
        val editor = prefs.edit()
        values.forEach { (key, value) -> if (value == null) editor.remove(key) else editor.putString(key, value) }
        if (commit) return editor.commit()
        editor.apply()
        return true
    }

    override fun clear(): Boolean = prefs.edit().clear().commit()
}

/** AES-256-GCM with a non-exportable Android Keystore key; the IV is stored with each value. */
internal class KeystoreValueCipher(private val alias: String) : ValueCipher {
    @Volatile private var cachedKey: SecretKey? = null

    private fun keyStore(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    @Synchronized
    override fun hasKey(): Boolean {
        val exists = keyStore().containsAlias(alias)
        if (!exists) cachedKey = null
        return exists
    }

    /**
     * A key is generated only when the alias does not exist. If it exists but
     * cannot be loaded, generating would replace it and destroy every value.
     */
    @Synchronized
    private fun key(createIfAbsent: Boolean): SecretKey {
        cachedKey?.let { return it }
        val keyStore = keyStore()
        val key = if (keyStore.containsAlias(alias)) {
            keyStore.getKey(alias, null) as? SecretKey
                ?: throw KeyStoreException("The preferences key cannot be loaded")
        } else {
            if (!createIfAbsent) throw KeyStoreException("The preferences key does not exist")
            generateKey()
        }
        cachedKey = key
        return key
    }

    private fun generateKey(): SecretKey =
        KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE).run {
            init(
                KeyGenParameterSpec.Builder(
                    alias,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            generateKey()
        }

    @Synchronized
    private fun invalidateCachedKey() {
        cachedKey = null
    }

    override fun seal(key: String, plain: String): String {
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key(createIfAbsent = true))
            cipher.updateAAD(key.toByteArray())
            val sealed = cipher.iv + cipher.doFinal(plain.toByteArray())
            Base64.encodeToString(sealed, Base64.NO_WRAP)
        } catch (e: InvalidKeyException) {
            invalidateCachedKey()
            throw e
        } catch (e: KeyStoreException) {
            invalidateCachedKey()
            throw e
        }
    }

    override fun open(key: String, sealed: String): String {
        val raw = Base64.decode(sealed, Base64.NO_WRAP)
        require(raw.size > IV_BYTES) { "sealed value is too short" }
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(createIfAbsent = false), GCMParameterSpec(128, raw, 0, IV_BYTES))
            cipher.updateAAD(key.toByteArray())
            String(cipher.doFinal(raw, IV_BYTES, raw.size - IV_BYTES))
        } catch (e: InvalidKeyException) {
            invalidateCachedKey()
            throw e
        } catch (e: KeyStoreException) {
            invalidateCachedKey()
            throw e
        }
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
    }
}

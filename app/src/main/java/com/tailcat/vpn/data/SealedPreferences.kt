package com.tailcat.vpn.data

import org.json.JSONArray

/** Encrypts one preference value; [key] is bound to the ciphertext. */
internal interface ValueCipher {
    fun seal(key: String, plain: String): String
    fun open(key: String, sealed: String): String

    /** False only when the encryption key truly does not exist. */
    fun hasKey(): Boolean = true
}

/**
 * String preferences encrypted value by value. A value that cannot be
 * decrypted reads as missing instead of crashing the app, but it is not the
 * same as an absent one: while its key still exists the failure may pass, so
 * the read is not cached and the value is not overwritten. Only when the key
 * itself is gone is a stored value lost for good. A value that cannot be
 * encrypted is not written: tokens never fall back to plaintext.
 */
internal class SealedPreferences(
    private val backing: Backing,
    private val cipher: ValueCipher
) {
    /** Where sealed values are stored (a SharedPreferences file on Android). */
    interface Backing {
        fun get(key: String): String?
        /** Applies every entry (null removes it); returns false if [commit] failed. */
        fun put(values: Map<String, String?>, commit: Boolean): Boolean
        /** Removes every value; returns false if that could not be committed. */
        fun clear(): Boolean
    }

    sealed interface Read {
        /** Not a data class: the value can be a token. */
        class Value(val text: String) : Read
        data object Absent : Read
        /** Stored, but it cannot be decrypted right now. */
        data object Unreadable : Read
    }

    // Decrypted and absent values, so a read does not reach the Keystore every
    // time. A failed decryption is never cached.
    private val lock = Any()
    private val cache = HashMap<String, Any>()

    fun read(key: String): Read = synchronized(lock) { readLocked(key) }

    fun getString(key: String): String? = (read(key) as? Read.Value)?.text

    /**
     * Returns false when the value could not be encrypted or committed, or
     * when it would replace a value that cannot be read. [overwriteUnreadable]
     * is only for flags whose newest value is all that matters.
     */
    fun putString(
        key: String,
        value: String?,
        commit: Boolean = false,
        overwriteUnreadable: Boolean = false
    ): Boolean = synchronized(lock) {
        putAllLocked(mapOf(key to value), commit, overwriteUnreadable)
    }

    /**
     * Copies [values] (typed values from an older preferences file) for keys
     * that hold nothing yet, in one commit.
     */
    fun importMissing(values: Map<String, Any?>): Boolean = synchronized(lock) {
        if (!dropLostValuesLocked()) return false
        val missing = values.filterKeys { backing.get(it) == null }
            .mapValues { (_, value) -> encode(value) }
            .filterValues { it != null }
        missing.isEmpty() || putAllLocked(missing, commit = true, overwriteUnreadable = false)
    }

    private fun readLocked(key: String): Read {
        cache[key]?.let { return if (it is String) Read.Value(it) else Read.Absent }
        val sealed = backing.get(key)
        if (sealed == null) {
            cache[key] = MISSING
            return Read.Absent
        }
        val plain = runCatching { cipher.open(key, sealed) }.getOrNull()
        if (plain != null) {
            cache[key] = plain
            return Read.Value(plain)
        }
        return if (keyIsGone()) Read.Absent else Read.Unreadable
    }

    private fun keyIsGone(): Boolean = runCatching { !cipher.hasKey() }.getOrDefault(false)

    /**
     * With the key gone nothing stored can ever be decrypted again. Drop it
     * before a new key is made, or those values would look merely unreadable
     * and block their own replacement.
     */
    private fun dropLostValuesLocked(): Boolean {
        if (!keyIsGone()) return true
        if (!backing.clear()) return false
        cache.clear()
        return true
    }

    private fun putAllLocked(
        values: Map<String, String?>,
        commit: Boolean,
        overwriteUnreadable: Boolean
    ): Boolean {
        if (!dropLostValuesLocked()) return false
        if (!overwriteUnreadable && values.keys.any { readLocked(it) == Read.Unreadable }) return false
        val sealed = values.mapValues { (key, value) ->
            value?.let { runCatching { cipher.seal(key, it) }.getOrNull() ?: return false }
        }
        if (!backing.put(sealed, commit)) return false
        values.forEach { (key, value) -> cache[key] = value ?: MISSING }
        return true
    }

    companion object {
        private val MISSING = Any()

        /** How typed values from an older store are kept as strings. */
        fun encode(value: Any?): String? = when (value) {
            null -> null
            is Set<*> -> JSONArray(value.filterIsInstance<String>().sorted()).toString()
            else -> value.toString()
        }
    }
}

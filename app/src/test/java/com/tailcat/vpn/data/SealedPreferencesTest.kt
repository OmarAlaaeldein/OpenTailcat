package com.tailcat.vpn.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SealedPreferencesTest {

    private class MapBacking : SealedPreferences.Backing {
        val values = mutableMapOf<String, String>()
        var commitResult = true

        override fun get(key: String): String? = values[key]

        override fun put(values: Map<String, String?>, commit: Boolean): Boolean {
            if (commit && !commitResult) return false
            values.forEach { (key, value) ->
                if (value == null) this.values.remove(key) else this.values[key] = value
            }
            return true
        }

        override fun clear(): Boolean {
            if (!commitResult) return false
            values.clear()
            return true
        }
    }

    /** Reversible stand-in for the Keystore; [broken] makes every call fail. */
    private class FakeCipher : ValueCipher {
        var broken = false
        /** Decryption fails while sealing still works: the dangerous half. */
        var openBroken = false
        var keyExists = true

        override fun hasKey(): Boolean = keyExists

        override fun seal(key: String, plain: String): String {
            check(!broken) { "keystore unavailable" }
            keyExists = true // sealing creates a missing key
            return "$key|${plain.reversed()}"
        }

        override fun open(key: String, sealed: String): String {
            check(!broken && !openBroken && keyExists) { "keystore unavailable" }
            val (boundKey, body) = sealed.split("|", limit = 2)
            check(boundKey == key) { "value belongs to another key" }
            return body.reversed()
        }
    }

    @Test
    fun valuesAreStoredSealedAndReadBack() {
        val backing = MapBacking()
        val prefs = SealedPreferences(backing, FakeCipher())

        assertTrue(prefs.putString("token", "tcSECRET", commit = true))
        assertEquals("token|TERCESct", backing.values["token"])
        assertEquals("tcSECRET", SealedPreferences(backing, FakeCipher()).getString("token"))

        assertTrue(prefs.putString("token", null))
        assertNull(backing.values["token"])
        assertNull(prefs.getString("token"))
    }

    @Test
    fun anUndecryptableValueReadsAsMissing() {
        val backing = MapBacking()
        SealedPreferences(backing, FakeCipher()).putString("profiles", "[...]")
        val cipher = FakeCipher().apply { broken = true }

        assertNull(SealedPreferences(backing, cipher).getString("profiles"))
        // A value moved under another key does not decrypt either.
        backing.values["other"] = backing.values.getValue("profiles")
        assertNull(SealedPreferences(backing, FakeCipher()).getString("other"))
    }

    @Test
    fun aValueThatCannotBeEncryptedIsNeverWrittenInPlaintext() {
        val backing = MapBacking()
        val cipher = FakeCipher()
        val prefs = SealedPreferences(backing, cipher)
        prefs.putString("token", "old")
        cipher.broken = true

        assertFalse(prefs.putString("token", "tcSECRET"))
        assertEquals("token|dlo", backing.values["token"])
        assertEquals("old", prefs.getString("token"))
    }

    @Test
    fun aFailedCommitDoesNotChangeTheCachedValue() {
        val backing = MapBacking()
        val prefs = SealedPreferences(backing, FakeCipher())
        prefs.putString("active", "a", commit = true)
        backing.commitResult = false

        assertFalse(prefs.putString("active", "b", commit = true))
        assertEquals("a", prefs.getString("active"))
    }

    @Test
    fun importMissingKeepsNewerValuesAndEncodesTypes() {
        val backing = MapBacking()
        val prefs = SealedPreferences(backing, FakeCipher())
        prefs.putString("key_default_dns", "9.9.9.9")

        assertTrue(
            prefs.importMissing(
                mapOf(
                    "key_default_dns" to "1.1.1.1",
                    "key_vpn_wanted" to true,
                    "key_default_mtu" to 1400,
                    "key_split_tunnel_excluded" to setOf("b.app", "a.app")
                )
            )
        )
        assertEquals("9.9.9.9", prefs.getString("key_default_dns"))
        assertEquals("true", prefs.getString("key_vpn_wanted"))
        assertEquals("1400", prefs.getString("key_default_mtu"))
        assertEquals("[\"a.app\",\"b.app\"]", prefs.getString("key_split_tunnel_excluded"))
    }

    @Test
    fun aFailedReadIsNotCached() {
        val backing = MapBacking()
        SealedPreferences(backing, FakeCipher()).putString("profiles", "[1]")
        val cipher = FakeCipher().apply { openBroken = true }
        val prefs = SealedPreferences(backing, cipher)

        assertEquals(SealedPreferences.Read.Unreadable, prefs.read("profiles"))
        cipher.openBroken = false

        assertEquals("[1]", prefs.getString("profiles"))
        assertEquals(SealedPreferences.Read.Absent, prefs.read("never written"))
    }

    @Test
    fun anUnreadableValueIsNeverOverwritten() {
        val backing = MapBacking()
        SealedPreferences(backing, FakeCipher()).putString("profiles", "[1]")
        val stored = backing.values.getValue("profiles")
        val prefs = SealedPreferences(backing, FakeCipher().apply { openBroken = true })

        assertFalse(prefs.putString("profiles", "[]", commit = true))
        assertFalse(prefs.putString("profiles", null, commit = true))
        assertEquals(stored, backing.values["profiles"])
        // Other keys, and flags that only need their newest value, still write.
        assertTrue(prefs.putString("active", "a", commit = true))
        assertTrue(prefs.putString("profiles", "[2]", commit = true, overwriteUnreadable = true))
    }

    @Test
    fun valuesOfAKeyThatNoLongerExistsAreLostAndReplaceable() {
        val backing = MapBacking()
        SealedPreferences(backing, FakeCipher()).apply {
            putString("profiles", "[1]")
            putString("countries", "[\"CN\"]")
        }
        val cipher = FakeCipher().apply { keyExists = false }
        val prefs = SealedPreferences(backing, cipher)

        assertEquals(SealedPreferences.Read.Absent, prefs.read("profiles"))
        assertTrue(prefs.putString("profiles", "[2]", commit = true))

        // The rest of the old key's values went with it, so none stays stuck as
        // "unreadable" once the new key exists.
        assertEquals(setOf("profiles"), backing.values.keys)
        assertEquals(SealedPreferences.Read.Absent, prefs.read("countries"))
    }

    @Test
    fun anOldStoreIsDeletedOnlyAfterItWasImported() {
        var deleted = 0
        val delete = { deleted++; Unit }

        assertFalse(migrateOldStore({ error("cannot open") }, { true }, delete))
        assertFalse(migrateOldStore({ mapOf("a" to "b") }, { false }, delete))
        assertEquals("kept for the next start", 0, deleted)

        assertTrue(migrateOldStore({ mapOf("a" to "b") }, { true }, delete))
        assertEquals(1, deleted)
    }
}

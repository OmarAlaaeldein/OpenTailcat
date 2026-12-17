package com.tailcat.vpn.data

import com.tailcat.vpn.R
import com.tailcat.vpn.core.dns.DnsValidationResult
import com.tailcat.vpn.core.dns.DnsValidator
import com.tailcat.vpn.core.model.DnsPolicy
import com.tailcat.vpn.ui.text.UiTextException
import com.tailcat.vpn.ui.text.uiText
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class FakePreferencesStorage : PreferencesStorage {
    override var activeProfileId: String? = null
    override var defaultMtu: Int = 1280
    override var defaultDns: String = "1.1.1.1"
    override var splitTunnelExcludedApps: Set<String> = emptySet()
    override var blockedCountries: Set<String> = emptySet()
    override var savedProfilesJson: String? = null
    override var vpnWanted: Boolean = false
    override var debugMode: Boolean = false
}

class ProfileRepositoryTest {

    private lateinit var fakeStorage: FakePreferencesStorage
    private lateinit var repository: ProfileRepository

    // Pinned official token vector from test corpus (official_valid_short)
    private val validOfficialToken = "tco2FwWCAHo3y8FCCTyLdV3BsQ6Gy0JjdK0WqoU-0L38CyuG0cfGFrWCBYaa_0UFSXMsuq7V5d-bMKbaMcsOV0K61a1KGnaPGme2FpGQEu"

    @Before
    fun setUp() {
        fakeStorage = FakePreferencesStorage()
        repository = ProfileRepository(fakeStorage)
    }

    @Test
    fun rePairingTheSameGatewayKeepsItsNameAndMtu() {
        val first = repository.addOrUpdateFromToken("Home exit", validOfficialToken).getOrThrow()
        fakeStorage.defaultMtu = 1400 // a later default must not rewrite the saved profile

        val again = repository.addOrUpdateFromToken("", validOfficialToken).getOrThrow()

        assertEquals(first.id, again.id)
        assertEquals("Home exit", again.name)
        assertEquals(first.mtu, again.mtu)
        assertEquals(1, repository.profiles.value.size)
    }

    @Test
    fun testAddProfileWithValidDnsAndPolicy() {
        val result = repository.addOrUpdateFromToken(
            name = "Test Gateway",
            rawToken = validOfficialToken,
            customDns = "9.9.9.9",
            dnsPolicy = DnsPolicy.PROFILE_RESOLVER
        )

        assertTrue("Expected profile addition to succeed", result.isSuccess)
        val profile = result.getOrNull()
        assertNotNull(profile)
        assertEquals("9.9.9.9", profile!!.customDns)
        assertEquals(DnsPolicy.PROFILE_RESOLVER, profile.dnsPolicy)
        assertEquals("Test Gateway", profile.name)

        // Verify active profile
        assertEquals(profile.id, repository.activeProfile.value?.id)
        assertEquals(profile.id, fakeStorage.activeProfileId)

        // Verify JSON persistence
        assertNotNull(fakeStorage.savedProfilesJson)
        val array = JSONArray(fakeStorage.savedProfilesJson)
        assertEquals(1, array.length())
        val savedObj = array.getJSONObject(0)
        assertEquals("9.9.9.9", savedObj.getString("customDns"))
        assertEquals("PROFILE_RESOLVER", savedObj.getString("dnsPolicy"))
    }

    @Test
    fun testAddProfileWithForcedResolverPolicy() {
        val result = repository.addOrUpdateFromToken(
            name = "Forced Gateway",
            rawToken = validOfficialToken,
            customDns = "8.8.8.8",
            dnsPolicy = DnsPolicy.FORCED_RESOLVER
        )

        assertTrue(result.isSuccess)
        val profile = result.getOrNull()!!
        assertEquals("8.8.8.8", profile.customDns)
        assertEquals(DnsPolicy.FORCED_RESOLVER, profile.dnsPolicy)
    }

    @Test
    fun testAddProfileWithInvalidDnsFails() {
        val invalidIps = listOf(
            "not-an-ip",
            "999.999.999.999",
            "127.0.0.1", // loopback rejected
            "255.255.255.255", // broadcast rejected
            "",
            "dns.google.com"
        )

        for (invalid in invalidIps) {
            val result = repository.addOrUpdateFromToken(
                name = "Bad DNS Gateway",
                rawToken = validOfficialToken,
                customDns = invalid
            )
            assertFalse("Expected DNS '$invalid' to be rejected", result.isSuccess)
            val error = result.exceptionOrNull()
            assertNotNull(error)
            // The user sees "Invalid DNS resolver: <the validator's reason>".
            val reason = (DnsValidator.validate(invalid) as DnsValidationResult.Invalid).reason
            assertEquals(
                "Error for '$invalid' should name the invalid DNS resolver",
                uiText(R.string.profile_invalid_dns, reason),
                (error as UiTextException).text
            )
        }
    }

    @Test
    fun testUpdateProfileDns() {
        val addResult = repository.addOrUpdateFromToken(
            name = "Mutable DNS Gateway",
            rawToken = validOfficialToken,
            customDns = "1.1.1.1"
        )
        assertTrue(addResult.isSuccess)
        val profile = addResult.getOrNull()!!

        // Update with valid Quad9 IPv6
        val updateResult = repository.updateProfileDns(
            profileId = profile.id,
            customDns = "2620:fe::fe",
            dnsPolicy = DnsPolicy.FORCED_RESOLVER
        )
        assertTrue(updateResult.isSuccess)
        val updated = updateResult.getOrNull()!!
        assertEquals("2620:fe::fe", updated.customDns)
        assertEquals(DnsPolicy.FORCED_RESOLVER, updated.dnsPolicy)

        // Attempt update with invalid IP fails
        val badUpdate = repository.updateProfileDns(
            profileId = profile.id,
            customDns = "invalid-dns",
            dnsPolicy = DnsPolicy.PROFILE_RESOLVER
        )
        assertFalse(badUpdate.isSuccess)
        assertEquals(
            uiText(R.string.profile_invalid_dns, uiText(R.string.dns_err_domain)),
            (badUpdate.exceptionOrNull() as UiTextException).text
        )

        val missing = repository.updateProfileDns("no-such-id", "1.1.1.1", DnsPolicy.PROFILE_RESOLVER)
        assertEquals(uiText(R.string.profile_not_found), (missing.exceptionOrNull() as UiTextException).text)
    }

    @Test
    fun rejectedTokensReportTheValidatorsReason() {
        val empty = repository.addOrUpdateFromToken("Empty", "")
        assertEquals(uiText(R.string.profile_token_empty), (empty.exceptionOrNull() as UiTextException).text)

        val badPrefix = repository.addOrUpdateFromToken("Bad", "TCabc")
        assertEquals(uiText(R.string.token_err_prefix), (badPrefix.exceptionOrNull() as UiTextException).text)
        assertTrue(repository.profiles.value.isEmpty())
    }

    @Test
    fun testLoadProfilesWithFallbackForCorruptDns() {
        val savedArray = JSONArray().apply {
            put(JSONObject().apply {
                put("id", "profile-1")
                put("name", "Corrupt DNS Gateway")
                put("token", validOfficialToken)
                put("serverPublicKey", "aabbcc")
                put("customDns", "malformed-ip-address")
                put("dnsPolicy", "UNKNOWN_POLICY")
                put("mtu", 1280)
                put("isDefault", true)
                put("createdAt", 1000L)
            })
        }
        fakeStorage.savedProfilesJson = savedArray.toString()

        val reloadedRepo = ProfileRepository(fakeStorage)
        val profiles = reloadedRepo.profiles.value
        assertEquals(1, profiles.size)
        val p = profiles[0]
        // Malformed IP in storage falls back to safe 1.1.1.1
        assertEquals("1.1.1.1", p.customDns)
        // Unknown policy falls back to PROFILE_RESOLVER
        assertEquals(DnsPolicy.PROFILE_RESOLVER, p.dnsPolicy)
    }

    @Test
    fun testLoadProfilesMigratesRemovedGatewayResolverToProfile() {
        val savedArray = JSONArray().apply {
            put(JSONObject().apply {
                put("id", "profile-gateway")
                put("name", "Legacy Gateway Resolver")
                put("token", validOfficialToken)
                put("serverPublicKey", "ddeeff")
                put("customDns", "1.1.1.1")
                put("dnsPolicy", "GATEWAY_RESOLVER")
                put("mtu", 1280)
                put("isDefault", true)
                put("createdAt", 2000L)
            })
        }
        fakeStorage.savedProfilesJson = savedArray.toString()

        val reloadedRepo = ProfileRepository(fakeStorage)
        val profiles = reloadedRepo.profiles.value
        assertEquals(1, profiles.size)
        // Removed GATEWAY_RESOLVER option migrates safely to PROFILE_RESOLVER
        assertEquals(DnsPolicy.PROFILE_RESOLVER, profiles[0].dnsPolicy)
    }

    @Test
    fun oneCorruptSavedProfileDoesNotDropTheOthers() {
        fun entry(id: String, isDefault: Boolean = false) = JSONObject().apply {
            put("id", id)
            put("name", "Gateway $id")
            put("token", validOfficialToken)
            put("serverPublicKey", "aa$id")
            put("customDns", "1.1.1.1")
            put("dnsPolicy", "PROFILE_RESOLVER")
            put("mtu", 1280)
            put("isDefault", isDefault)
            put("createdAt", 1000L)
        }
        val savedArray = JSONArray().apply {
            put(entry("first"))
            put("not an object")
            put(entry("missing-token").apply { remove("token") })
            put(entry("bad-region").apply { put("derpRegionId", "abc") })
            put(entry("second", isDefault = true))
        }
        fakeStorage.savedProfilesJson = savedArray.toString()
        fakeStorage.activeProfileId = "missing-token"

        val reloadedRepo = ProfileRepository(fakeStorage)

        assertEquals(listOf("first", "second"), reloadedRepo.profiles.value.map { it.id })
        // The saved active profile was dropped, so the default one is active.
        assertEquals("second", reloadedRepo.activeProfile.value?.id)
    }

    @Test
    fun unreadableSavedProfilesYieldNoProfiles() {
        fakeStorage.savedProfilesJson = "[{\"id\":"

        val reloadedRepo = ProfileRepository(fakeStorage)

        assertTrue(reloadedRepo.profiles.value.isEmpty())
        assertEquals(null, reloadedRepo.activeProfile.value)
    }

    @Test
    fun deleteLastProfileClearsActiveProfileId() {
        val added = repository.addOrUpdateFromToken("Only Gateway", validOfficialToken).getOrThrow()
        assertEquals(added.id, fakeStorage.activeProfileId)

        repository.deleteProfile(added.id)

        assertTrue(repository.profiles.value.isEmpty())
        assertEquals(null, repository.activeProfile.value)
        assertEquals(null, fakeStorage.activeProfileId)
    }

    @Test
    fun aSelectionThatCannotBeSavedIsReportedAndNotApplied() {
        val backing = FakePreferencesStorage()
        var failSelection = false
        val storage = object : PreferencesStorage by backing {
            override fun saveActiveProfileId(id: String?): Boolean =
                if (failSelection) false else backing.saveActiveProfileId(id)
        }
        val repo = ProfileRepository(storage)
        val first = repo.addOrUpdateFromToken("Only", validOfficialToken).getOrThrow()
        val other = first.copy(id = "other", serverPublicKey = "bb", name = "Other")
        backing.savedProfilesJson = JSONArray(backing.savedProfilesJson).put(
            JSONObject().apply {
                put("id", other.id)
                put("name", other.name)
                put("token", other.token)
                put("serverPublicKey", other.serverPublicKey)
            }
        ).toString()
        val reloaded = ProfileRepository(storage)
        failSelection = true

        assertFalse(reloaded.setActiveProfile(reloaded.profiles.value.last()))
        assertEquals(first.id, reloaded.activeProfile.value?.id)

        // Re-pairing the active gateway needs no new selection and still succeeds.
        val again = reloaded.addOrUpdateFromToken("Renamed", validOfficialToken)
        assertTrue(again.isSuccess)
        assertEquals("Renamed", reloaded.activeProfile.value?.name)
    }

    @Test
    fun pairingANewGatewayThatCannotBeSelectedFails() {
        val storage = object : PreferencesStorage by FakePreferencesStorage() {
            override fun saveActiveProfileId(id: String?): Boolean = false
        }
        val repo = ProfileRepository(storage)

        val result = repo.addOrUpdateFromToken("Unselectable", validOfficialToken)

        assertTrue(result.isFailure)
        assertEquals(uiText(R.string.profile_select_failed), (result.exceptionOrNull() as UiTextException).text)
        assertEquals(null, repo.activeProfile.value)
        assertEquals(1, repo.profiles.value.size)
    }

    @Test
    fun rePairingKeepsTheProfilesDnsSettings() {
        val first = repository.addOrUpdateFromToken(
            "Home", validOfficialToken, customDns = "9.9.9.9", dnsPolicy = DnsPolicy.FORCED_RESOLVER
        ).getOrThrow()

        // The pairing dialog sends its defaults again.
        val again = repository.addOrUpdateFromToken("", validOfficialToken).getOrThrow()

        assertEquals(first.id, again.id)
        assertEquals("9.9.9.9", again.customDns)
        assertEquals(DnsPolicy.FORCED_RESOLVER, again.dnsPolicy)
    }

    @Test
    fun unreadableStoredProfilesAreNeverOverwritten() {
        val backing = FakePreferencesStorage()
        ProfileRepository(backing).addOrUpdateFromToken("Kept", validOfficialToken).getOrThrow()
        val stored = backing.savedProfilesJson
        var readable = false
        var writes = 0
        val storage = object : PreferencesStorage by backing {
            override fun readSavedProfilesJson(): Result<String?> =
                if (readable) Result.success(backing.savedProfilesJson)
                else Result.failure(IllegalStateException("keystore unavailable"))

            override fun saveProfilesJson(json: String?): Boolean {
                writes++
                return backing.saveProfilesJson(json)
            }
        }
        val repo = ProfileRepository(storage)

        assertTrue(repo.profiles.value.isEmpty())
        val refused = repo.addOrUpdateFromToken("Replacement", validOfficialToken)
        assertEquals(ProfileRepository.UNREADABLE_TEXT, (refused.exceptionOrNull() as UiTextException).text)
        assertEquals(uiText(R.string.profile_unreadable), ProfileRepository.UNREADABLE_TEXT)
        repo.deleteProfile("anything")
        assertEquals(0, writes)
        assertEquals(stored, backing.savedProfilesJson)

        // Once the Keystore answers again the stored gateways come back first.
        readable = true
        assertTrue(repo.reloadIfUnreadable())
        assertEquals(listOf("Kept"), repo.profiles.value.map { it.name })
        assertEquals("Kept", repo.activeProfile.value?.name)
    }

    @Test
    fun deletingTheLastProfileStoresAnEmptyListNotNothing() {
        val added = repository.addOrUpdateFromToken("Only", validOfficialToken).getOrThrow()

        repository.deleteProfile(added.id)

        assertEquals("[]", fakeStorage.savedProfilesJson)
        assertTrue(ProfileRepository(fakeStorage).profiles.value.isEmpty())
    }

    @Test
    fun writeFailureDoesNotMutateInMemoryProfiles() {
        val failingStorage = object : PreferencesStorage by FakePreferencesStorage() {
            override fun saveProfilesJson(json: String?): Boolean = false
        }
        val repo = ProfileRepository(failingStorage)
        val result = repo.addOrUpdateFromToken("Failing Store", validOfficialToken)
        assertTrue(result.isFailure)
        assertEquals(uiText(R.string.profile_save_failed), (result.exceptionOrNull() as UiTextException).text)
        assertTrue(repo.profiles.value.isEmpty())
    }
}

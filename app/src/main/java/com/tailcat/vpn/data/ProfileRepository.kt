package com.tailcat.vpn.data

import com.tailcat.vpn.R
import com.tailcat.vpn.core.dns.DnsValidationResult
import com.tailcat.vpn.core.dns.DnsValidator
import com.tailcat.vpn.core.model.DnsPolicy
import com.tailcat.vpn.core.model.GatewayProfile
import com.tailcat.vpn.core.token.TokenParser
import com.tailcat.vpn.core.token.TokenValidationState
import com.tailcat.vpn.ui.text.UiText
import com.tailcat.vpn.ui.text.UiTextException
import com.tailcat.vpn.ui.text.uiText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

class ProfileRepository(private val preferencesStore: PreferencesStorage) {

    private val _profiles = MutableStateFlow<List<GatewayProfile>>(emptyList())
    val profiles: StateFlow<List<GatewayProfile>> = _profiles.asStateFlow()

    private val _activeProfile = MutableStateFlow<GatewayProfile?>(null)
    val activeProfile: StateFlow<GatewayProfile?> = _activeProfile.asStateFlow()

    /** True while the saved profiles exist but could not be decrypted. */
    private var unreadable = false

    init {
        loadProfiles()
    }

    /**
     * Retries a load that could not decrypt. While it stays false nothing may
     * be saved: writing the in-memory list would replace the stored gateways.
     */
    @Synchronized
    fun reloadIfUnreadable(): Boolean {
        if (unreadable) loadProfiles()
        return !unreadable
    }

    private fun loadProfiles() {
        val json = preferencesStore.readSavedProfilesJson().getOrElse {
            unreadable = true
            return
        }
        unreadable = false
        val list = parseProfiles(json)
        _profiles.value = list

        val activeId = preferencesStore.activeProfileId
        val active = list.find { it.id == activeId } ?: list.find { it.isDefault } ?: list.firstOrNull()
        _activeProfile.value = active
    }

    /**
     * Each saved entry is parsed on its own, so a corrupt entry drops only
     * itself. An unreadable array yields no profiles. Nothing is logged:
     * entries hold tokens.
     */
    private fun parseProfiles(json: String?): List<GatewayProfile> {
        if (json.isNullOrBlank()) return emptyList()
        val array = try {
            JSONArray(json)
        } catch (e: Exception) {
            return emptyList()
        }
        return (0 until array.length()).mapNotNull { i ->
            try {
                parseProfile(array.getJSONObject(i))
            } catch (e: Exception) {
                null
            }
        }
    }

    private fun parseProfile(obj: JSONObject): GatewayProfile {
        val rawDns = obj.optString("customDns", "1.1.1.1")
        val validatedDns = if (DnsValidator.isValid(rawDns)) rawDns else "1.1.1.1"
        val policy = DnsPolicy.fromString(obj.optString("dnsPolicy", DnsPolicy.PROFILE_RESOLVER.name))

        return GatewayProfile(
            id = obj.getString("id"),
            name = obj.getString("name"),
            token = obj.getString("token"),
            serverPublicKey = obj.getString("serverPublicKey"),
            derpRegionId = if (obj.has("derpRegionId") && !obj.isNull("derpRegionId")) obj.getInt("derpRegionId") else null,
            customDns = validatedDns,
            dnsPolicy = policy,
            mtu = obj.optInt("mtu", 1280).coerceIn(1280, 1500),
            isDefault = obj.optBoolean("isDefault", false),
            createdAt = obj.optLong("createdAt", System.currentTimeMillis())
        )
    }

    private fun saveProfiles(list: List<GatewayProfile>): Boolean {
        // An empty list is stored, not removed, so a migration retried on a
        // later start cannot bring deleted gateways back.
        val array = JSONArray()
        for (p in list) {
            val obj = JSONObject().apply {
                put("id", p.id)
                put("name", p.name)
                put("token", p.token)
                put("serverPublicKey", p.serverPublicKey)
                put("derpRegionId", p.derpRegionId)
                put("customDns", p.customDns)
                put("dnsPolicy", p.dnsPolicy.name)
                put("mtu", p.mtu)
                put("isDefault", p.isDefault)
                put("createdAt", p.createdAt)
            }
            array.put(obj)
        }
        return preferencesStore.saveProfilesJson(array.toString())
    }

    fun addOrUpdateFromToken(
        name: String,
        rawToken: String,
        customDns: String = "1.1.1.1",
        dnsPolicy: DnsPolicy = DnsPolicy.PROFILE_RESOLVER
    ): Result<GatewayProfile> {
        if (!reloadIfUnreadable()) return Result.failure(UiTextException(UNREADABLE_TEXT))
        val dnsValidation = DnsValidator.validate(customDns)
        if (dnsValidation !is DnsValidationResult.Valid) {
            val reason = (dnsValidation as DnsValidationResult.Invalid).reason
            return Result.failure(UiTextException(uiText(R.string.profile_invalid_dns, reason)))
        }

        val validation = TokenParser.validate(rawToken)
        if (validation !is TokenValidationState.Valid) {
            val message = when (validation) {
                is TokenValidationState.Expired -> uiText(R.string.profile_token_expired_on, validation.expiredDate)
                is TokenValidationState.LegacyReissueRequired -> uiText(R.string.profile_token_legacy)
                is TokenValidationState.Invalid -> validation.reason
                TokenValidationState.Empty -> uiText(R.string.profile_token_empty)
                is TokenValidationState.Valid -> error("unreachable")
            }
            return Result.failure(UiTextException(message))
        }

        val tokenData = validation.parsed
        val existing = _profiles.value.find { it.serverPublicKey == tokenData.serverPublicKeyHex }

        // Re-pairing the same gateway (e.g. a refreshed token) keeps its name,
        // MTU and DNS settings; DNS stays editable in Settings.
        val profile = GatewayProfile(
            id = existing?.id ?: UUID.randomUUID().toString(),
            // The default name is stored with the profile and shown like a
            // user-typed name, so it is data, not translated display text.
            name = name.ifBlank { existing?.name ?: "Gateway-${tokenData.serverPublicKeyHex.take(6)}" },
            token = tokenData.rawToken,
            serverPublicKey = tokenData.serverPublicKeyHex,
            derpRegionId = tokenData.derpRegionId,
            customDns = existing?.customDns ?: dnsValidation.ip,
            dnsPolicy = existing?.dnsPolicy ?: dnsPolicy,
            mtu = existing?.mtu ?: preferencesStore.defaultMtu,
            isDefault = existing?.isDefault ?: _profiles.value.isEmpty(),
            createdAt = existing?.createdAt ?: System.currentTimeMillis()
        )

        val updatedList = _profiles.value.filter { it.id != profile.id } + profile
        if (!saveProfiles(updatedList)) {
            return Result.failure(UiTextException(uiText(R.string.profile_save_failed)))
        }
        _profiles.value = updatedList

        // Always activate the newly paired or updated profile immediately. The
        // active profile's id is already stored, so refreshing it cannot fail.
        if (_activeProfile.value?.id == profile.id) {
            _activeProfile.value = profile
        } else if (!setActiveProfile(profile)) {
            return Result.failure(UiTextException(uiText(R.string.profile_select_failed)))
        }

        return Result.success(profile)
    }

    fun updateProfileDns(
        profileId: String,
        customDns: String,
        dnsPolicy: DnsPolicy
    ): Result<GatewayProfile> {
        if (!reloadIfUnreadable()) return Result.failure(UiTextException(UNREADABLE_TEXT))
        val existing = _profiles.value.find { it.id == profileId }
            ?: return Result.failure(UiTextException(uiText(R.string.profile_not_found)))

        val dnsValidation = DnsValidator.validate(customDns)
        if (dnsValidation !is DnsValidationResult.Valid) {
            val reason = (dnsValidation as DnsValidationResult.Invalid).reason
            return Result.failure(UiTextException(uiText(R.string.profile_invalid_dns, reason)))
        }

        val updated = existing.copy(
            customDns = dnsValidation.ip,
            dnsPolicy = dnsPolicy
        )

        val updatedList = _profiles.value.map { if (it.id == profileId) updated else it }
        if (!saveProfiles(updatedList)) {
            return Result.failure(UiTextException(uiText(R.string.profile_dns_save_failed)))
        }
        _profiles.value = updatedList

        if (_activeProfile.value?.id == profileId) {
            _activeProfile.value = updated
        }

        return Result.success(updated)
    }

    /** Returns false, changing nothing, when the selection could not be saved. */
    fun setActiveProfile(profile: GatewayProfile): Boolean {
        if (!reloadIfUnreadable()) return false
        require(_profiles.value.any { it.id == profile.id }) { "Profile is not saved" }
        if (!preferencesStore.saveActiveProfileId(profile.id)) return false
        _activeProfile.value = profile
        return true
    }

    fun deleteProfile(id: String) {
        if (!reloadIfUnreadable()) return
        val updatedList = _profiles.value.filter { it.id != id }
        if (!saveProfiles(updatedList)) return
        _profiles.value = updatedList

        if (_activeProfile.value?.id == id) {
            val nextActive = updatedList.find { it.isDefault } ?: updatedList.firstOrNull()
            _activeProfile.value = nextActive
            preferencesStore.saveActiveProfileId(nextActive?.id)
        }
    }

    companion object {
        /** Shown when the saved gateways exist but cannot be decrypted. */
        val UNREADABLE_TEXT: UiText = uiText(R.string.profile_unreadable)
    }
}

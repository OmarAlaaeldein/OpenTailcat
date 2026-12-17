package com.tailcat.vpn.core.token

import androidx.annotation.StringRes
import com.tailcat.vpn.R
import com.tailcat.vpn.ui.text.UiText
import com.tailcat.vpn.ui.text.pluralText
import com.tailcat.vpn.ui.text.uiText
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale

enum class TokenClassification {
    VALID_OFFICIAL_SHORT,
    VALID_OFFICIAL_RESOLVED,
    LEGACY_REISSUE_REQUIRED,
    EXPIRED,
    INVALID
}

enum class TokenErrorCode {
    ERR_NONE,
    ERR_TOKEN_LENGTH,
    ERR_WHITESPACE,
    ERR_INVALID_PREFIX,
    ERR_BASE64_CHAR,
    ERR_BASE64_PADDED,
    ERR_BASE64_DECODE,
    ERR_CBOR_TOO_LARGE,
    ERR_CBOR_MALFORMED,
    ERR_NOT_MAP,
    ERR_DUPLICATE_KEY,
    ERR_TRAILING_DATA,
    ERR_MISSING_NODE_KEY,
    ERR_INVALID_NODE_KEY,
    ERR_MISSING_DISCO_KEY,
    ERR_INVALID_DISCO_KEY,
    ERR_SYNTHETIC_DISCO_KEY,
    ERR_MISSING_REGION,
    ERR_INVALID_REGION_ID,
    ERR_INVALID_REGION_TYPE,
    ERR_INVALID_STRUCTURED_REGION,
    ERR_INVALID_EXPIRATION,
    ERR_INVALID_ISSUED_AT,
        ERR_EXP_BEFORE_IAT,
        ERR_UNKNOWN_FIELD,
        ERR_INVALID_PRESHARED_KEY
}

data class ParsedToken(
    val rawToken: String,
    val classification: TokenClassification,
    val errorCode: TokenErrorCode = TokenErrorCode.ERR_NONE,
    /** English diagnostic matching the Go parser; for logs and tests, not for display. */
    val errorMessage: String? = null,
    val serverPublicKeyHex: String = "",
    val serverDiscoKeyHex: String? = null,
    val derpRegionId: Int? = null,
    val hasEmbeddedRegion: Boolean = false,
    val expiresAtUnixSec: Long? = null,
    /** The reason in [errorMessage], for the user. Not part of equality. */
    val errorText: UiText? = null
) {
    val isExpired: Boolean
        get() = expiresAtUnixSec != null && (System.currentTimeMillis() / 1000L >= expiresAtUnixSec)

    val isConnectable: Boolean
        get() = (classification == TokenClassification.VALID_OFFICIAL_SHORT ||
                classification == TokenClassification.VALID_OFFICIAL_RESOLVED) && !isExpired

    val expirationFormatted: String?
        get() = expiresAtUnixSec?.let {
            val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
            sdf.format(Date(it * 1000L))
        }

    val serverKeyShort: String
        get() = if (serverPublicKeyHex.length >= 12) {
            "${serverPublicKeyHex.take(6)}...${serverPublicKeyHex.takeLast(4)}"
        } else {
            serverPublicKeyHex
        }

    /**
     * Region IDs refer to the DERP map the engine fetches at connect time; the
     * app has no reliable city names for them, so it shows the ID only.
     */
    val regionLabel: UiText
        get() = when {
            hasEmbeddedRegion -> uiText(R.string.token_region_embedded)
            derpRegionId == null -> uiText(R.string.token_region_default)
            // A technical ID: passed as text so it keeps Latin digits.
            else -> uiText(R.string.token_region_id, derpRegionId.toString())
        }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false
        other as ParsedToken
        return rawToken == other.rawToken &&
                classification == other.classification &&
                serverPublicKeyHex == other.serverPublicKeyHex
    }

    override fun hashCode(): Int {
        return rawToken.hashCode()
    }

    override fun toString(): String =
        "ParsedToken(rawToken=<redacted>, classification=$classification, errorCode=$errorCode, " +
            "serverKeyShort=$serverKeyShort, derpRegionId=$derpRegionId, " +
            "hasEmbeddedRegion=$hasEmbeddedRegion, expiresAtUnixSec=$expiresAtUnixSec)"
}

sealed class TokenValidationState {
    data class Valid(val parsed: ParsedToken) : TokenValidationState()
    data class Expired(val parsed: ParsedToken, val expiredDate: String) : TokenValidationState()
    data class LegacyReissueRequired(val parsed: ParsedToken) : TokenValidationState()
    data class Invalid(val reason: UiText, val errorCode: TokenErrorCode = TokenErrorCode.ERR_NONE) : TokenValidationState()
    object Empty : TokenValidationState()
}

object TokenParser {

    private const val PREFIX = "tc"
    private const val MAX_TOKEN_STRING_LENGTH = 65536
    private const val MAX_CBOR_PAYLOAD_BYTES = 32768
    private const val MAX_UNIX_TIMESTAMP_SEC = 253_402_300_799L
    private const val PUBLIC_KEY_SIZE_BYTES = 32

    internal val ALLOWED_CANONICAL_FIELDS = setOf("p", "k", "q", "i", "r", "exp", "iat")

    /**
     * Validates a token string and returns structured validation state for UI presentation.
     */
    fun validate(input: String): TokenValidationState {
        if (input.isEmpty()) return TokenValidationState.Empty

        val parsed = parse(input)
        return when (parsed.classification) {
            TokenClassification.VALID_OFFICIAL_SHORT, TokenClassification.VALID_OFFICIAL_RESOLVED -> {
                if (parsed.isExpired) {
                    TokenValidationState.Expired(
                        parsed = parsed,
                        // Unreachable: an expired token always has exp. Kept as
                        // a String by contract (TokenValidationState.Expired).
                        expiredDate = parsed.expirationFormatted ?: "in the past"
                    )
                } else {
                    TokenValidationState.Valid(parsed)
                }
            }
            TokenClassification.EXPIRED -> {
                TokenValidationState.Expired(
                    parsed = parsed,
                    // Unreachable for the same reason as above.
                    expiredDate = parsed.expirationFormatted ?: "in the past"
                )
            }
            TokenClassification.LEGACY_REISSUE_REQUIRED -> {
                TokenValidationState.LegacyReissueRequired(parsed)
            }
            TokenClassification.INVALID -> {
                TokenValidationState.Invalid(
                    reason = parsed.errorText
                        ?: parsed.errorMessage?.let { UiText.Raw(it) }
                        ?: uiText(R.string.token_invalid_format),
                    errorCode = parsed.errorCode
                )
            }
        }
    }

    /**
     * Strictly parses and classifies a Tailcat token using upstream Tailcat v0.8.0 as authority.
     * No silent trimming or field rewriting is performed.
     */
    fun parse(input: String): ParsedToken {
        if (input.isEmpty()) {
            return ParsedToken(
                rawToken = input,
                classification = TokenClassification.INVALID,
                errorCode = TokenErrorCode.ERR_TOKEN_LENGTH,
                errorMessage = "token cannot be empty",
                errorText = uiText(R.string.token_err_empty)
            )
        }

        if (input.length > MAX_TOKEN_STRING_LENGTH) {
            return ParsedToken(
                rawToken = input,
                classification = TokenClassification.INVALID,
                errorCode = TokenErrorCode.ERR_TOKEN_LENGTH,
                errorMessage = "token exceeds maximum length",
                errorText = uiText(R.string.token_err_too_long)
            )
        }

        // Reject leading or trailing whitespace (no silent trimming)
        if (input.first() <= ' ' || input.last() <= ' ') {
            return ParsedToken(
                rawToken = input,
                classification = TokenClassification.INVALID,
                errorCode = TokenErrorCode.ERR_WHITESPACE,
                errorMessage = "token must not contain leading or trailing whitespace",
                errorText = uiText(R.string.token_err_edge_whitespace)
            )
        }

        // Reject interior whitespace from wrapped copy-paste (no silent stripping).
        // The surrounding check above guarantees the endpoints are clean, so any
        // hit here is interior and previously surfaced as a generic ERR_BASE64_CHAR.
        for (i in input.indices) {
            if (input[i] <= ' ') {
                return ParsedToken(
                    rawToken = input,
                    classification = TokenClassification.INVALID,
                    errorCode = TokenErrorCode.ERR_WHITESPACE,
                    errorMessage = "token must not contain interior whitespace; remove line breaks or spaces introduced when pasting",
                    errorText = uiText(R.string.token_err_interior_whitespace)
                )
            }
        }

        // Exact lowercase "tc" prefix required
        if (!input.startsWith(PREFIX)) {
            return ParsedToken(
                rawToken = input,
                classification = TokenClassification.INVALID,
                errorCode = TokenErrorCode.ERR_INVALID_PREFIX,
                errorMessage = "token must start with exact lowercase \"tc\" prefix",
                errorText = uiText(R.string.token_err_prefix)
            )
        }

        val b64Payload = input.substring(PREFIX.length)
        if (b64Payload.isEmpty()) {
            return ParsedToken(
                rawToken = input,
                classification = TokenClassification.INVALID,
                errorCode = TokenErrorCode.ERR_TOKEN_LENGTH,
                errorMessage = "token payload cannot be empty",
                errorText = uiText(R.string.token_err_empty_payload)
            )
        }

        for (i in b64Payload.indices) {
            val c = b64Payload[i]
            if (c == '=') {
                return ParsedToken(
                    rawToken = input,
                    classification = TokenClassification.INVALID,
                    errorCode = TokenErrorCode.ERR_BASE64_PADDED,
                    errorMessage = "Base64URL padding '=' is forbidden; upstream requires unpadded base64.RawURLEncoding",
                    errorText = uiText(R.string.token_err_base64_padded)
                )
            }
            val valid = (c in 'A'..'Z') || (c in 'a'..'z') || (c in '0'..'9') || c == '-' || c == '_'
            if (!valid) {
                return ParsedToken(
                    rawToken = input,
                    classification = TokenClassification.INVALID,
                    errorCode = TokenErrorCode.ERR_BASE64_CHAR,
                    errorMessage = "invalid character in Base64URL token payload",
                    errorText = uiText(R.string.token_err_base64_char)
                )
            }
        }

        if (b64Payload.length % 4 == 1) {
            return ParsedToken(
                rawToken = input,
                classification = TokenClassification.INVALID,
                errorCode = TokenErrorCode.ERR_BASE64_DECODE,
                errorMessage = "invalid unpadded Base64URL length (mod 4 is 1)",
                errorText = uiText(R.string.token_err_base64_length)
            )
        }

        val cborBytes = try {
            val padded = when (b64Payload.length % 4) {
                2 -> "$b64Payload=="
                3 -> "$b64Payload="
                else -> b64Payload
            }
            Base64.getUrlDecoder().decode(padded)
        } catch (e: Exception) {
            return ParsedToken(
                rawToken = input,
                classification = TokenClassification.INVALID,
                errorCode = TokenErrorCode.ERR_BASE64_DECODE,
                errorMessage = "invalid Base64URL encoding",
                errorText = uiText(R.string.token_err_base64_decode)
            )
        }

        if (cborBytes.size > MAX_CBOR_PAYLOAD_BYTES) {
            return ParsedToken(
                rawToken = input,
                classification = TokenClassification.INVALID,
                errorCode = TokenErrorCode.ERR_CBOR_TOO_LARGE,
                errorMessage = "CBOR payload exceeds maximum size",
                errorText = uiText(R.string.token_err_cbor_too_large)
            )
        }

        val reader = StrictCborReader(cborBytes)
        val rawMap = try {
            reader.readTopLevelTokenMap()
        } catch (e: StrictCborException) {
            return ParsedToken(
                rawToken = input,
                classification = TokenClassification.INVALID,
                errorCode = e.code,
                errorMessage = e.message,
                errorText = e.text
            )
        } catch (e: Exception) {
            return ParsedToken(
                rawToken = input,
                classification = TokenClassification.INVALID,
                errorCode = TokenErrorCode.ERR_CBOR_MALFORMED,
                errorMessage = e.message ?: "CBOR malformed",
                errorText = e.message?.let { UiText.Raw(it) } ?: uiText(R.string.token_err_cbor_malformed)
            )
        }

        var pubKeyBytes: ByteArray? = null
        var discoKeyBytes: ByteArray? = null
        var regionIdNum: Long = 0
        var hasExplicitRegionID = false
        var hasNumericR = false
        var hasStructuredR = false
        var structuredRegions: List<*>? = null
        var structuredRegionFirstId = 0
        var expSec: Long? = null
        var iatSec: Long? = null

        for ((k, v) in rawMap) {
            if (!ALLOWED_CANONICAL_FIELDS.contains(k)) {
                return ParsedToken(
                    rawToken = input,
                    classification = TokenClassification.INVALID,
                    errorCode = TokenErrorCode.ERR_UNKNOWN_FIELD,
                    errorMessage = "unknown token field",
                    errorText = uiText(R.string.token_err_unknown_field)
                )
            }

            when (k) {
                "p" -> {
                    if (v !is ByteArray || v.size != PUBLIC_KEY_SIZE_BYTES) {
                        return ParsedToken(
                            rawToken = input,
                            classification = TokenClassification.INVALID,
                            errorCode = TokenErrorCode.ERR_INVALID_NODE_KEY,
                            errorMessage = "node public key 'p' must be exactly $PUBLIC_KEY_SIZE_BYTES bytes",
                            errorText = pluralText(R.plurals.token_err_node_key_size, PUBLIC_KEY_SIZE_BYTES)
                        )
                    }
                    if (v.all { it == 0.toByte() }) {
                        return ParsedToken(
                            rawToken = input,
                            classification = TokenClassification.INVALID,
                            errorCode = TokenErrorCode.ERR_INVALID_NODE_KEY,
                            errorMessage = "node public key cannot be all zero bytes",
                            errorText = uiText(R.string.token_err_node_key_zero)
                        )
                    }
                    pubKeyBytes = v
                }
                "k" -> {
                    if (v !is ByteArray || v.size != PUBLIC_KEY_SIZE_BYTES) {
                        return ParsedToken(
                            rawToken = input,
                            classification = TokenClassification.INVALID,
                            errorCode = TokenErrorCode.ERR_INVALID_DISCO_KEY,
                            errorMessage = "disco public key 'k' must be exactly $PUBLIC_KEY_SIZE_BYTES bytes",
                            errorText = pluralText(R.plurals.token_err_disco_key_size, PUBLIC_KEY_SIZE_BYTES)
                        )
                    }
                    if (v.all { it == 0.toByte() }) {
                        return ParsedToken(
                            rawToken = input,
                            classification = TokenClassification.INVALID,
                            errorCode = TokenErrorCode.ERR_INVALID_DISCO_KEY,
                            errorMessage = "disco public key cannot be all zero bytes",
                            errorText = uiText(R.string.token_err_disco_key_zero)
                        )
                    }
                    discoKeyBytes = v
                }
                "q" -> {
                    if (v !is ByteArray || v.size != PUBLIC_KEY_SIZE_BYTES) {
                        return ParsedToken(
                            rawToken = input,
                            classification = TokenClassification.INVALID,
                            errorCode = TokenErrorCode.ERR_INVALID_PRESHARED_KEY,
                            errorMessage = "preshared key 'q' must be exactly $PUBLIC_KEY_SIZE_BYTES bytes",
                            errorText = pluralText(R.plurals.token_err_psk_size, PUBLIC_KEY_SIZE_BYTES)
                        )
                    }
                    if (v.all { it == 0.toByte() }) {
                        return ParsedToken(
                            rawToken = input,
                            classification = TokenClassification.INVALID,
                            errorCode = TokenErrorCode.ERR_INVALID_PRESHARED_KEY,
                            errorMessage = "preshared key cannot be all zero bytes",
                            errorText = uiText(R.string.token_err_psk_zero)
                        )
                    }
                }
                "i" -> {
                    val num = when (v) {
                        is Long -> v
                        is Int -> v.toLong()
                        else -> return ParsedToken(
                            rawToken = input,
                            classification = TokenClassification.INVALID,
                            errorCode = TokenErrorCode.ERR_INVALID_REGION_ID,
                            errorMessage = "region ID 'i' must be a positive integer",
                            errorText = uiText(R.string.token_err_region_id_type)
                        )
                    }
                    if (num !in 1..65535) {
                        return ParsedToken(
                            rawToken = input,
                            classification = TokenClassification.INVALID,
                            errorCode = TokenErrorCode.ERR_INVALID_REGION_ID,
                            errorMessage = "region ID 'i' must be in range 1..65535",
                            errorText = uiText(R.string.token_err_region_id_range)
                        )
                    }
                    regionIdNum = num
                    hasExplicitRegionID = true
                }
                "r" -> {
                    when (v) {
                        is Long, is Int, is ULong -> {
                            // ULong is used only for CBOR integers above Long.MAX_VALUE.
                            val num = when (v) {
                                is Long -> v
                                is Int -> v.toLong()
                                else -> 0L
                            }
                            if (num !in 1..65535) {
                                return ParsedToken(
                                    rawToken = input,
                                    classification = TokenClassification.INVALID,
                                    errorCode = TokenErrorCode.ERR_INVALID_REGION_ID,
                                    errorMessage = "numeric legacy region 'r' out of range",
                                    errorText = uiText(R.string.token_err_legacy_region_range)
                                )
                            }
                            regionIdNum = num
                            hasNumericR = true
                        }
                        is List<*> -> {
                            if (v.isEmpty()) {
                                return ParsedToken(
                                    rawToken = input,
                                    classification = TokenClassification.INVALID,
                                    errorCode = TokenErrorCode.ERR_INVALID_STRUCTURED_REGION,
                                    errorMessage = "embedded region array 'r' cannot be empty",
                                    errorText = uiText(R.string.token_err_region_array_empty)
                                )
                            }
                            try {
                                structuredRegionFirstId = parseStructuredRegions(v)
                                structuredRegions = v
                                hasStructuredR = true
                            } catch (e: Exception) {
                                return ParsedToken(
                                    rawToken = input,
                                    classification = TokenClassification.INVALID,
                                    errorCode = TokenErrorCode.ERR_INVALID_STRUCTURED_REGION,
                                    errorMessage = e.message ?: "Invalid structured region",
                                    errorText = (e as? EmbeddedRegionException)?.text
                                        ?: e.message?.let { UiText.Raw(it) }
                                        ?: uiText(R.string.token_err_structured_region)
                                )
                            }
                        }
                        else -> {
                            return ParsedToken(
                                rawToken = input,
                                classification = TokenClassification.INVALID,
                                errorCode = TokenErrorCode.ERR_INVALID_REGION_TYPE,
                                errorMessage = "region 'r' must be an integer (legacy) or array of DERP regions",
                                errorText = uiText(R.string.token_err_region_type)
                            )
                        }
                    }
                }
                "exp" -> {
                    val num = when (v) {
                        is Long -> v
                        is Int -> v.toLong()
                        else -> return ParsedToken(
                            rawToken = input,
                            classification = TokenClassification.INVALID,
                            errorCode = TokenErrorCode.ERR_INVALID_EXPIRATION,
                            errorMessage = "expiration timestamp must be an integer",
                            errorText = uiText(R.string.token_err_exp_type)
                        )
                    }
                    if (num !in 1..MAX_UNIX_TIMESTAMP_SEC) {
                        return ParsedToken(
                            rawToken = input,
                            classification = TokenClassification.INVALID,
                            errorCode = TokenErrorCode.ERR_INVALID_EXPIRATION,
                            errorMessage = "expiration timestamp out of range",
                            errorText = uiText(R.string.token_err_exp_range)
                        )
                    }
                    expSec = num
                }
                "iat" -> {
                    val num = when (v) {
                        is Long -> v
                        is Int -> v.toLong()
                        else -> return ParsedToken(
                            rawToken = input,
                            classification = TokenClassification.INVALID,
                            errorCode = TokenErrorCode.ERR_INVALID_ISSUED_AT,
                            errorMessage = "issued-at timestamp must be an integer",
                            errorText = uiText(R.string.token_err_iat_type)
                        )
                    }
                    if (num !in 1..MAX_UNIX_TIMESTAMP_SEC) {
                        return ParsedToken(
                            rawToken = input,
                            classification = TokenClassification.INVALID,
                            errorCode = TokenErrorCode.ERR_INVALID_ISSUED_AT,
                            errorMessage = "issued-at timestamp out of range",
                            errorText = uiText(R.string.token_err_iat_range)
                        )
                    }
                    iatSec = num
                }
            }
        }

        if (pubKeyBytes == null) {
            return ParsedToken(
                rawToken = input,
                classification = TokenClassification.INVALID,
                errorCode = TokenErrorCode.ERR_MISSING_NODE_KEY,
                errorMessage = "missing required node public key 'p'",
                errorText = uiText(R.string.token_err_missing_node_key)
            )
        }

        if (expSec != null && iatSec != null && expSec < iatSec) {
            return ParsedToken(
                rawToken = input,
                classification = TokenClassification.INVALID,
                errorCode = TokenErrorCode.ERR_EXP_BEFORE_IAT,
                errorMessage = "expiration timestamp cannot be earlier than issued-at timestamp",
                errorText = uiText(R.string.token_err_exp_before_iat)
            )
        }

        // Reject synthetic disco key where k == p
        if (discoKeyBytes != null && discoKeyBytes.contentEquals(pubKeyBytes)) {
            return ParsedToken(
                rawToken = input,
                classification = TokenClassification.INVALID,
                errorCode = TokenErrorCode.ERR_SYNTHETIC_DISCO_KEY,
                errorMessage = "synthetic disco key equal to node public key is forbidden",
                errorText = uiText(R.string.token_err_synthetic_disco)
            )
        }

        val effectiveRegionId = if (regionIdNum != 0L) {
            regionIdNum.toInt()
        } else if (hasStructuredR) {
            structuredRegionFirstId
        } else {
            null
        }

        val hexPubKey = pubKeyBytes.joinToString("") { "%02x".format(it) }
        val hexDiscoKey = discoKeyBytes?.joinToString("") { "%02x".format(it) }

        val candidate = ParsedToken(
            rawToken = input,
            classification = TokenClassification.VALID_OFFICIAL_SHORT,
            errorCode = TokenErrorCode.ERR_NONE,
            errorMessage = null,
            serverPublicKeyHex = hexPubKey,
            serverDiscoKeyHex = hexDiscoKey,
            derpRegionId = effectiveRegionId,
            hasEmbeddedRegion = hasStructuredR,
            expiresAtUnixSec = expSec
        )

        // 1. Check expiration
        if (candidate.isExpired) {
            return candidate.copy(
                classification = TokenClassification.EXPIRED,
                errorMessage = "connection token has expired",
                errorText = uiText(R.string.token_err_expired)
            )
        }

        // 2. Check legacy numeric-r token schema
        if (hasNumericR) {
            if (discoKeyBytes != null) {
                return candidate.copy(
                    classification = TokenClassification.INVALID,
                    errorCode = TokenErrorCode.ERR_INVALID_REGION_TYPE,
                    errorMessage = "official tokens with disco key must use 'i' or structured 'r', not numeric 'r'",
                    errorText = uiText(R.string.token_err_numeric_r_with_disco)
                )
            }
            return candidate.copy(
                classification = TokenClassification.LEGACY_REISSUE_REQUIRED,
                errorMessage = "legacy numeric-r token schema lacks separate disco key; reissue required",
                errorText = uiText(R.string.token_err_legacy_reissue)
            )
        }

        // 3. Official token requirements: must have separate disco key 'k'
        if (discoKeyBytes == null) {
            return candidate.copy(
                classification = TokenClassification.INVALID,
                errorCode = TokenErrorCode.ERR_MISSING_DISCO_KEY,
                errorMessage = "official token missing required disco key 'k'",
                errorText = uiText(R.string.token_err_missing_disco_key)
            )
        }

        // 4. Region presence check
        if (!hasExplicitRegionID && !hasStructuredR) {
            return candidate.copy(
                classification = TokenClassification.INVALID,
                errorCode = TokenErrorCode.ERR_MISSING_REGION,
                errorMessage = "missing region specification (neither 'i' nor valid 'r' present)",
                errorText = uiText(R.string.token_err_missing_region)
            )
        }

        // 5. Official short vs resolved classification
        val finalClassification = if (hasStructuredR) {
            TokenClassification.VALID_OFFICIAL_RESOLVED
        } else {
            TokenClassification.VALID_OFFICIAL_SHORT
        }

        // Native checks these wire types with upstream ParseAddr after the
        // semantic checks above. Keep its error code and validation order.
        if (structuredRegions != null && !hasValidStructuredWireTypes(structuredRegions)) {
            return candidate.copy(
                classification = TokenClassification.INVALID,
                errorCode = TokenErrorCode.ERR_CBOR_MALFORMED,
                errorMessage = "embedded DERP field has an invalid upstream wire type",
                errorText = uiText(R.string.token_err_derp_wire_type)
            )
        }

        return candidate.copy(classification = finalClassification)
    }

    /**
     * An embedded-region rejection that also carries the user-facing reason.
     * It stays an IllegalArgumentException so the structured-region catch
     * classifies it exactly as before.
     */
    private class EmbeddedRegionException(message: String, val text: UiText) : IllegalArgumentException(message)

    /** [label] is "hostname", "IPv4" or "IPv6"; only "hostname" is translated. */
    private fun derpEndpointText(@StringRes id: Int, label: String): UiText =
        uiText(id, if (label == "hostname") uiText(R.string.token_derp_label_hostname) else UiText.Raw(label))

    private val allowedEmbeddedRegionFields = setOf("i", "c", "m", "N")
    private val allowedEmbeddedNodeFields = setOf("n", "i", "h", "t", "4", "6", "s", "d")

    private fun parseStructuredRegions(regionsList: List<*>): Int {
        var firstId = 1
        for (ri in regionsList.indices) {
            val item = regionsList[ri]
            if (item !is Map<*, *>) {
                throw EmbeddedRegionException("embedded region entry must be a map", uiText(R.string.token_err_region_entry_not_map))
            }
            for (key in item.keys) {
                val name = key as? String
                    ?: throw EmbeddedRegionException("embedded region has unknown field", uiText(R.string.token_err_region_unknown_field))
                if (name !in allowedEmbeddedRegionFields) {
                    throw EmbeddedRegionException("embedded region has unknown field", uiText(R.string.token_err_region_unknown_field))
                }
            }
            val idVal = item["i"]
            // Compare as Long before narrowing: `Long.toInt()` truncates, so a
            // region ID of 4294967297 would otherwise become 1 and pass the
            // range check that Go applies to the full value.
            val rIdLong = if (!item.containsKey("i")) {
                (ri + 1).toLong()
            } else when (idVal) {
                is Long -> idVal
                is Int -> idVal.toLong()
                else -> throw EmbeddedRegionException("invalid region ID in embedded region", uiText(R.string.token_err_region_id_invalid_type))
            }
            if (rIdLong !in 1L..65535L) {
                throw EmbeddedRegionException("embedded region has invalid region ID", uiText(R.string.token_err_region_id_invalid))
            }
            val rId = rIdLong.toInt()
            if (ri == 0) {
                firstId = rId
            }
            val nodesVal = item["N"]
            if (nodesVal is List<*>) {
                if (nodesVal.isEmpty()) {
                    throw EmbeddedRegionException("embedded region has empty nodes array", uiText(R.string.token_err_region_nodes_empty))
                }
                for (nItem in nodesVal) {
                    if (nItem !is Map<*, *>) {
                        throw EmbeddedRegionException("embedded DERP node must be a map", uiText(R.string.token_err_node_not_map))
                    }
                    if (nItem.containsKey("x")) {
                        throw EmbeddedRegionException("embedded DERP node InsecureForTests is forbidden", uiText(R.string.token_err_node_insecure))
                    }
                    for (key in nItem.keys) {
                        val name = key as? String
                            ?: throw EmbeddedRegionException("embedded DERP node has unknown field", uiText(R.string.token_err_node_unknown_field))
                        if (name !in allowedEmbeddedNodeFields) {
                            throw EmbeddedRegionException("embedded DERP node has unknown field", uiText(R.string.token_err_node_unknown_field))
                        }
                    }
                    val host = nItem["h"] as? String
                    if (host.isNullOrEmpty()) {
                        throw EmbeddedRegionException("embedded DERP node missing required HostName 'h'", uiText(R.string.token_err_node_missing_host))
                    }
                    rejectUnsafeDerpEndpoint("hostname", host)
                    val ipv4 = nItem["4"] as? String
                    if (!ipv4.isNullOrEmpty()) {
                        rejectUnsafeDerpEndpoint("IPv4", ipv4)
                    }
                    val ipv6 = nItem["6"] as? String
                    if (!ipv6.isNullOrEmpty()) {
                        rejectUnsafeDerpEndpoint("IPv6", ipv6)
                    }
                }
            }
        }
        return firstId
    }

    private fun hasValidStructuredWireTypes(regions: List<*>): Boolean {
        // Match third_party/tailcat/wire.go: null leaves optional fields at
        // their zero value, strings require CBOR text, and integers are signed
        // 64-bit values. Node IDs and ports have no additional upstream range
        // restriction; the containing region ID is checked separately.
        for (region in regions) {
            val fields = region as Map<*, *>
            if (listOf("c", "m").any { fields[it] != null && fields[it] !is String }) return false
            val nodes = fields["N"] ?: continue
            if (nodes !is List<*>) return false
            for (node in nodes) {
                val nodeFields = node as Map<*, *>
                if (listOf("n", "h", "t", "4", "6").any {
                        nodeFields[it] != null && nodeFields[it] !is String
                    }) return false
                if (listOf("i", "s", "d").any {
                        nodeFields[it] != null && nodeFields[it] !is Long && nodeFields[it] !is Int
                    }) return false
            }
        }
        return true
    }

    private fun asciiLower(s: String): String {
        var sb: StringBuilder? = null
        for (i in s.indices) {
            val c = s[i]
            if (c in 'A'..'Z') {
                if (sb == null) {
                    sb = StringBuilder(s.length).append(s, 0, i)
                }
                sb.append((c.code + ('a'.code - 'A'.code)).toChar())
            } else {
                sb?.append(c)
            }
        }
        return sb?.toString() ?: s
    }

    private fun rejectUnsafeDerpEndpoint(label: String, value: String) {
        if (value.isEmpty()) return
        if (value.any { it.code > 0x7f }) {
            throw EmbeddedRegionException("embedded DERP $label contains non-ASCII characters", derpEndpointText(R.string.token_err_endpoint_non_ascii, label))
        }
        if (value == "none") {
            if (label == "IPv4" || label == "IPv6") return
            throw EmbeddedRegionException("embedded DERP $label cannot be \"none\"", derpEndpointText(R.string.token_err_endpoint_none, label))
        }
        val lower = asciiLower(value).trimEnd('.')
        if (lower == "localhost" || lower.endsWith(".localhost") || lower == "ip6-localhost" ||
            lower == "metadata.google.internal" || lower == "metadata.internal"
        ) {
            throw EmbeddedRegionException("embedded DERP $label is a loopback name", derpEndpointText(R.string.token_err_endpoint_loopback_name, label))
        }
        val ip = literalIpBytes(value)
        if (ip == null) {
            if (value.contains(':')) {
                throw EmbeddedRegionException("embedded DERP $label contains ':' without being a valid IP", derpEndpointText(R.string.token_err_endpoint_colon, label))
            }
            if (hostnameHasEmbeddedIp(value)) {
                throw EmbeddedRegionException("embedded DERP $label embeds an IP address", derpEndpointText(R.string.token_err_endpoint_embeds_ip, label))
            }
            return
        }
        rejectUnsafeDerpIp(label, ip)
    }

    private fun rejectUnsafeDerpIp(label: String, raw: ByteArray) {
        // Apply the IPv4 policy to IPv4-mapped IPv6 literals (::ffff:w.x.y.z),
        // matching Go netip.Addr.Unmap().
        val bytes = if (raw.size == 16 && isIpv4MappedIpv6(raw)) raw.copyOfRange(12, 16) else raw
        if (bytes.size == 4) {
            val b0 = bytes[0].toInt() and 0xff
            val b1 = bytes[1].toInt() and 0xff
            val b2 = bytes[2].toInt() and 0xff
            val b3 = bytes[3].toInt() and 0xff
            if (b0 == 127) {
                throw EmbeddedRegionException("embedded DERP $label is a loopback address", derpEndpointText(R.string.token_err_endpoint_loopback, label))
            }
            if (b0 == 0 && b1 == 0 && b2 == 0 && b3 == 0) {
                throw EmbeddedRegionException("embedded DERP $label is unspecified", derpEndpointText(R.string.token_err_endpoint_unspecified, label))
            }
            if (b0 == 169 && b1 == 254) {
                throw EmbeddedRegionException("embedded DERP $label is a link-local address", derpEndpointText(R.string.token_err_endpoint_link_local, label))
            }
            if ((b0 and 0xf0) == 0xe0) {
                throw EmbeddedRegionException("embedded DERP $label is a multicast address", derpEndpointText(R.string.token_err_endpoint_multicast, label))
            }
            return
        }
        if (bytes.size == 16) {
            val b0 = bytes[0].toInt() and 0xff
            val b1 = bytes[1].toInt() and 0xff
            if ((0 until 15).all { bytes[it] == 0.toByte() } && bytes[15] == 1.toByte()) {
                throw EmbeddedRegionException("embedded DERP $label is a loopback address", derpEndpointText(R.string.token_err_endpoint_loopback, label))
            }
            if (bytes.all { it == 0.toByte() }) {
                throw EmbeddedRegionException("embedded DERP $label is unspecified", derpEndpointText(R.string.token_err_endpoint_unspecified, label))
            }
            if (b0 == 0xfe && (b1 and 0xc0) == 0x80) {
                throw EmbeddedRegionException("embedded DERP $label is a link-local address", derpEndpointText(R.string.token_err_endpoint_link_local, label))
            }
            if (b0 == 0xff) {
                if ((b1 and 0x0f) == 0x02) {
                    throw EmbeddedRegionException("embedded DERP $label is a link-local address", derpEndpointText(R.string.token_err_endpoint_link_local, label))
                }
                throw EmbeddedRegionException("embedded DERP $label is a multicast address", derpEndpointText(R.string.token_err_endpoint_multicast, label))
            }
            // Deprecated IPv4-compatible IPv6 ::/96
            if ((0 until 12).all { bytes[it] == 0.toByte() }) {
                throw EmbeddedRegionException("embedded DERP $label uses deprecated IPv4-compatible IPv6", derpEndpointText(R.string.token_err_endpoint_ipv4_compatible, label))
            }
            // RFC 8215 local-use NAT64 64:ff9b:1::/48
            if (b0 == 0x00 && b1 == 0x64 &&
                bytes[2] == 0xff.toByte() && bytes[3] == 0x9b.toByte() &&
                bytes[4] == 0x00.toByte() && bytes[5] == 0x01.toByte()
            ) {
                throw EmbeddedRegionException("embedded DERP $label uses local-use NAT64", derpEndpointText(R.string.token_err_endpoint_local_nat64, label))
            }
            // Well-known NAT64 64:ff9b::/96: validate the embedded IPv4 address
            if (b0 == 0x00 && b1 == 0x64 &&
                bytes[2] == 0xff.toByte() && bytes[3] == 0x9b.toByte() &&
                (4 until 12).all { bytes[it] == 0.toByte() }
            ) {
                rejectUnsafeDerpIp(label, bytes.copyOfRange(12, 16))
            }
        }
    }

    private fun isIpv4MappedIpv6(b: ByteArray): Boolean =
        b.size == 16 &&
            (0 until 10).all { b[it] == 0.toByte() } &&
            b[10] == 0xff.toByte() && b[11] == 0xff.toByte()

    private fun hostnameHasEmbeddedIp(value: String): Boolean {
        val host = asciiLower(value.substringBefore('%'))
        val labels = host.split('.')
        if (labels.size < 4) return false
        for (i in 0..labels.size - 4) {
            val candidate = labels.subList(i, i + 4).joinToString(".")
            if (literalIpv4Bytes(candidate) != null) return true
        }
        return false
    }

    private fun literalIpv4Bytes(value: String): ByteArray? {
        val parts = value.split('.')
        if (parts.size != 4) return null
        val bytes = ByteArray(4)
        for (i in 0 until 4) {
            val part = parts[i]
            if (part.isEmpty() || part.length > 3 || !part.all { it in '0'..'9' }) return null
            // Match Go netip.ParseAddr and DnsValidator: leading zeroes are
            // rejected so 01.02.03.04 cannot slip through token validation.
            if (part.length > 1 && part[0] == '0') return null
            val n = part.toIntOrNull() ?: return null
            if (n !in 0..255) return null
            bytes[i] = n.toByte()
        }
        return bytes
    }

    /**
     * Pure IPv4/IPv6 literal parser matching Go netip.ParseAddr semantics.
     * Never calls InetAddress.getByName, so a token string can never trigger DNS.
     */
    private fun literalIpBytes(value: String): ByteArray? {
        if (value.contains(':')) {
            return literalIpv6Bytes(value)
        }
        return literalIpv4Bytes(value)
    }

    private fun literalIpv6Bytes(value: String): ByteArray? {
        val host = if (value.contains('%')) {
            val pct = value.indexOf('%')
            if (pct == value.length - 1) return null
            value.substring(0, pct)
        } else {
            value
        }
        if (host.length < 2) return null

        val ip = ByteArray(16)
        var ellipsis = -1
        var i = 0
        var pos = 0

        if (host[0] == ':' && host[1] == ':') {
            ellipsis = 0
            pos = 2
            if (pos == host.length) return ip
        }

        while (i < 16) {
            var acc = 0
            var digits = 0
            val groupStart = pos
            while (pos < host.length) {
                val nibble = hexNibble(host[pos])
                if (nibble < 0) break
                digits++
                if (digits > 4) return null
                acc = (acc shl 4) or nibble
                pos++
            }
            if (digits == 0) return null

            if (pos < host.length && host[pos] == '.') {
                if (ellipsis < 0 && i != 12) return null
                if (i + 4 > 16) return null
                val v4 = literalIpv4Bytes(host.substring(groupStart)) ?: return null
                v4.copyInto(ip, destinationOffset = i)
                i += 4
                pos = host.length
                break
            }

            ip[i] = (acc shr 8).toByte()
            ip[i + 1] = (acc and 0xff).toByte()
            i += 2

            if (pos == host.length) break
            if (host[pos] != ':') return null
            pos++
            if (pos == host.length) return null
            if (host[pos] == ':') {
                if (ellipsis >= 0) return null
                ellipsis = i
                pos++
                if (pos == host.length) break
            }
        }

        if (pos != host.length) return null
        if (i < 16) {
            if (ellipsis < 0) return null
            val shift = 16 - i
            for (j in i - 1 downTo ellipsis) {
                ip[j + shift] = ip[j]
            }
            for (j in ellipsis + shift - 1 downTo ellipsis) {
                ip[j] = 0
            }
        } else if (ellipsis >= 0) {
            // Go netip rejects "::" when it represents zero groups.
            return null
        }
        return ip
    }

    private fun hexNibble(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> -1
    }
}

/**
 * [message] is the English diagnostic, kept identical to the Go parser's for
 * logs and tests; [text] is the same reason for the user, resolved in the UI.
 */
class StrictCborException(
    val code: TokenErrorCode,
    override val message: String,
    val text: UiText = UiText.Raw(message)
) : Exception(message)

class StrictCborReader(private val data: ByteArray) {
    private var off = 0

    private fun remaining(): Int = data.size - off

    private fun readByte(): Int {
        if (off >= data.size) throw StrictCborException(TokenErrorCode.ERR_CBOR_MALFORMED, "unexpected EOF", uiText(R.string.token_cbor_eof))
        return data[off++].toInt() and 0xff
    }

    private fun readBytes(n: Int): ByteArray {
        if (n < 0 || remaining() < n) throw StrictCborException(TokenErrorCode.ERR_CBOR_MALFORMED, "unexpected EOF", uiText(R.string.token_cbor_eof))
        val res = data.copyOfRange(off, off + n)
        off += n
        return res
    }

    private fun readLength(info: Int): Long {
        return when {
            info < 24 -> info.toLong()
            info == 24 -> readByte().toLong()
            info == 25 -> {
                val b = readBytes(2)
                ((b[0].toInt() and 0xff shl 8) or (b[1].toInt() and 0xff)).toLong()
            }
            info == 26 -> {
                val b = readBytes(4)
                ByteBuffer.wrap(b).order(ByteOrder.BIG_ENDIAN).int.toLong() and 0xffffffffL
            }
            info == 27 -> {
                val b = readBytes(8)
                val v = ByteBuffer.wrap(b).order(ByteOrder.BIG_ENDIAN).long
                if (v < 0) throw StrictCborException(TokenErrorCode.ERR_CBOR_MALFORMED, "length overflow", uiText(R.string.token_cbor_length_overflow))
                v
            }
            info == 31 -> throw StrictCborException(TokenErrorCode.ERR_CBOR_MALFORMED, "indefinite-length CBOR is forbidden", uiText(R.string.token_cbor_indefinite))
            else -> throw StrictCborException(TokenErrorCode.ERR_CBOR_MALFORMED, "reserved length info: $info", uiText(R.string.token_cbor_reserved_info, info.toString()))
        }
    }

    fun readTopLevelTokenMap(): Map<String, Any?> {
        val first = readByte()
        val major = first shr 5
        val info = first and 0x1f

        if (major != 5) {
            throw StrictCborException(TokenErrorCode.ERR_NOT_MAP, "expected top-level CBOR map (major 5), got $major", uiText(R.string.token_cbor_not_map, major.toString()))
        }
        if (info == 31) {
            throw StrictCborException(TokenErrorCode.ERR_CBOR_MALFORMED, "indefinite-length map forbidden", uiText(R.string.token_cbor_indefinite_map))
        }

        val numPairs = readLength(info)
        if (numPairs > 32) {
            throw StrictCborException(TokenErrorCode.ERR_CBOR_MALFORMED, "too many map entries", uiText(R.string.token_cbor_too_many_entries))
        }

        val result = mutableMapOf<String, Any?>()
        val seenExactKeys = mutableSetOf<String>()

        for (i in 0 until numPairs) {
            val kHdr = readByte()
            val kMajor = kHdr shr 5
            val kInfo = kHdr and 0x1f
            if (kMajor != 3) {
                throw StrictCborException(TokenErrorCode.ERR_CBOR_MALFORMED, "map key must be text string", uiText(R.string.token_cbor_key_not_text))
            }
            val kLen = readLength(kInfo)
            if (kLen > 128) throw StrictCborException(TokenErrorCode.ERR_CBOR_MALFORMED, "map key length exceeds limit", uiText(R.string.token_cbor_key_too_long))
            val kStr = String(readBytes(kLen.toInt()), Charsets.UTF_8)

            if (seenExactKeys.contains(kStr)) {
                throw StrictCborException(TokenErrorCode.ERR_DUPLICATE_KEY, "duplicate map key in token", uiText(R.string.token_cbor_duplicate_key))
            }
            seenExactKeys.add(kStr)

            // Same order as Go's parseStrictTokenMap: an unknown field is
            // reported before its value is decoded. (A key with invalid UTF-8
            // decodes with U+FFFD and is unknown, as it is in Go.)
            if (!TokenParser.ALLOWED_CANONICAL_FIELDS.contains(kStr)) {
                throw StrictCborException(TokenErrorCode.ERR_UNKNOWN_FIELD, "unknown or alias token field", uiText(R.string.token_cbor_unknown_field))
            }

            val v = readStrictValue(0)
            result[kStr] = v
        }

        if (remaining() > 0) {
            throw StrictCborException(TokenErrorCode.ERR_TRAILING_DATA, "trailing ${remaining()} bytes after CBOR map", pluralText(R.plurals.token_cbor_trailing, remaining()))
        }

        return result
    }

    /**
     * RFC 8949 text strings are UTF-8. String(bytes, UTF_8) would silently
     * substitute U+FFFD, so a token Go rejects could be accepted here.
     */
    private fun decodeUtf8Strict(bytes: ByteArray, what: String, messageText: UiText): String =
        try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (e: CharacterCodingException) {
            throw StrictCborException(TokenErrorCode.ERR_CBOR_MALFORMED, "$what is not valid UTF-8", messageText)
        }

    private fun readStrictValue(depth: Int): Any? {
        if (depth > 16) throw StrictCborException(TokenErrorCode.ERR_CBOR_MALFORMED, "recursion depth exceeded", uiText(R.string.token_cbor_depth))

        val hdr = readByte()
        val major = hdr shr 5
        val info = hdr and 0x1f

        if (info == 31) throw StrictCborException(TokenErrorCode.ERR_CBOR_MALFORMED, "indefinite-length items forbidden", uiText(R.string.token_cbor_indefinite_items))

        return when (major) {
            0 -> {
                if (info == 27) {
                    val bits = ByteBuffer.wrap(readBytes(8)).order(ByteOrder.BIG_ENDIAN).long
                    // Go retains uint64 values until field validation. Do not
                    // turn a field-range error into a malformed-CBOR error.
                    if (bits < 0) bits.toULong() else bits
                } else {
                    readLength(info)
                }
            }
            1 -> {
                val v = readLength(info)
                -1 - v
            }
            2 -> {
                val len = readLength(info)
                if (len > 65536) throw StrictCborException(TokenErrorCode.ERR_CBOR_MALFORMED, "byte string too long", uiText(R.string.token_cbor_bytes_too_long))
                readBytes(len.toInt())
            }
            3 -> {
                val len = readLength(info)
                if (len > 65536) throw StrictCborException(TokenErrorCode.ERR_CBOR_MALFORMED, "text string too long", uiText(R.string.token_cbor_text_too_long))
                decodeUtf8Strict(readBytes(len.toInt()), "CBOR text string", uiText(R.string.token_cbor_invalid_utf8_text))
            }
            4 -> {
                val numItems = readLength(info)
                if (numItems > 256) throw StrictCborException(TokenErrorCode.ERR_CBOR_MALFORMED, "array too large", uiText(R.string.token_cbor_array_too_large))
                val list = ArrayList<Any?>(numItems.toInt())
                for (i in 0 until numItems) {
                    list.add(readStrictValue(depth + 1))
                }
                list
            }
            5 -> {
                val numPairs = readLength(info)
                if (numPairs > 256) throw StrictCborException(TokenErrorCode.ERR_CBOR_MALFORMED, "nested map too large", uiText(R.string.token_cbor_nested_map_too_large))
                val map = mutableMapOf<String, Any?>()
                val seen = mutableSetOf<String>()
                for (i in 0 until numPairs) {
                    val kHdr = readByte()
                    val kMajor = kHdr shr 5
                    val kInfo = kHdr and 0x1f
                    if (kMajor != 3) throw StrictCborException(TokenErrorCode.ERR_CBOR_MALFORMED, "nested key must be text string", uiText(R.string.token_cbor_nested_key_not_text))
                    val kLen = readLength(kInfo)
                    if (kLen > 128) throw StrictCborException(TokenErrorCode.ERR_CBOR_MALFORMED, "nested map key exceeds maximum length", uiText(R.string.token_cbor_nested_key_too_long))
                    if (kLen > remaining().toLong()) throw StrictCborException(TokenErrorCode.ERR_CBOR_MALFORMED, "nested key exceeds remaining CBOR bytes", uiText(R.string.token_cbor_nested_key_overrun))
                    val kStr = decodeUtf8Strict(readBytes(kLen.toInt()), "nested map key", uiText(R.string.token_cbor_invalid_utf8_key))
                    // Go reports nested duplicates as malformed CBOR (only
                    // top-level duplicates have their own code); match it.
                    if (seen.contains(kStr)) throw StrictCborException(TokenErrorCode.ERR_CBOR_MALFORMED, "duplicate key in nested map", uiText(R.string.token_cbor_nested_duplicate))
                    seen.add(kStr)
                    map[kStr] = readStrictValue(depth + 1)
                }
                map
            }
            7 -> {
                when (info) {
                    20 -> false
                    21 -> true
                    22 -> null
                    25, 26, 27 -> throw StrictCborException(TokenErrorCode.ERR_CBOR_MALFORMED, "floating-point numbers forbidden", uiText(R.string.token_cbor_float))
                    else -> throw StrictCborException(TokenErrorCode.ERR_CBOR_MALFORMED, "unsupported simple value: $info", uiText(R.string.token_cbor_simple_value, info.toString()))
                }
            }
            else -> throw StrictCborException(TokenErrorCode.ERR_CBOR_MALFORMED, "unsupported major type: $major", uiText(R.string.token_cbor_major_type, major.toString()))
        }
    }
}

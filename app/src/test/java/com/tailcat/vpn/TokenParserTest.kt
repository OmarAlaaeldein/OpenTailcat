package com.tailcat.vpn

import com.tailcat.vpn.core.token.TokenClassification
import com.tailcat.vpn.core.token.TokenParser
import com.tailcat.vpn.core.token.TokenValidationState
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TokenParserTest {

    @Test
    fun testAllSharedCrossLanguageFixtures() {
        // Gradle declares core-engine/testdata as this test source set's resource directory.
        val stream = javaClass.classLoader?.getResourceAsStream("token_fixtures.json")
        assertNotNull("Canonical token fixture corpus was not found", stream)
        val jsonText = stream!!.bufferedReader().use { it.readText() }

        val array = JSONArray(jsonText)
        assertTrue("Fixtures array must not be empty", array.length() > 0)

        for (i in 0 until array.length()) {
            val obj = array.getJSONObject(i)
            val name = obj.getString("name")
            val token = obj.getString("token")
            val expectedClassification = obj.getString("expectedClassification")
            val expectedErrorCode = obj.optString("expectedErrorCode", "")
            val expectedNodeKeyHex = obj.optString("expectedNodeKeyHex", "")
            val expectedDiscoKeyHex = obj.optString("expectedDiscoKeyHex", "")
            val expectedRegionId = obj.optInt("expectedRegionId", 0)
            val hasEmbeddedRegion = obj.optBoolean("hasEmbeddedRegion", false)

            val parsed = TokenParser.parse(token)

            assertEquals("[$name] Parsing must preserve the exact token bytes", token, parsed.rawToken)

            assertEquals(
                "[$name] Classification mismatch",
                expectedClassification,
                parsed.classification.name
            )

            if (expectedClassification == "VALID_OFFICIAL_SHORT" || expectedClassification == "VALID_OFFICIAL_RESOLVED") {
                assertTrue("[$name] Valid token must be connectable", parsed.isConnectable)
                assertFalse("[$name] Valid token must not be expired", parsed.isExpired)

                if (expectedNodeKeyHex.isNotEmpty()) {
                    assertEquals("[$name] NodeKeyHex mismatch", expectedNodeKeyHex, parsed.serverPublicKeyHex)
                }
                if (expectedDiscoKeyHex.isNotEmpty()) {
                    assertEquals("[$name] DiscoKeyHex mismatch", expectedDiscoKeyHex, parsed.serverDiscoKeyHex)
                }
                if (parsed.serverDiscoKeyHex != null) {
                    assertFalse(
                        "[$name] NodeKey and DiscoKey must be separate (p != k)",
                        parsed.serverPublicKeyHex.equals(parsed.serverDiscoKeyHex, ignoreCase = true)
                    )
                }
                if (expectedRegionId != 0) {
                    assertEquals("[$name] RegionID mismatch", expectedRegionId, parsed.derpRegionId)
                }
                assertEquals("[$name] HasEmbeddedRegion mismatch", hasEmbeddedRegion, parsed.hasEmbeddedRegion)
            }

            if (expectedClassification == "LEGACY_REISSUE_REQUIRED") {
                assertFalse("[$name] Legacy token must NEVER be connectable", parsed.isConnectable)
                val validationState = TokenParser.validate(token)
                assertTrue("[$name] Validation state must be LegacyReissueRequired", validationState is TokenValidationState.LegacyReissueRequired)
            }

            if (expectedClassification == "EXPIRED") {
                assertFalse("[$name] Expired token must NEVER be connectable", parsed.isConnectable)
                assertTrue("[$name] isExpired must be true", parsed.isExpired)
                val validationState = TokenParser.validate(token)
                assertTrue("[$name] Validation state must be Expired", validationState is TokenValidationState.Expired)
            }

            if (expectedClassification == "INVALID") {
                assertFalse("[$name] Invalid token must NEVER be connectable", parsed.isConnectable)
                if (expectedErrorCode.isNotEmpty()) {
                    assertEquals("[$name] ErrorCode mismatch", expectedErrorCode, parsed.errorCode.name)
                }
                val validationState = TokenParser.validate(token)
                assertTrue("[$name] Validation state must be Invalid", validationState is TokenValidationState.Invalid)
            }
        }
    }

    @Test
    fun testDerpRegionDisplayNames() {
        // No city names: the app cannot know them for a fetched DERP map
        // (the old table called region 6 "London" and 8 "Toronto").
        val cases = listOf(
            1 to "DERP region 1",
            6 to "DERP region 6",
            8 to "DERP region 8",
            302 to "DERP region 302"
        )

        for ((regionId, expectedName) in cases) {
            val parsed = com.tailcat.vpn.core.token.ParsedToken(
                rawToken = "tc...",
                classification = TokenClassification.VALID_OFFICIAL_SHORT,
                derpRegionId = regionId
            )
            assertEquals(expectedName, parsed.regionDisplayName)
        }

        val embedded = com.tailcat.vpn.core.token.ParsedToken(
            rawToken = "tc...",
            classification = TokenClassification.VALID_OFFICIAL_RESOLVED,
            derpRegionId = 1,
            hasEmbeddedRegion = true
        )
        assertEquals("Embedded DERP map", embedded.regionDisplayName)
    }

    @Test
    fun testRejectsInsecureForTestsNode() {
        val parsed = TokenParser.parse(INSECURE_FOR_TESTS_TOKEN)
        assertEquals(TokenClassification.INVALID, parsed.classification)
        assertEquals(
            com.tailcat.vpn.core.token.TokenErrorCode.ERR_INVALID_STRUCTURED_REGION,
            parsed.errorCode
        )
        assertTrue(parsed.errorMessage!!.contains("InsecureForTests"))
        assertFalse(parsed.isConnectable)
    }

    @Test
    fun testRejectsUnknownEmbeddedNodeField() {
        val parsed = TokenParser.parse(UNKNOWN_NODE_FIELD_TOKEN)
        assertEquals(TokenClassification.INVALID, parsed.classification)
        assertEquals(
            com.tailcat.vpn.core.token.TokenErrorCode.ERR_INVALID_STRUCTURED_REGION,
            parsed.errorCode
        )
        assertFalse(parsed.isConnectable)
    }

    @Test
    fun testRejectsLoopbackDerpEndpoint() {
        val parsed = TokenParser.parse(LOOPBACK_DERP_TOKEN)
        assertEquals(TokenClassification.INVALID, parsed.classification)
        assertTrue(parsed.errorMessage!!.contains("loopback"))
        assertFalse(parsed.isConnectable)
    }

    @Test
    fun testRejectsLinkLocalDerpEndpoint() {
        val parsed = TokenParser.parse(LINK_LOCAL_DERP_TOKEN)
        assertEquals(TokenClassification.INVALID, parsed.classification)
        assertTrue(parsed.errorMessage!!.contains("link-local"))
        assertFalse(parsed.isConnectable)
    }

    @Test
    fun testRejectsInteriorWhitespaceFromWrappedPaste() {
        // Use a known-valid fixture token so the only defect is the wrapping.
        val stream = javaClass.classLoader?.getResourceAsStream("token_fixtures.json")
        assertNotNull("Canonical token fixture corpus was not found", stream)
        val jsonText = stream!!.bufferedReader().use { it.readText() }
        val array = JSONArray(jsonText)
        var valid = ""
        for (i in 0 until array.length()) {
            val obj = array.getJSONObject(i)
            val cls = obj.getString("expectedClassification")
            if (cls == "VALID_OFFICIAL_SHORT" || cls == "VALID_OFFICIAL_RESOLVED") {
                valid = obj.getString("token")
                break
            }
        }
        assertTrue("No valid fixture token available", valid.isNotEmpty())
        // Simulate a chat-app line wrap: newline plus two spaces mid-payload.
        val mid = valid.length / 2
        val wrapped = listOf(
            valid.substring(0, mid) + "\n  " + valid.substring(mid),
            valid.substring(0, mid) + "\t" + valid.substring(mid),
            valid.substring(0, mid) + " " + valid.substring(mid)
        )
        for (token in wrapped) {
            val parsed = TokenParser.parse(token)
            assertEquals(TokenClassification.INVALID, parsed.classification)
            assertEquals(
                com.tailcat.vpn.core.token.TokenErrorCode.ERR_WHITESPACE,
                parsed.errorCode
            )
            assertTrue(parsed.errorMessage!!.contains("pasting"))
            assertFalse(parsed.isConnectable)
            val state = TokenParser.validate(token)
            assertTrue(state is TokenValidationState.Invalid)
        }
    }

    @Test
    fun rejectsTrailingDotLoopbackColonHostNoneHostAndUnsafeNat64Derp() {
        fun cborBytes(b: ByteArray): ByteArray = byteArrayOf((0x40 + 24).toByte(), b.size.toByte()) + b
        fun cborText(s: String): ByteArray {
            val utf8 = s.toByteArray(Charsets.UTF_8)
            return when {
                utf8.size <= 23 -> byteArrayOf((0x60 + utf8.size).toByte()) + utf8
                utf8.size <= 255 -> byteArrayOf((0x60 + 24).toByte(), utf8.size.toByte()) + utf8
                else -> byteArrayOf((0x60 + 25).toByte(), (utf8.size shr 8).toByte(), (utf8.size and 0xff).toByte()) + utf8
            }
        }
        fun tokenWithDerpNode(fields: List<Pair<String, String>>): String {
            val p = ByteArray(32) { (it + 1).toByte() }
            val k = ByteArray(32) { (it + 33).toByte() }
            var nodeBytes = byteArrayOf((0xA0 + fields.size).toByte())
            for ((fk, fv) in fields) {
                nodeBytes += cborText(fk) + cborText(fv)
            }
            val regionBytes = byteArrayOf(0xA2.toByte()) +
                cborText("i") + byteArrayOf(0x18, 0x01) +
                cborText("N") + byteArrayOf(0x81.toByte()) + nodeBytes
            val top = byteArrayOf(0xA3.toByte()) +
                cborText("p") + cborBytes(p) +
                cborText("k") + cborBytes(k) +
                cborText("r") + byteArrayOf(0x81.toByte()) + regionBytes
            return "tc" + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(top)
        }

        // Control: valid embedded region passes so the negative cases below
        // actually reach the endpoint checks instead of failing on structure.
        val control = TokenParser.parse(tokenWithDerpNode(listOf("h" to "derp.example", "4" to "none")))
        assertEquals(TokenClassification.VALID_OFFICIAL_RESOLVED, control.classification)
        assertTrue(control.isConnectable)

        val badCases = listOf(
            "trailing dot localhost" to listOf("h" to "localhost."),
            "colon host" to listOf("h" to "derp.example:443"),
            "none host" to listOf("h" to "none"),
            "nat64 loopback" to listOf("h" to "derp.example", "6" to "64:ff9b::127.0.0.1"),
            "local-use nat64" to listOf("h" to "derp.example", "6" to "64:ff9b:1::1"),
            "ipv4-compatible ipv6" to listOf("h" to "derp.example", "6" to "::1.1.1.1"),
            "non-ascii U+0130 host" to listOf("h" to "\u0130p6-localhost"),
            "non-ascii ipv4 digits" to listOf("h" to "derp.example", "4" to "\u0661.\u0661.\u0661.\u0661"),
            "invalid ipv6 zero-group ellipsis" to listOf("h" to "derp.example", "6" to "1:2:3:4:5:6:7::8"),
            "ipv6 link-local with zone" to listOf("h" to "derp.example", "6" to "fe80::1%eth0"),
            "ipv6 empty zone" to listOf("h" to "derp.example", "6" to "2001:db8::1%")
        )
        for ((name, fields) in badCases) {
            val parsed = TokenParser.parse(tokenWithDerpNode(fields))
            assertEquals("Expected INVALID for $name", TokenClassification.INVALID, parsed.classification)
            assertEquals(
                "Expected ERR_INVALID_STRUCTURED_REGION for $name (${parsed.errorMessage})",
                com.tailcat.vpn.core.token.TokenErrorCode.ERR_INVALID_STRUCTURED_REGION,
                parsed.errorCode
            )
            assertFalse(parsed.isConnectable)
        }

        // Valid IPv6 forms must still parse without invoking DNS.
        val validV6 = TokenParser.parse(tokenWithDerpNode(listOf("h" to "derp.example", "6" to "2001:db8::1")))
        assertEquals(TokenClassification.VALID_OFFICIAL_RESOLVED, validV6.classification)

        // Nested map key > 128 bytes must be rejected as ERR_CBOR_MALFORMED.
        val overKey = "k".repeat(129)
        val overKeyParsed = TokenParser.parse(tokenWithDerpNode(listOf("h" to "derp.example", overKey to "v")))
        assertEquals(TokenClassification.INVALID, overKeyParsed.classification)
        assertEquals(com.tailcat.vpn.core.token.TokenErrorCode.ERR_CBOR_MALFORMED, overKeyParsed.errorCode)

        // Error messages must not echo attacker-supplied field names, and
        // ParsedToken.toString() must redact rawToken.
        val secretField = "secret_unknown_field"
        val unknownParsed = TokenParser.parse(tokenWithDerpNode(listOf("h" to "derp.example", secretField to "v")))
        assertEquals(TokenClassification.INVALID, unknownParsed.classification)
        assertFalse(unknownParsed.errorMessage.orEmpty().contains(secretField))
        assertFalse(control.toString().contains(control.rawToken))
        assertTrue(control.toString().contains("<redacted>"))
    }

    companion object {
        private const val INSECURE_FOR_TESTS_TOKEN =
            "tco2FrWCAhIiMkJSYnKCkqKywtLi8wMTIzNDU2Nzg5Ojs8PT4_QGFwWCABAgMEBQYHCAkKCwwNDg8QERITFBUWFxgZGhscHR4fIGFygaJhToGiYWhsZGVycC5leGFtcGxlYXj1YWkB"

        private const val UNKNOWN_NODE_FIELD_TOKEN =
            "tco2FrWCAhIiMkJSYnKCkqKywtLi8wMTIzNDU2Nzg5Ojs8PT4_QGFwWCABAgMEBQYHCAkKCwwNDg8QERITFBUWFxgZGhscHR4fIGFygaJhToGiYWhsZGVycC5leGFtcGxlYXpkc3NyZmFpAQ"

        private const val LOOPBACK_DERP_TOKEN =
            "tco2FrWCAhIiMkJSYnKCkqKywtLi8wMTIzNDU2Nzg5Ojs8PT4_QGFwWCABAgMEBQYHCAkKCwwNDg8QERITFBUWFxgZGhscHR4fIGFygaJhToGiYTRpMTI3LjAuMC4xYWhsZGVycC5leGFtcGxlYWkB"

        private const val LINK_LOCAL_DERP_TOKEN =
            "tco2FrWCAhIiMkJSYnKCkqKywtLi8wMTIzNDU2Nzg5Ojs8PT4_QGFwWCABAgMEBQYHCAkKCwwNDg8QERITFBUWFxgZGhscHR4fIGFygaJhToGiYTRvMTY5LjI1NC4xNjkuMjU0YWhsZGVycC5leGFtcGxlYWkB"
    }
}

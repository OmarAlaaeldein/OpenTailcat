package com.tailcat.vpn.core.dns

import com.tailcat.vpn.R
import com.tailcat.vpn.ui.text.uiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DnsValidatorTest {

    @Test
    fun testValidIPv4Addresses() {
        val validIps = listOf(
            "1.1.1.1",
            "8.8.8.8",
            "9.9.9.9",
            "1.0.0.1",
            "8.8.4.4",
            "149.112.112.112",
            "208.67.222.222"
        )

        for (ip in validIps) {
            val result = DnsValidator.validate(ip)
            assertTrue("Expected '$ip' to be valid IPv4", result is DnsValidationResult.Valid)
            val valid = result as DnsValidationResult.Valid
            assertEquals(ip, valid.ip)
            assertFalse("Expected IPv4 flag to be false for $ip", valid.isIpv6)
            assertTrue(DnsValidator.isValid(ip))
        }
    }

    @Test
    fun testValidIPv6Addresses() {
        val validIps = listOf(
            "2606:4700:4700::1111",
            "2001:4860:4860::8888",
            "2620:fe::fe",
            "2606:4700:4700::1001",
            "2001:4860:4860::8844",
            "2001:4860:4860::5353"
        )

        for (ip in validIps) {
            val result = DnsValidator.validate(ip)
            assertTrue("Expected '$ip' to be valid IPv6", result is DnsValidationResult.Valid)
            val valid = result as DnsValidationResult.Valid
            assertTrue("Expected IPv6 flag to be true for $ip", valid.isIpv6)
            assertTrue(DnsValidator.isValid(ip))
        }
    }

    @Test
    fun testInvalidIPv4OctetsAndRanges() {
        val invalidIps = listOf(
            "256.1.1.1",
            "1.256.1.1",
            "1.1.256.1",
            "1.1.1.256",
            "1.1.1.1.1",
            "1.1.1",
            "1.1",
            "1",
            "1.1.1.-1",
            "1.1.1.a",
            "1.1.1.300",
            "999.999.999.999",
            "+1.1.1.1"
        )

        for (ip in invalidIps) {
            val result = DnsValidator.validate(ip)
            assertTrue("Expected '$ip' to be rejected", result is DnsValidationResult.Invalid)
            assertFalse(DnsValidator.isValid(ip))
        }
    }

    @Test
    fun testLeadingZeroesRejected() {
        val leadingZeroIps = listOf(
            "01.1.1.1",
            "1.01.1.1",
            "1.1.001.1",
            "192.168.01.1"
        )

        for (ip in leadingZeroIps) {
            val result = DnsValidator.validate(ip)
            assertTrue("Expected leading zero IP '$ip' to be rejected", result is DnsValidationResult.Invalid)
            assertFalse(DnsValidator.isValid(ip))
        }
    }

    @Test
    fun testLoopbackMulticastAndBroadcastRejected() {
        val unusable = listOf(
            "127.0.0.1",
            "127.0.0.53",
            "0.0.0.0",
            "255.255.255.255",
            "224.0.0.1",
            "239.255.255.250",
            "::1",
            "::"
        )

        for (ip in unusable) {
            val result = DnsValidator.validate(ip)
            assertTrue("Expected unusable IP '$ip' to be rejected", result is DnsValidationResult.Invalid)
            assertFalse(DnsValidator.isValid(ip))
        }
    }

    @Test
    fun testPrivateCgnatAndLinkLocalIpv4Rejected() {
        // The live gateway's allowProxyDest rejects private destinations, so
        // these must never be accepted as tunnel DNS servers.
        val privateIps = listOf(
            "10.0.0.1",
            "10.255.255.255",
            "172.16.0.1",
            "172.31.255.255",
            "192.168.1.1",
            "192.168.0.1",
            "100.64.0.1",
            "100.127.255.255",
            "169.254.10.20",
            "169.254.169.254"
        )

        for (ip in privateIps) {
            val result = DnsValidator.validate(ip)
            assertTrue("Expected private/CGNAT/link-local IP '$ip' to be rejected", result is DnsValidationResult.Invalid)
            assertFalse(DnsValidator.isValid(ip))
        }
    }

    @Test
    fun testPrivateRangeBoundariesStillValidGlobals() {
        // Just outside the rejected ranges: must remain usable.
        val boundaryGlobals = listOf(
            "11.0.0.1",
            "172.15.255.255",
            "172.32.0.1",
            "100.63.255.255",
            "100.128.0.1",
            "169.253.255.255",
            "169.255.0.1",
            "1.1.1.1",
            "9.9.9.9"
        )

        for (ip in boundaryGlobals) {
            val result = DnsValidator.validate(ip)
            assertTrue("Expected boundary global IP '$ip' to stay valid", result is DnsValidationResult.Valid)
            assertTrue(DnsValidator.isValid(ip))
        }
    }

    @Test
    fun testUniqueLocalAndSiteLocalIpv6Rejected() {
        val unusable = listOf(
            "fc00::1",
            "fd00::53",
            "fd12:3456::1",
            "fec0::1"
        )

        for (ip in unusable) {
            val result = DnsValidator.validate(ip)
            assertTrue("Expected ULA/site-local IP '$ip' to be rejected", result is DnsValidationResult.Invalid)
            assertFalse(DnsValidator.isValid(ip))
        }
    }

    @Test
    fun testGlobalIpv6ResolversStillValid() {
        val globals = listOf(
            "2606:4700:4700::1111",
            "2001:4860:4860::8888"
        )

        for (ip in globals) {
            val result = DnsValidator.validate(ip)
            assertTrue("Expected global IPv6 '$ip' to stay valid", result is DnsValidationResult.Valid)
            assertTrue(DnsValidator.isValid(ip))
        }
    }

    @Test
    fun testHostnamesAndMalformedStringsRejected() {
        val malformed = listOf(
            "",
            "   ",
            "dns.google.com",
            "one.one.one.one",
            "https://1.1.1.1",
            "1.1.1.1:53",
            "1.1.1.1/24",
            "1.1.1.1/32",
            "fe80::1",
            "fe80::1%eth0",
            "fe80::1%lo",
            "[2001:db8::1]:53"
        )

        for (raw in malformed) {
            val result = DnsValidator.validate(raw)
            assertTrue("Expected malformed input '$raw' to be rejected", result is DnsValidationResult.Invalid)
            assertFalse(DnsValidator.isValid(raw))
        }
    }

    @Test
    fun ipv6ResolverIsRejectedWithoutGatewayIpv6Egress() {
        val v6 = DnsValidator.validate("2606:4700:4700::1111") as DnsValidationResult.Valid
        val v4 = DnsValidator.validate("1.1.1.1") as DnsValidationResult.Valid

        assertEquals(
            uiText(R.string.dns_gateway_no_ipv6, "2606:4700:4700::1111"),
            DnsValidator.gatewayRejectionText(v6, ipv6Egress = false)
        )
        assertEquals(null, DnsValidator.gatewayRejectionText(v6, ipv6Egress = true))
        assertEquals(null, DnsValidator.gatewayRejectionText(v4, ipv6Egress = false))
        assertEquals(null, DnsValidator.gatewayRejectionText(v4, ipv6Egress = true))
    }

    @Test
    fun rejectionReasonsComeFromStringResources() {
        // Technical values (ranges, typed octets) are passed as text so they
        // keep Latin digits in every language.
        val cases = listOf(
            "" to uiText(R.string.dns_err_empty),
            "1.1.1.1/32" to uiText(R.string.dns_err_plain_ip),
            "1.1.1.1:53" to uiText(R.string.dns_err_no_port),
            "dns.google" to uiText(R.string.dns_err_domain),
            "1234" to uiText(R.string.dns_err_format),
            "1.1.1" to uiText(R.string.dns_err_ipv4_octet_count),
            "1.1.1.1234" to uiText(R.string.dns_err_ipv4_octet_invalid, "1234"),
            "1.1.1.01" to uiText(R.string.dns_err_ipv4_leading_zero),
            "1.1.1.256" to uiText(R.string.dns_err_ipv4_octet_range, "256"),
            "127.0.0.1" to uiText(R.string.dns_err_loopback),
            "10.1.2.3" to uiText(R.string.dns_err_private, "10.0.0.0/8"),
            "172.16.0.1" to uiText(R.string.dns_err_private, "172.16.0.0/12"),
            "192.168.1.1" to uiText(R.string.dns_err_private, "192.168.0.0/16"),
            "zz::1" to uiText(R.string.dns_err_ipv6_format),
            "::1" to uiText(R.string.dns_err_ipv6_loopback),
            "2001:db8::53" to uiText(R.string.dns_err_documentation_ipv6, "2001:db8::/32"),
            "3fff::1" to uiText(R.string.dns_err_documentation_ipv6, "3fff::/20"),
            // Well-known NAT64 reuses the IPv4 reason for the embedded address.
            "64:ff9b::a01:203" to uiText(R.string.dns_err_private, "10.0.0.0/8")
        )
        for ((input, expected) in cases) {
            assertEquals("reason for '$input'", DnsValidationResult.Invalid(expected), DnsValidator.validate(input))
        }
    }

    @Test
    fun reservedDocumentationNat64AndBracketsRejected() {
        val rejected = listOf(
            "0.0.0.1",
            "192.0.0.1",
            "192.0.2.1",
            "198.18.0.1",
            "198.51.100.1",
            "203.0.113.1",
            "240.0.0.1",
            "100::1",
            "2001:db8::53",
            "::1.1.1.1",
            "64:ff9b::127.0.0.1",
            "64:ff9b:1::1",
            "[1.1.1.1]",
            "[2606:4700:4700::1111]",
            "2606:4700:4700::1111%eth0"
        )
        for (ip in rejected) {
            val result = DnsValidator.validate(ip)
            assertTrue("Expected '$ip' to be rejected", result is DnsValidationResult.Invalid)
        }
    }

    @Test
    fun digitsOfOtherScriptsAreNotAnIpAddress() {
        // Arabic-Indic and full-width digits pass Char.isDigit() and toIntOrNull().
        for (ip in listOf("١.١.١.١", "１.１.１.１", "1.1.1.١", "8.8.8.८")) {
            assertFalse("Expected '$ip' to be rejected", DnsValidator.isValid(ip))
        }
    }

    @Test
    fun tunnelledAndDocumentationIpv6PrefixesAreRejected() {
        for (ip in listOf("3fff::1", "3fff:fff:ffff::1", "2002:808:808::1", "2001::1", "2001:0:4136:e378::1")) {
            assertFalse("Expected '$ip' to be rejected", DnsValidator.isValid(ip))
        }
        // Neighbouring space stays usable.
        for (ip in listOf("3fff:1000::1", "2001:4860:4860::8888", "2003::1")) {
            assertTrue("Expected '$ip' to be valid", DnsValidator.isValid(ip))
        }
    }
}

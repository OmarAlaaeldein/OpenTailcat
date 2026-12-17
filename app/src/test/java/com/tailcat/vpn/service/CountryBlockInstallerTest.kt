package com.tailcat.vpn.service

import com.tailcat.vpn.R
import com.tailcat.vpn.core.geo.CountryRanges
import com.tailcat.vpn.ui.text.UiText
import com.tailcat.vpn.ui.text.uiText
import java.io.ByteArrayInputStream
import java.io.FileNotFoundException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CountryBlockInstallerTest {

    private val ranges = CountryRanges {
        ByteArrayInputStream("CN 1.0.1.0/24 1.0.2.0/23\nKP 175.45.176.0/22\n".toByteArray())
    }

    private class RecordingEngine(private val failure: Throwable? = null) {
        val calls = mutableListOf<Pair<String, String>>()
        fun set(prefixes: String, resolverIp: String) {
            calls += prefixes to resolverIp
            failure?.let { throw it }
        }
    }

    @Test
    fun handsTheSelectedPrefixesAndTheResolverToTheEngine() {
        val engine = RecordingEngine()
        CountryBlockInstaller.install(setOf("CN", "KP"), "1.1.1.1", ranges, engine::set)
        assertEquals(listOf("1.0.1.0/24 1.0.2.0/23 175.45.176.0/22" to "1.1.1.1"), engine.calls)
    }

    @Test
    fun anEmptySelectionStillClearsAnyEarlierList() {
        val engine = RecordingEngine()
        CountryBlockInstaller.install(emptySet(), "1.1.1.1", ranges, engine::set)
        assertEquals(listOf("" to "1.1.1.1"), engine.calls)
    }

    @Test
    fun anEmptySelectionDoesNotNeedTheData() {
        val missing = CountryRanges { throw FileNotFoundException("country_ranges.txt") }
        val engine = RecordingEngine()
        CountryBlockInstaller.install(emptySet(), "1.1.1.1", missing, engine::set)
        assertEquals(1, engine.calls.size)
    }

    @Test
    fun dataThatCannotBeLoadedAbandonsTheStartWithoutCallingTheEngine() {
        val missing = CountryRanges { throw FileNotFoundException("country_ranges.txt") }
        val engine = RecordingEngine()
        val failure = assertThrows(PermanentStartFailure::class.java) {
            CountryBlockInstaller.install(setOf("CN"), "1.1.1.1", missing, engine::set)
        }
        assertTrue(failure.message!!.contains("Blocked-country data"))
        val text = failure.text as UiText.Res
        assertEquals(R.string.country_install_data_failed, text.id)
        // Calling the engine with an empty list here would silently connect unfiltered.
        assertTrue("the engine must not be called", engine.calls.isEmpty())
    }

    @Test
    fun malformedDataAbandonsTheStartWithoutCallingTheEngine() {
        val corrupt = CountryRanges { ByteArrayInputStream("not a country line\n".toByteArray()) }
        val engine = RecordingEngine()
        assertThrows(PermanentStartFailure::class.java) {
            CountryBlockInstaller.install(setOf("CN"), "1.1.1.1", corrupt, engine::set)
        }
        assertTrue(engine.calls.isEmpty())
    }

    @Test
    fun aSelectedCountryWithNoDataAbandonsTheStartWithoutCallingTheEngine() {
        val engine = RecordingEngine()
        val failure = assertThrows(PermanentStartFailure::class.java) {
            CountryBlockInstaller.install(setOf("CN", "QQ"), "1.1.1.1", ranges, engine::set)
        }
        assertTrue(failure.message, failure.message!!.contains("QQ"))
        assertEquals(uiText(R.string.country_install_no_ranges, "QQ"), failure.text)
        // Installing only the known countries would connect without part of the filter.
        assertTrue("the engine must not be called", engine.calls.isEmpty())
    }

    @Test
    fun aListTheEngineRejectsAbandonsTheStartWithItsMessage() {
        val engine = RecordingEngine(IllegalStateException("DNS resolver 1.0.1.9 is inside a blocked country"))
        val failure = assertThrows(PermanentStartFailure::class.java) {
            CountryBlockInstaller.install(setOf("CN"), "1.0.1.9", ranges, engine::set)
        }
        assertEquals("DNS resolver 1.0.1.9 is inside a blocked country", failure.message)
        // The engine's message is shown untranslated.
        assertEquals(
            UiText.Raw("DNS resolver 1.0.1.9 is inside a blocked country"),
            failure.text
        )
    }

    @Test
    fun aRejectionWithoutAMessageFallsBackToTheGenericText() {
        val engine = RecordingEngine(IllegalStateException())
        val failure = assertThrows(PermanentStartFailure::class.java) {
            CountryBlockInstaller.install(setOf("CN"), "1.1.1.1", ranges, engine::set)
        }
        assertEquals("The blocked-country list was rejected", failure.message)
        assertEquals(uiText(R.string.country_install_rejected), failure.text)
    }
}

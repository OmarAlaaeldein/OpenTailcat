package com.tailcat.vpn.ui.text

import com.tailcat.vpn.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class UiTextTest {

    @Test
    fun resourceTextIsStructurallyEqual() {
        assertEquals(UiText.Res(R.string.common_close), uiText(R.string.common_close))
        assertEquals(
            UiText.Res(R.string.common_close, listOf("a", 1)),
            uiText(R.string.common_close, "a", 1)
        )
        assertNotEquals(uiText(R.string.common_close), uiText(R.string.common_cancel))
    }

    @Test
    fun pluralTextUsesCountAsTheDefaultArgument() {
        val text = pluralText(R.plurals.common_devices, 3) as UiText.Plural
        assertEquals(3, text.count)
        assertEquals(listOf<Any>(3), text.args)

        val explicit = pluralText(R.plurals.common_devices, 2, "x") as UiText.Plural
        assertEquals(listOf<Any>("x"), explicit.args)
    }

    @Test
    fun userFacingExceptionKeepsItsText() {
        val text = uiText(R.string.common_request_failed)
        assertEquals(text, UiTextException(text).toUiText(R.string.common_unknown))
    }

    @Test
    fun otherErrorsShowTheirRawMessageOrTheFallback() {
        assertEquals(UiText.Raw("native says no"), IllegalStateException("native says no").toUiText(R.string.common_unknown))
        assertEquals(UiText.Res(R.string.common_unknown), IllegalStateException().toUiText(R.string.common_unknown))
        assertEquals(UiText.Res(R.string.common_unknown), IllegalStateException("  ").toUiText(R.string.common_unknown))
    }

    @Test
    fun isolatesWrapTechnicalValues() {
        assertEquals("\u2066192.0.2.1\u2069", isolateLtr("192.0.2.1"))
    }
}

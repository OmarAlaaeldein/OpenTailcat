package com.tailcat.vpn.core.model

/**
 * The device's own public address. [ip] holds either an IP literal or one of
 * the placeholders [NOT_CHECKED] / [UNAVAILABLE]; the UI shows translated text
 * for the placeholders (see `TelemetryDisplay.deviceIpText`), so they are
 * stable markers, not display text.
 */
data class EgressInfo(
    val ip: String = NOT_CHECKED,
    val country: String? = null,
    val city: String? = null,
    val isChecking: Boolean = false
) {
    companion object {
        /** No lookup has run yet. */
        const val NOT_CHECKED = "Not checked"

        /** The last lookup failed. */
        const val UNAVAILABLE = "Unavailable"
    }
}

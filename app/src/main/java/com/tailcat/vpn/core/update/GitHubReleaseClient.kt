package com.tailcat.vpn.core.update

import com.tailcat.vpn.BuildConfig
import com.tailcat.vpn.R
import com.tailcat.vpn.core.net.AppHttp
import com.tailcat.vpn.ui.text.UiTextException
import com.tailcat.vpn.ui.text.uiText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/**
 * Fetches the latest GitHub release with system TLS (not PinnedHttps —
 * those pins are for Cloudflare speed-test endpoints only).
 *
 * Failures the app detects are [UiTextException]s; network and JSON errors
 * keep their platform message.
 */
object GitHubReleaseClient {

    private val LATEST_URL =
        "https://api.github.com/repos/${BuildConfig.REPO_SLUG}/releases/latest"
    private const val TIMEOUT_MS = 8_000
    private const val MAX_BODY_BYTES = 1024 * 1024

    suspend fun fetchLatest(): Result<LatestRelease> = withContext(Dispatchers.IO) {
        runCatching {
            val connection = AppHttp.open(LATEST_URL)
            try {
                connection.connectTimeout = TIMEOUT_MS
                connection.readTimeout = TIMEOUT_MS
                connection.requestMethod = "GET"
                connection.useCaches = false
                connection.setRequestProperty("Accept", "application/vnd.github+json")
                connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                connection.setRequestProperty(
                    "User-Agent",
                    "OpenTailcat-Android/${BuildConfig.VERSION_NAME}"
                )
                val code = connection.responseCode
                if (code !in 200..299) {
                    throw UiTextException(
                        when (code) {
                            403, 429 -> uiText(R.string.update_error_github_rate_limit, code.toString())
                            404 -> uiText(R.string.update_error_no_release)
                            else -> uiText(R.string.update_error_github_http, code.toString())
                        }
                    )
                }
                val body = connection.inputStream.use { input ->
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        if (out.size() + n > MAX_BODY_BYTES) {
                            throw UiTextException(uiText(R.string.update_error_metadata_too_large))
                        }
                        out.write(buf, 0, n)
                    }
                    out.toString(Charsets.UTF_8.name())
                }
                LatestRelease.parse(body)
            } finally {
                connection.disconnect()
            }
        }
    }
}

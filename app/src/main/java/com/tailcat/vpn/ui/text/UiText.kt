package com.tailcat.vpn.ui.text

import android.content.Context
import android.content.res.Resources
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext

/**
 * User-facing text that is resolved against the current locale only when it is
 * shown, so code without a Context (controllers, validators, view models) can
 * still produce translated messages.
 *
 * Arguments may themselves be [UiText]; they are resolved first. Equality is
 * structural, so JVM tests can compare against `UiText.Res(R.string.x, ...)`
 * without loading resources.
 */
sealed interface UiText {
    /** A string resource, formatted with [args] when there are any. */
    data class Res(@StringRes val id: Int, val args: List<Any> = emptyList()) : UiText

    /** A plurals resource chosen by [count] and formatted with [args]. */
    data class Plural(@PluralsRes val id: Int, val count: Int, val args: List<Any>) : UiText

    /**
     * Text that is already final, such as an error message produced by the
     * native engine or a value the user typed. It is shown as is.
     */
    data class Raw(val value: String) : UiText
}

/** A string resource with optional format arguments. */
fun uiText(@StringRes id: Int, vararg args: Any): UiText = UiText.Res(id, args.toList())

/**
 * A plurals resource. With no [args], [count] is also the only format
 * argument, which suits the usual `%d items` pattern.
 */
fun pluralText(@PluralsRes id: Int, count: Int, vararg args: Any): UiText =
    UiText.Plural(id, count, if (args.isEmpty()) listOf(count) else args.toList())

fun UiText.resolve(context: Context): String = resolve(context.resources)

fun UiText.resolve(resources: Resources): String = when (this) {
    is UiText.Res ->
        if (args.isEmpty()) resources.getString(id) else resources.getString(id, *resolveArgs(args, resources))
    is UiText.Plural -> resources.getQuantityString(id, count, *resolveArgs(args, resources))
    is UiText.Raw -> value
}

/** Resolves in composition; recomposes when the configuration (locale) changes. */
@Composable
@ReadOnlyComposable
fun UiText.asString(): String {
    LocalConfiguration.current
    return resolve(LocalContext.current.resources)
}

private fun resolveArgs(args: List<Any>, resources: Resources): Array<Any> =
    args.map { if (it is UiText) it.resolve(resources) else it }.toTypedArray()

/**
 * An exception whose message is meant for the user. Code that shows errors
 * reads [text] through [toUiText] instead of [Throwable.message].
 */
class UiTextException(val text: UiText, cause: Throwable? = null) : Exception(text.toString(), cause)

/**
 * The user-facing text for this error: the [UiText] of a [UiTextException],
 * otherwise the raw message (native and platform errors are not translated),
 * or [fallback] when there is no message.
 */
fun Throwable.toUiText(@StringRes fallback: Int): UiText = when {
    this is UiTextException -> text
    message.isNullOrBlank() -> UiText.Res(fallback)
    else -> UiText.Raw(message!!)
}

package io.github.ayfri.lithe

/**
 * This value, which the code knows isn't null, without checking it: a `!!` brings `NullPointerException` and the exception classes it extends into the
 * client. A value that is null after all fails at its first use, like it would in JavaScript.
 */
@Suppress("NOTHING_TO_INLINE")
internal inline fun <T : Any> T?.known(): T = unsafeCast<T>()

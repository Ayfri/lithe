package io.github.ayfri.lithe

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composer
import kotlin.jvm.JvmInline

/** Receiver of an element's attribute block. Every call is memoized by position, so a call site makes the same calls in the same order on every composition. */
@JvmInline
value class ElementScope internal constructor(internal val composer: Composer)

/** `null` removes the attribute, `""` renders as a bare attribute (`<button disabled>`). */
expect fun ElementScope.attr(name: String, value: String?)

/** Listener for a standard DOM event (`"click"`), absent from the server output. */
expect fun ElementScope.on(type: String, listener: () -> Unit)

@Composable
expect fun Element(tag: String, attrs: ElementScope.() -> Unit, content: @Composable () -> Unit)

@Composable
expect fun Text(value: String)

/** A fully static subtree written as HTML, [html] holds exactly one top-level element. */
@Composable
expect fun StaticHtml(html: String)

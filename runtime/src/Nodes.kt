package io.github.ayfri.lithe

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composer
import kotlin.jvm.JvmInline

/** Receiver of an element's attribute block. Every call is memoized by position, so a call site makes the same calls in the same order on every composition. */
@JvmInline
value class ElementScope internal constructor(internal val composer: Composer)

/** `null` removes the attribute, `""` renders as a bare attribute (`<button disabled>`). */
expect fun ElementScope.attr(name: String, value: String?)

/**
 * Every attribute of an element that spreads a map, in one call: names that leave the map are removed, a `null` value leaves its attribute out. It can't be
 * mixed with [attr] on the same element, both would write the same names.
 */
expect fun ElementScope.attributes(values: Map<String, String?>)

/** Listener for a standard DOM event (`"click"`), absent from the server output. */
expect fun ElementScope.on(type: String, listener: () -> Unit)

@Composable
expect fun Element(tag: String, attrs: ElementScope.() -> Unit, content: @Composable () -> Unit)

/** An element whose content is [html], written without escaping. */
@Composable
expect fun RawElement(tag: String, attrs: ElementScope.() -> Unit, html: String)

@Composable
expect fun Text(value: String)

/** An HTML comment, [text] is what sits between `<!--` and `-->` and never changes. */
@Composable
expect fun Comment(text: String)

/** A fully static subtree written as HTML, [html] holds exactly one top-level element. */
@Composable
expect fun StaticHtml(html: String)

package io.github.ayfri.lithe

/**
 * Where components render: the DOM in the browser, an HTML string on the JVM. Components receive it as a context parameter, `context(_: Ui)`, and call the
 * functions below ([Element], [Text], [Choose] and the others), which build nodes in document order. Dynamic values are lambdas, which the browser runs
 * again when the state they read changes.
 *
 * A `.lithe` file compiles to such a function, and a component written by hand in Kotlin looks the same:
 *
 * ```kotlin
 * context(_: Ui)
 * fun Counter() {
 * 	var count by state(0)
 * 	Element("button", { attr("type", "button"); on("click") { count++ } }) {
 * 		Text("Count: ")
 * 		Text { count.toString() }
 * 	}
 * }
 * ```
 *
 * See [Building nodes](https://lithe.ayfri.com/docs/reference/runtime-api#building-nodes).
 */
abstract class Ui internal constructor() {
	internal abstract fun element(tag: String, attrs: ElementScope.() -> Unit, content: () -> Unit)
	internal abstract fun rawElement(tag: String, attrs: ElementScope.() -> Unit, html: () -> String)
	internal abstract fun text(value: String)
	internal abstract fun text(value: () -> String)
	internal abstract fun comment(text: String)
	internal abstract fun staticHtml(html: String)
	internal abstract fun choose(branch: () -> Int, content: (Int) -> Unit)
	internal abstract fun key(value: () -> Any?, content: () -> Unit)
	internal abstract fun <T> each(items: () -> List<T>, key: ((T) -> Any?)?, content: (() -> T) -> Unit)
	internal abstract fun <T> await(load: suspend () -> T, pending: (() -> Unit)?, catch: ((() -> Throwable) -> Unit)?, content: (() -> T) -> Unit)
	internal abstract fun head(content: context(Ui) () -> Unit)
	internal abstract fun uniqueId(): String

	internal abstract fun tryBlock(content: () -> Unit, catch: (() -> Throwable, () -> Unit) -> Unit)

	/** Only a server render marks the content of an island, see [Island]: the browser builds what it is given. */
	internal open fun island(name: String, props: Map<String, (() -> Any?)?>, content: () -> Unit) = content()

	/** Only a server render marks the markup an island is given, see [IslandSlot]. */
	internal open fun islandSlot(name: String, content: (() -> Unit)?): (() -> Unit)? = content
}

/**
 * The attributes and listeners of one element, which the `attrs` block of [Element] receives:
 * `Element("a", { attr("href", "/docs"); attr("class") { if (active) "on" else "" } })`.
 *
 * See [Attributes and listeners](https://lithe.ayfri.com/docs/reference/runtime-api#attributes-and-listeners).
 */
abstract class ElementScope internal constructor() {
	/**
	 * An attribute that never changes: the server HTML has it already, so the browser only writes it on an element it creates. `null` removes it and `""`
	 * renders it bare (`<button disabled>`).
	 *
	 * @param name the attribute name.
	 * @param value the attribute value.
	 */
	abstract fun attr(name: String, value: String?)

	/**
	 * An attribute that follows the state its value reads: the browser writes it again when that state changes. On `<input>`, `value` and `checked` also write
	 * the property, which is what the control shows once the user touched it, and so does `selected` on `<option>`.
	 *
	 * @param name the attribute name.
	 * @param value gives the attribute value, `null` removes the attribute.
	 */
	abstract fun attr(name: String, value: () -> String?)

	/**
	 * Every attribute of an element that spreads, in one call: names that [values] no longer puts are removed, a `null` value leaves its attribute out. It
	 * can't be mixed with [attr] on the same element, both would write the same names.
	 */
	abstract fun attributes(values: SpreadValues.() -> Unit)

	/**
	 * A listener of a standard DOM event (`"click"`), absent from the server output. It assigns the `on<type>` property of the element, so a second call for
	 * the same type replaces the first one. `onEvent` gives the listener the event in the browser code.
	 *
	 * @param type the name of the event, `"click"` for `onclick`.
	 */
	abstract fun on(type: String, listener: () -> Unit)
}

/**
 * One element of the tag [tag]: [attrs] sets its attributes and listeners, [content] builds its children.
 *
 * ```kotlin
 * Element("button", { attr("type", "button"); on("click") { count++ } }) { Text("Add") }
 * ```
 *
 * @param tag the name of the element, `"button"`. Use [tagName] for a name that comes from data.
 */
context(ui: Ui)
fun Element(tag: String, attrs: ElementScope.() -> Unit = {}, content: () -> Unit = {}) = ui.element(tag, attrs, content)

/**
 * The name of a `<{expression}>` element, which can come from data: letters, digits and `-` after a lowercase letter, so it can't start more markup.
 * The elements whose content the browser reads as text aren't ones either: the markup inside one would be text, and its end tag written in an attribute
 * value would close it and start markup.
 */
fun tagName(name: String): String {
	val valid = name.isNotEmpty() && name[0] in 'a'..'z' && name.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' }
	/** The elements the HTML parser reads the content of as text, up to their end tag. A `when`, not a top-level list, so Kotlin/JS adds no file initializer. */
	val text = when (name.lowercase()) {
		"script", "style", "textarea", "title", "xmp", "iframe", "noembed", "noframes", "noscript", "plaintext" -> true
		else -> false
	}
	require(valid && !text) { "`$name` isn't an element name." }
	return name
}

/**
 * The content of a component that needs the browser, which a server render of a page with islands marks, with the [props] it was given, so that the
 * browser hydrates it alone. A component of the app that runs in the browser calls it around its body, and the compiler writes it. Nothing is marked
 * inside an island, or for a component the page doesn't hydrate by itself.
 */
context(ui: Ui)
fun Island(name: String, props: Map<String, (() -> Any?)?>, content: () -> Unit) = ui.island(name, props, content)

/**
 * The markup prop [name] of an island, `@Markup () -> Unit`, which the compiler wraps first thing in [Island]. A server render of the island writes it
 * between two comments wherever the island renders it, or in a `<template>` after the island when it doesn't, so the browser takes the HTML from the page
 * instead of running the parent. Anywhere else it is [markup] as it is.
 */
@Suppress("UNCHECKED_CAST")
context(ui: Ui)
fun <M : (() -> Unit)?> IslandSlot(name: String, markup: () -> M): () -> M {
	val content = ui.islandSlot(name, markup()) as M
	return { content }
}

@kotlin.jvm.JvmName("IslandSlotOptional")
context(_: Ui)
fun <M : (() -> Unit)?> IslandSlot(name: String, markup: (() -> M)?): (() -> M)? = markup?.let { IslandSlot(name, it) }

/** An element whose content is [html], written without escaping. */
context(ui: Ui)
fun RawElement(tag: String, attrs: ElementScope.() -> Unit = {}, html: () -> String) = ui.rawElement(tag, attrs, html)

/** A text node that never changes, written escaped. */
context(ui: Ui)
fun Text(value: String) = ui.text(value)

/** A text node that follows the state [value] reads: `Text { count.toString() }`. */
context(ui: Ui)
fun Text(value: () -> String) = ui.text(value)

/** An HTML comment, [text] is what sits between `<!--` and `-->` and never changes. */
context(ui: Ui)
fun Comment(text: String) = ui.comment(text)

/**
 * An id for an element, another one at each call, which hydration keeps the same as in the server HTML. It ties elements together, such as a label and
 * its field:
 *
 * ```kotlin
 * val id = uniqueId()
 * Element("label", { attr("for") { id } }) { Text("Name") }
 * Element("input", { attr("id") { id } })
 * ```
 *
 * In a `.lithe` file, call it in the script or in an `@val`: an expression of the markup is read again, and each call gives another id.
 *
 * Keep it in a plain `val`, not a `derived` one, which static rendering computes again at each read. Give it to an attribute as a lambda,
 * `attr("id") { id }`, which the browser writes again where its id isn't the one of the server.
 *
 * See [Unique ids](https://lithe.ayfri.com/docs/components/markup#unique-ids).
 */
context(ui: Ui)
fun uniqueId(): String = ui.uniqueId()

/** A subtree that never changes, written as HTML, [html] holds exactly one top-level element. */
context(ui: Ui)
fun StaticHtml(html: String) = ui.staticHtml(html)

/** The content of the branch [branch] picks, rebuilt when it picks another one. A negative branch shows nothing. */
context(ui: Ui)
fun Choose(branch: () -> Int, content: (Int) -> Unit) = ui.choose(branch, content)

/** [content], built again from scratch each time [value] returns something that doesn't equal the last one. */
context(ui: Ui)
fun Key(value: () -> Any?, content: () -> Unit) = ui.key(value, content)

/**
 * [content] once per item, which it reads through an accessor. [key] identifies an item, so reordering moves its nodes instead of rebuilding them.
 * Without a key an item is identified by its position.
 */
context(ui: Ui)
fun <T> Each(items: () -> List<T>, key: ((T) -> Any?)? = null, content: (() -> T) -> Unit) = ui.each(items, key, content)

/**
 * [content], and [catch] in its place when building or updating it throws: it gets the error as an accessor and a function that builds [content] again.
 * An error that nothing in [content] handles is the only kind it takes, so an event handler that throws isn't one. Static rendering takes what
 * [content] throws while it renders, and the function to try again does nothing there. The default [catch] shows nothing.
 *
 * It is what `@try { } @catch { error, retry -> }` compiles to, see [Error boundaries](https://lithe.ayfri.com/docs/components/async#error-boundaries).
 */
context(ui: Ui)
fun Try(content: () -> Unit, catch: (() -> Throwable, () -> Unit) -> Unit = { _, _ -> }) = ui.tryBlock(content, catch)

/**
 * [content] with the value [load] returns, which it reads through an accessor, [pending] while it loads and [catch] when it throws. The browser calls
 * [load] again when what it read before its first suspension changes, and shows [pending] meanwhile, or keeps the content when there is none. Static
 * rendering waits for it, and throws what it throws when there is no [catch].
 *
 * It is what `@await (val value = load()) { } @pending { } @catch (e) { }` compiles to, see
 * [Loading values](https://lithe.ayfri.com/docs/components/async#loading-values).
 */
context(ui: Ui)
fun <T> Await(
	load: suspend () -> T,
	pending: (() -> Unit)? = null,
	catch: ((() -> Throwable) -> Unit)? = null,
	content: (() -> T) -> Unit,
) = ui.await(load, pending, catch, content)

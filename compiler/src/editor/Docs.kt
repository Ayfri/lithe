package io.github.ayfri.lithe.compiler.editor

import io.github.ayfri.lithe.compiler.HTML_ELEMENTS

/** The site whose documentation the hovers link to. */
internal const val DOCS = "https://lithe.ayfri.com/docs"

/** The Markdown of a block or a directive: an [example] of it in use, its [description], and the page of the documentation that tells the rest. */
private fun documented(example: String, description: String, page: String) = "```html\n$example\n```\n$description\n\n[Documentation]($DOCS/$page)"

/**
 * The `@` blocks of the markup: the snippet that writes each, its [usage] on one line for a completion list, and its [markdown] for a hover or the
 * documentation of a completion.
 */
internal enum class Block(val word: String, val snippet: String, val usage: String, description: String, example: String, page: String) {
	If(
		"if", "if (\$0) { }", "@if (condition) { } @else if (other) { } @else { }",
		"Shows the content of the first condition that holds. `@if (val name = value)` shows when the value isn't `null`, and names it inside.",
		"@if (user != null) {\n\t<p>Hi {user.name}</p>\n} @else if (val avatar = guest.avatar) {\n\t<img src={avatar} alt=\"\">\n} @else {\n\t<a href=\"/login\">Log in</a>\n}",
		"components/control-flow#if-and-else",
	),
	Else(
		"else", "else { \$0 }", "@else { }", "The content of an `@if` when no condition holds, or of a `@for` while it has no item.",
		"@for (item in items, key = item.id) {\n\t<li>{item.name}</li>\n} @else {\n\t<li>Nothing yet</li>\n}", "components/control-flow#if-and-else",
	),
	For(
		"for", "for (\$0 in items, key = ) { }", "@for (item in items, key = item.id) { }",
		"One copy of the content per item, for what a Kotlin `for` loops over. With a `key`, an item keeps its nodes and its state when it moves.",
		"@for ((index, item) in items.withIndex(), key = item.id) {\n\t<li>{index + 1}. {item.name}</li>\n}", "components/control-flow#lists",
	),
	When(
		"when", "when (\$0) { }", "@when (subject) { condition -> { } }", "The content of the first branch that matches, with the conditions of a Kotlin `when`.",
		"@when (status) {\n\tStatus.Loading -> { <p>Loading...</p> }\n\tis Status.Failed -> { <p>{status.reason}</p> }\n\telse -> { <p>Done</p> }\n}",
		"components/control-flow#when",
	),
	Key(
		"key", "key(\$0) { }", "@key(value) { }", "Builds the content again from scratch each time the value changes: new elements, new state, effects that start over.",
		"@key (user.id) {\n\t<ProfileForm {user} />\n}", "components/control-flow#key",
	),
	Await(
		"await", "await (\$0) { } @pending { } @catch (e) { }", "@await (val data = load()) { } @pending { } @catch (e) { }",
		"The content once a value that `suspend` functions load is there. `@pending` shows while it loads and `@catch` when it throws, both optional.",
		"@await (val user = loadUser(id)) {\n\t<p>{user.name}</p>\n} @pending {\n\t<p>Loading...</p>\n} @catch (e) {\n\t<p>Error: {e.message}</p>\n}",
		"components/async#loading-values",
	),
	Pending(
		"pending", "pending { \$0 }", "@pending { }", "What an `@await` shows while its value loads.",
		"@await (val user = loadUser(id)) {\n\t<p>{user.name}</p>\n} @pending {\n\t<p>Loading...</p>\n}", "components/async#loading-values",
	),
	Try(
		"try", "try { \$0 } @catch { error, retry -> }", "@try { } @catch { error, retry -> }",
		"The content, and what shows in its place when building or updating it throws, nothing without a `@catch`. `retry()` builds the content again.",
		"@try {\n\t<Chart {data} />\n} @catch { error, retry ->\n\t<p>The chart failed: {error.message}</p>\n\t<button onclick { retry() }>Try again</button>\n}",
		"components/async#error-boundaries",
	),
	Catch(
		"catch", "catch (e) { \$0 }", "@catch (e) { }",
		"What an `@await` shows when loading throws. After a `@try`, `@catch { error, retry -> }` is what shows when the content throws.",
		"@try {\n\t<Chart {data} />\n} @catch { error, retry ->\n\t<button onclick { retry() }>Try again</button>\n}", "components/async#error-boundaries",
	),
	Val(
		"val", "val \$0 = ", "@val name = value", "A value of the markup, usable after it in the same block and the blocks inside it. It follows what it reads.",
		"@for (line in lines, key = line.id) {\n\t@val total = line.price * line.quantity\n\t<li>{line.name}: {total}</li>\n}", "components/control-flow#local-values",
	),
	Fun(
		"fun", "fun \$0() { }", "@fun name(value: Type) { }", "Local markup that takes parameters, rendered with `@name(...)` anywhere in its block.",
		"@fun price(amount: Int, currency: String = \"EUR\") {\n\t<span class=\"price\">{amount} {currency}</span>\n}\n\n<p>Total: @price(total)</p>",
		"components/control-flow#local-markup",
	),
	Html(
		"html", "html(\$0)", "@html(markup)", "The only child of an element: writes a string as HTML, unescaped. Lithe sanitizes nothing, so never give it untrusted input.",
		"<article>@html(post.renderedMarkdown)</article>", "components/markup#raw-html",
	),
	Raw(
		"raw", "raw { \$0 }", "@raw { }", "Text written as it is, where `{` and `@` mean nothing. On an element, the `@raw` attribute does the same for its content.",
		"@raw {\n\tfun greet() { println(\"@hello\") }\n}\n\n<pre @raw>val map = mapOf(\"a\" to 1).filter { it.value > 0 }</pre>", "components/markup#literal-text",
	),
	Suppress(
		"Suppress", "Suppress(\"\$0\")", "@Suppress(\"name\")", "Silences the warnings of that name in the element, the component or the block that follows. Each warning ends with its name.",
		"@Suppress(\"click-without-keyboard\")\n<div onclick { close() }>...</div>", "reference/errors#silencing-a-warning",
	),
	;

	val markdown = documented(example, description, page)
}

/** The attributes of an element that Lithe reads itself, and their [markdown]. */
internal enum class Directive(val word: String, val snippet: String, description: String, example: String, page: String) {
	Ref(
		"@ref", "@ref={\$0}", "Writes the element into a `ref` variable once it is built, and `null` once it leaves. It is `null` during a static render.",
		"<script kotlin>\n\tvar canvas by ref<HTMLCanvasElement>()\n\tmount { canvas?.getContext(\"2d\") }\n</script>\n\n<canvas @ref={canvas}></canvas>",
		"components/events#element-references",
	),
	Mount(
		"@mount", "@mount={ \$0 }", "Runs once the element is in the page, in the browser only, with the element as `it`. `onDispose { }` inside runs when it leaves.",
		"<div @mount={ element ->\n\telement.setAttribute(\"data-ready\", \"yes\")\n\tonDispose { element.removeAttribute(\"data-ready\") }\n}></div>",
		"components/events#element-references",
	),
	Raw(
		"@raw", "@raw", "The content of the element is text, where `{` and `@` mean nothing.", "<pre @raw>val map = mapOf(\"a\" to 1)</pre>",
		"components/markup#literal-text",
	),
	;

	val markdown = documented(example, description, page)
}

/** The attributes of an `<input>` that only exist as bindings, which bind a state: `group={::plan}`. */
internal val BOUND_INPUT_ATTRIBUTES = mapOf(
	"group" to "Binds a radio to a `String` or a checkbox to a `List<String>`: it is checked when the group is, or holds, its `value`, and writes it back when the " +
		"user changes it. The element needs a `value`.",
	"valueAsNumber" to "Binds a number or range input to a `Double`, `NaN` when the field is empty: `valueAsNumber={::price}`.",
)

/** What `<script kotlin>` is, and its `kotlin` attribute. */
internal const val SCRIPT_DOCUMENTATION = "```html\n<script kotlin>\n\tprop val start: Int = 0\n\tvar count by state(start)\n</script>\n```\n" +
	"The Kotlin of the component, at the top level of the file, once. It runs once per instance of the component: `prop val` declares a prop, " +
	"`by state()` a value the page follows, `by derived { }` one computed from others, and the imports serve the whole file. A `<script>` without " +
	"`kotlin` is the HTML element, whose JavaScript the page runs as it is."

/** What a top-level `<style>` is, and the `global` attribute. */
internal const val STYLE_DOCUMENTATION = "```html\n<style>\n\tp { color: crimson; }\n</style>\n```\n" +
	"The CSS of the component, at the top level of the file: its selectors only match the elements of this file, which the build scopes with a class, " +
	"and `\${NAME}` writes a constant of Kotlin. `<style global>` holds CSS that applies to the whole page, `:root`, `html` and `body` included. " +
	"Each goes once per file, and a `<style>` inside an element is the HTML element."

/** The attributes of `<script>` and `<style>` that Lithe reads at the top level of a file. */
internal val BLOCK_ATTRIBUTES = mapOf(
	"script kotlin" to "`kotlin`: the block holds the Kotlin of the component, which the build compiles, not JavaScript.",
	"style global" to "`global`: the CSS applies to the whole page, without the scoping of the component.",
)

/** What `<page />` is, the options of a page of a Kobweb site. */
internal const val PAGE_DOCUMENTATION = "```html\n<page prerender={false} route=\"/me\" layout=\".components.layouts.PageLayout\" />\n```\n" +
	"The options of a file of the package `pages` of a Kobweb site, which is a page. It goes at the top level of the file, once, holds nothing, and takes " +
	"written values, since Kobweb reads them while it builds."

/** The options `<page />` takes: the snippet that writes each, and what it does. */
internal enum class PageOption(val word: String, val snippet: String, val description: String) {
	Prerender(
		"prerender", "prerender={\${0:false}}",
		"`prerender={false}`: `kobweb export` writes the page without its content, which the browser builds, for content that differs per visitor. " +
			"`prerender` alone is true. Without it, the page takes the default of `ctx.lithe { prerender = ... }`, true unless changed.",
	),
	Route("route", "route=\"\$0\"", "`route=\"/me\"`: the route of the page instead of the one of its file, as `@Page(\"/me\")` writes it."),
	Layout("layout", "layout=\"\$0\"", "`layout=\".components.layouts.PageLayout\"`: the layout of the page, as `@Layout(...)` writes it."),
}

/** The values an HTML attribute takes when they are a fixed list, by `element attribute` or `* attribute`. */
internal val ATTRIBUTE_VALUES: Map<String, List<String>> = listOf(
	"button type:button reset submit",
	"input type:button checkbox color date datetime-local email file hidden image month number password radio range reset search submit tel text time url week",
	"form method:dialog get post",
	"form enctype:application/x-www-form-urlencoded multipart/form-data text/plain",
	"img loading:eager lazy",
	"iframe loading:eager lazy",
	"img decoding:async auto sync",
	"img fetchpriority:auto high low",
	"link fetchpriority:auto high low",
	"a target:_blank _parent _self _top",
	"a rel:alternate author bookmark external help license me next nofollow noopener noreferrer prev privacy-policy search tag terms-of-service",
	"link rel:alternate author canonical dns-prefetch icon manifest modulepreload next preconnect prefetch preload prev search stylesheet",
	"th scope:col colgroup row rowgroup",
	"video preload:auto metadata none",
	"audio preload:auto metadata none",
	"textarea wrap:hard soft",
	"ol type:1 a A i I",
	"* dir:auto ltr rtl",
	"* contenteditable:false plaintext-only true",
	"* draggable:false true",
	"* spellcheck:false true",
	"* translate:no yes",
	"* popover:auto hint manual",
	"* inputmode:decimal email none numeric search tel text url",
	"* enterkeyhint:done enter go next previous search send",
	"* autocapitalize:characters none off on sentences words",
	"* role:alert alertdialog application article banner button cell checkbox columnheader combobox complementary contentinfo definition dialog " +
		"directory document feed figure form grid gridcell group heading img link list listbox listitem log main marquee math menu menubar menuitem " +
		"menuitemcheckbox menuitemradio navigation none note option presentation progressbar radio radiogroup region row rowgroup rowheader " +
		"scrollbar search searchbox separator slider spinbutton status switch tab table tablist tabpanel term textbox timer toolbar tooltip tree " +
		"treegrid treeitem",
).associate { entry -> entry.substringBefore(':') to entry.substringAfter(':').split(' ') }

private const val MDN = "https://developer.mozilla.org/docs/Web"

internal fun elementDocumentation(tag: String) = tag.takeIf { it in HTML_ELEMENTS && it != "math" && it != "svg" }?.let {
	val page = if (it.length == 2 && it[0] == 'h' && it[1].isDigit()) "Heading_Elements" else it
	"HTML element `<$it>`\n\n[MDN]($MDN/HTML/Reference/Elements/$page)"
}

internal fun attributeDocumentation(name: String, element: String?, global: Boolean) = when {
	global -> "HTML attribute `$name`, on every element\n\n[MDN]($MDN/HTML/Reference/Global_attributes/$name)"
	element != null -> "Attribute `$name` of `<$element>`\n\n[MDN]($MDN/HTML/Reference/Elements/$element#$name)"
	else -> "Attribute `$name`"
}

internal fun eventDocumentation(event: String) = "[MDN]($MDN/API/Element/${event}_event)"

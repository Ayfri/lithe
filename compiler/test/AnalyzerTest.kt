package io.github.ayfri.lithe.compiler

import kotlin.test.Test
import kotlin.test.assertEquals

class AnalyzerTest {
	private fun check(text: String, path: String = "src/A.lithe") = parse(LitheSource(path, text))

	private fun errors(text: String, path: String = "src/A.lithe") = check(text, path).diagnostics.map { it.toString().removePrefix("$path:") }

	private fun markup(text: String) = check(text).let {
		assertEquals(emptyList(), it.diagnostics.map(Diagnostic::toString), text)
		dump(it.file.markup)
	}

	@Test
	fun renderOfAnUndeclaredPropCatchesTextThatLooksLikeOne() {
		assertEquals("<p>'Twitter: @ayfri'</p>", markup("<p>Twitter: @ayfri</p>"))
		assertEquals("1:4: `@ayfri(...)` renders a prop or a `@fun`, and none is named `ayfri` here", errors("<p>@ayfri()</p>").single())
		val declared = "<script kotlin>\nprop val children: @Markup () -> Unit\n</script>\n"
		assertEquals(emptyList(), errors("$declared<p>@children()</p>"))
		assertEquals("4:4: `@children` renders markup with parentheses, write `@children()`", errors("$declared<p>@children</p>").single())
	}

	@Test
	fun duplicatePropsAndGeneratedCallbacksCollide() {
		assertEquals(listOf("3:1: duplicate prop `a`"), errors("<script kotlin>\nprop val a: Int\nprop val a: Int\n</script>"))
		assertEquals(
			listOf("3:1: `onAChange` is the change callback generated for `prop var a`"),
			errors("<script kotlin>\nprop var a: Int\nprop val onAChange: () -> Unit\n</script>"),
		)
	}

	@Test
	fun duplicateAttributesAreReportedAtTheSecondOne() {
		assertEquals(listOf("1:13: duplicate attribute `id`"), errors("<div id=\"a\" id=\"b\"></div>"))
		assertEquals(emptyList(), errors("<div {*a} {*b}></div>"))
	}

	@Test
	fun aChildrenPropCannotTakeTheNameOfTheKeyBlock() {
		assertEquals(1, errors("<script kotlin>\nprop val key: @Markup () -> Unit\n</script>").size)
		assertEquals(emptyList(), errors("<script kotlin>\nprop val key: String\n</script>\n<p>{key}</p>"))
	}

	@Test
	fun fillsMustNotCollideWithAttributesOrLooseContent() {
		assertEquals(listOf("1:12: `row` is given both as an attribute and as a fill"), errors("<T row={x}>@row {u -> a}</T>"))
		assertEquals(1, errors("<T>@a {x} @a {y}</T>").size)
		assertEquals(1, errors("<T>loose {u -> a}</T>").size)
	}

	@Test
	fun markupTheBrowserWouldParseDifferentlyIsAnError() {
		/** `<!--` then `<script` makes a browser read past `</script>`. */
		assertEquals(1, errors("<div><script type=\"application/ld+json\">{\"a\":\"<!--<script>\"}</script></div>").size)
		assertEquals(emptyList(), errors("<script>if (a <!--b) c() /* <!-- --> */</script>"))
		assertEquals(listOf("1:7: `<a>` can't sit inside another `<a>` because the browser splits them, so the page would not match what was rendered"), errors("<a><b><a></a></b></a>"))
		assertEquals(1, errors("<form><form></form></form>").size)
		assertEquals(listOf("1:4: `<div>` can't sit inside `<p>` because the browser closes the paragraph before it, so the page would not match what was rendered"), errors("<p><div></div></p>"))
		assertEquals(emptyList(), errors("<p><span><a>x</a></span></p>"))
	}

	/** The browser drops a part of a table outside its table, and closes a ruby text or an option group before the next one. */
	@Test
	fun tablePartsRubyTextsAndOptionGroupsOutOfPlaceAreErrors() {
		for (text in listOf(
			"<div><caption>c</caption></div>", "<div><colgroup></colgroup></div>", "<div><col></div>", "<div><thead></thead></div>",
			"<div><tbody></tbody></div>", "<div><tfoot></tfoot></div>", "<ruby>a<rt>b<rt>c</rt></rt></ruby>", "<ruby>a<rp>(<rt>b</rt></rp></ruby>",
			"<select><optgroup label=\"a\"><optgroup label=\"b\"></optgroup></optgroup></select>",
		)) assertEquals(1, errors(text).size, text)
		/** Where nothing tells the parent, at the root of a component, in the content of one or in a dynamic tag, anything goes. */
		for (text in listOf(
			"<table><caption>c</caption><colgroup><col></colgroup><thead></thead><tbody></tbody><tfoot></tfoot></table>",
			"<template><caption></caption><colgroup></colgroup><col><tbody></tbody></template>", "<caption>c</caption>", "<col>",
			"<Card><tbody></tbody></Card>", "<{kind}><tr></tr><col></>", "<ruby>a<rp>(</rp><rt>b</rt><rp>)</rp></ruby>",
			"<select><optgroup label=\"a\"></optgroup><optgroup label=\"b\"></optgroup></select>",
		)) assertEquals(emptyList(), errors(text), text)
	}

	@Test
	fun dynamicContentInNonDomSubtreesIsAnError() {
		assertEquals(emptyList(), errors("<svg><circle r={x}></circle><foreignObject><div>{x}</div></foreignObject></svg><math><mi><b>{x}</b></mi></math>"))
		assertEquals(listOf("1:6: `<div>` can't sit inside `<svg>` because the browser moves it out, so the page would not match what was rendered"), errors("<svg><div></div></svg>"))
		assertEquals(1, errors("<noscript>{x}</noscript>").size)
		assertEquals(emptyList(), errors("<svg><circle r=\"3\"></circle></svg>"))
	}

	@Test
	fun rowsDirectlyInATableGetATbody() {
		assertEquals(
			"<table><caption>'c'</caption><tbody><tr><td>'1'</td></tr>@for(x in xs;){<tr></tr>}</tbody><tfoot></tfoot></table>",
			markup("<table><caption>c</caption><tr><td>1</td></tr>@for (x in xs) { <tr></tr> }<tfoot></tfoot></table>"),
		)
		assertEquals("<table><tbody><tr></tr></tbody></table>", markup("<table><tbody><tr></tr></tbody></table>"))
	}

	@Test
	fun startTagsThatTheBrowserClosesOrMovesAreErrors() {
		for (markup in listOf(
			"<li><div><li></li></div></li>", "<dl><dt><dd></dd></dt></dl>", "<h1><h2>x</h2></h1>", "<button><button>x</button></button>",
			"<option><option></option></option>", "<div><tr></tr></div>", "<table><td></td></table>", "<p><li></li></p>",
			"<tbody>text</tbody>", "<table><tr>{x}</tr></table>", "<tbody>@if (a) { <div></div> }</tbody>", "<textarea><b></b></textarea>",
		)) assertEquals(1, errors(markup).size, markup)
		assertEquals(emptyList(), errors("<ul><li><ul><li></li></ul></li></ul>"))
		assertEquals(emptyList(), errors("<table>@if (a) { <tr><td>x</td></tr> }</table>"))
		assertEquals(emptyList(), errors("<script kotlin>\nprop val cell: @Markup () -> Unit\n</script>\n<table><tr>@cell()</tr></table>"))
		assertEquals(emptyList(), errors("<tr><td>root rows are fine, a parent places them</td></tr>"))
		assertEquals(emptyList(), errors("<table><Rows><tr></tr></Rows></table>"))
	}

	@Test
	fun everyRunOfRowsInATableGetsATbody() {
		assertEquals(
			"<table><tbody><tr></tr></tbody><thead></thead><tbody><tr></tr></tbody></table>",
			markup("<table><tr></tr><thead></thead><tr></tr></table>"),
		)
	}

	@Test
	fun rowsThatAFunRendersGetATbodyWhereItIsCalled() {
		assertEquals(
			"@fun row(name;String;){<tr><td>{name}</td></tr>}<table><tbody>@for(name in names;){@row(name)}</tbody></table>",
			markup("@fun row(name: String) { <tr><td>{name}</td></tr> }<table>@for (name in names) { @row(name) }</table>"),
		)
		assertEquals(
			"<table>@fun row(){<tr></tr>}<tbody><=row>@if(a){@row()}</tbody></table>",
			markup("<table>@fun row() { <tr></tr> }<row />@if (a) { @row() }</table>"),
		)
		assertEquals(
			"@fun row(){<tr></tr>}@fun rows(){@row()}<table><tbody>@rows()</tbody></table>",
			markup("@fun row() { <tr></tr> }@fun rows() { @row() }<table>@rows()</table>"),
		)
		/** One that calls itself is read once. */
		assertEquals(
			"@fun tree(depth;Int;){<tr></tr>@tree(depth - 1)}<table><tbody>@tree(2)</tbody></table>",
			markup("@fun tree(depth: Int) { <tr></tr>@tree(depth - 1) }<table>@tree(2)</table>"),
		)
		assertEquals("@fun note(){<b></b>}<table><caption>@note()</caption></table>", markup("@fun note() { <b></b> }<table><caption>@note()</caption></table>"))
	}

	@Test
	fun aFunIsCheckedWhereItIsCalled() {
		val block = "@fun block() { <div>a</div> }"
		assertEquals(
			listOf("1:33: in `@block`, `<div>` can't sit inside `<p>` because the browser closes the paragraph before it, so the page would not match what was rendered"),
			errors("$block<p>@block()</p>"),
		)
		assertEquals(1, errors("$block<p><span><block /></span></p>").size)
		assertEquals(1, errors("@fun link() { <span><a href=\"/\">a</a></span> }<a href=\"/b\">@link()</a>").size)
		assertEquals(1, errors("@fun text(value: String) { {value} }<table><tr>@text(\"a\")</tr></table>").size)
		assertEquals(1, errors("@fun item() { <li></li> }<ul><li>@item()</li></ul>").size)
		/** Through another `@fun`, the call that puts the markup at a wrong place names both. */
		assertEquals(
			listOf("1:58: in `@outer`, in `@block`, `<div>` can't sit inside `<p>` because the browser closes the paragraph before it, so the page would not match what was rendered"),
			errors("$block@fun outer() { @block() }<p>@outer()</p>"),
		)
		/** What is wrong wherever the markup renders is reported once, where it is written. */
		assertEquals(1, errors("@fun broken() { <p><div></div></p> }<section>@broken()</section>@broken()").size)
		for (valid in listOf(
			"$block<section>@block()</section>@block()", "@fun cell(name: String) { <td>{name}</td> }<table><tr>@cell(\"a\")</tr></table>",
			"@fun item() { <li></li> }<ul><li><ul>@item()</ul></li></ul>", "@fun tree(depth: Int) { <ul><li>@tree(depth - 1)</li></ul> }<div>@tree(2)</div>",
		)) assertEquals(emptyList(), errors(valid), valid)
	}

	@Test
	fun htmlMustBeTheOnlyChildOfAnElement() {
		for (markup in listOf("@html(x)", "<div>@if (a) { @html(x) }</div>", "<C>@html(x)</C>")) assertEquals(1, errors(markup).size, markup)
	}

	@Test
	fun bindingsOnlyWorkWhereTheRuntimeBindsThem() {
		for (markup in listOf(
			"<input checked={::a}>", "<input type=\"checkbox\" value={::a}>", "<div value={::a}></div>", "<input value={::a} value=\"x\">",
			"<textarea value={::a}>x</textarea>", "<div group={::a}></div>", "<input type=\"text\" group={::a} value=\"x\">",
			"<input type=\"radio\" group={::a}>", "<input type=\"text\" valueAsNumber={::a}>", "<div open={::b}></div>", "<input selected={::b}>",
		)) assertEquals(1, errors(STATES + markup).size, markup)
		assertEquals(1, errors("$STATES<input type=\"radio\" checked={::b}>").size)
		assertEquals(
			emptyList(),
			errors(
				"$STATES<textarea value={::a}></textarea><input type=\"checkbox\" checked={::b}><input type=\"number\" value={::c}><select value={::a}></select>" +
					"<select multiple value={::a}></select><input type=\"radio\" value=\"x\" group={::a}><input type=\"checkbox\" value=\"x\" group={::a}>" +
					"<input type=\"range\" valueAsNumber={::c}><details open={::b}></details>",
			),
		)
	}

	@Test
	fun componentNameMustBeUppercaseAndNotReserved() {
		assertEquals(listOf("1:1: `Text` is reserved by the runtime, rename the file"), errors("<p></p>", "src/Text.lithe"))
		assertEquals(listOf("1:1: the file name `counter` must be an uppercase identifier because it names the component"), errors("<p></p>", "src/counter.lithe"))
		/** Every name of the runtime the emitter imports is reserved, the list can't miss one that the emitter starts using. */
		val imported = Regex("use\\(\"([A-Z]\\w*)\"\\)").findAll(java.io.File("src/Emitter.kt").readText()).map { it.groupValues[1] }.toSet()
		assertEquals(emptySet(), imported - RESERVED_NAMES)
	}

	@Test
	fun componentAttributesAreProps() {
		val messages = errors("<B {*a} @ref={x} @mount={c()} data-x=\"1\" disabled onclick { f() }></B>")
		assertEquals(4, messages.size)
		assertEquals(emptyList(), errors("$STATES<B disabled {x} y=\"{z}\" style={s} class={a, b} v={::a} onSelect { f(it) } />"))
	}

	@Test
	fun headHoldsMetadataAtTheTopLevelOfTheMarkup() {
		val valid = """
			<head>
				<!-- a comment -->
				<title>{a} - b</title>
				<meta name="description" content={a}>
				<link rel="canonical" href={a}>
				<link rel="preload" href="/a.woff2" as="font" crossorigin>
				<script type="application/ld+json">{"a": 1}</script>
				<style>p { color: red }</style>
				@if (a != "") { <meta property="og:title" content="{a}!"> }
				@for (item in items) { <meta property="og:image" content={item}> }
			</head>
			<head />
		"""
		assertEquals(emptyList(), errors(valid))
		for (invalid in listOf(
			"<div><head><title>x</title></head></div>",
			"@if (a) { <head><title>x</title></head> }",
			"<head lang=\"en\"></head>",
			"<head><head></head></head>",
			"<head><div></div></head>",
			"<head> text </head>",
			"<head>{a}</head>",
			"<head><B /></head>",
			"<head><title>@if (a) { x }</title></head>",
			"<head><meta name={a} content=\"x\"></head>",
			"<head><meta {*attributes}></head>",
			"<head><title onclick { f() }>x</title></head>",
			"<head><link rel=\"preload\" href={a}></head>",
			"<head><meta content={a}></head>",
			"<head><meta charset=\"utf-8\"></head>",
			"<head><base href=\"/\"></head>",
		)) assertEquals(1, errors(invalid).size, invalid)
	}

	@Test
	fun unsupportedFeaturesNameTheMissingPiece() {
		assertEquals(emptyList(), errors("@await (x) { <p></p> }"))
		for (invalid in listOf("<textarea>@await (x) { y }</textarea>", "<head>@await (x) { <title>y</title> }</head>")) {
			assertEquals(1, errors(invalid).size, invalid)
		}
		for (name in listOf("key", "await", "pending", "catch")) {
			assertEquals(1, errors("<script kotlin>\nprop val $name: @Markup () -> Unit\n</script>").size, name)
		}
		assertEquals(1, errors("$STATES<input foo={::a}>").size)
		/** A handler of the event a binding listens to shares its element, and runs after the binding. */
		assertEquals(emptyList(), errors("$STATES<input value={::a} oninput { b() }>"))
		assertEquals(emptyList(), errors("$STATES<input type=\"checkbox\" checked={::a} onchange { b() }>"))
		assertEquals(1, errors("<div>a @html(x)</div>").size)
		assertEquals(emptyList(), errors("<div>\n\t@html(x)\n</div>"))
	}

	@Test
	fun aLoopHeaderNamesItsItemsAndWhatHoldsThem() {
		for (valid in listOf("item in items", "(key, value) in map", "item: Item in items, key = item.id")) {
			assertEquals(emptyList(), errors("@for ($valid) { <p></p> }"), valid)
		}
		for (invalid in listOf("items", "", "item of items")) assertEquals(
			listOf("1:7: a `@for` header is `item in items`"),
			errors("@for ($invalid) { <p></p> }"),
			invalid,
		)
	}

	@Test
	fun refMountAndEventParametersOnElementsAreValid() {
		assertEquals(emptyList(), errors("<canvas @ref={c} @mount={f(it)} oninput { e -> f(e) }></canvas>"))
	}

	@Test
	fun aHandlerThatReadsANameWithoutCallingItIsAnError() {
		assertEquals(
			listOf("1:9: `onclick { save }` reads `save` without calling it, write `onclick { save() }`, or `onclick={::save}` for a function that takes the event"),
			errors("<button onclick { save }>x</button>"),
		)
		assertEquals(
			listOf(
				"1:7: `onSelect { form.save }` reads `form.save` without calling it, write `onSelect { form.save() }`, or `onSelect={form::save}` for a function " +
					"that takes the event",
			),
			errors("<Item onSelect { form.save } />"),
		)
		for (valid in listOf(" { save() }", "={::save}", "={ form::save }", " { form.save() }", "{ count++ }", " { e -> save }", "={e -> save(e)}", " { open = !open }")) {
			assertEquals(emptyList(), errors("<button onclick$valid>x</button>"), valid)
		}
	}

	@Test
	fun aHandlerAfterAnEqualsSignIsAFunction() {
		assertEquals(
			listOf("1:9: `onclick { ::save }` does nothing with the function, write `onclick={::save}` to call it with the event"),
			errors("<button onclick { ::save }>x</button>"),
		)
		val message = "`onclick={...}` takes a function, `::save` or `event -> save(event)`, write `onclick { ... }` to run code"
		assertEquals(listOf("1:9: $message"), errors("<button onclick={save}>x</button>"))
		assertEquals(listOf("1:9: $message"), errors("<button onclick={count++}>x</button>"))
		/** The attribute of HTML, and any value of a prop. */
		assertEquals(emptyList(), errors("<button onclick=\"alert(1)\">x</button><Item onSelect={onSelect} {onRemove} />"))
	}

	private companion object {
		const val STATES = "<script kotlin>\nvar a by state(\"\")\nvar b by state(false)\nvar c by state(\"\")\n</script>\n"
	}
}

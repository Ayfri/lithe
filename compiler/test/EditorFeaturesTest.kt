package io.github.ayfri.lithe.compiler

import io.github.ayfri.lithe.compiler.editor.Component
import io.github.ayfri.lithe.compiler.editor.CursorContext
import io.github.ayfri.lithe.compiler.editor.EditorFile
import io.github.ayfri.lithe.compiler.editor.Entry
import io.github.ayfri.lithe.compiler.editor.FileIndex
import io.github.ayfri.lithe.compiler.editor.Fix
import io.github.ayfri.lithe.compiler.editor.Fold
import io.github.ayfri.lithe.compiler.editor.FoldKind
import io.github.ayfri.lithe.compiler.editor.Project
import io.github.ayfri.lithe.compiler.editor.colorTexts
import io.github.ayfri.lithe.compiler.editor.colors
import io.github.ayfri.lithe.compiler.editor.cursorContext
import io.github.ayfri.lithe.compiler.editor.entries
import io.github.ayfri.lithe.compiler.editor.fixes
import io.github.ayfri.lithe.compiler.editor.folds
import io.github.ayfri.lithe.compiler.editor.formatCss
import io.github.ayfri.lithe.compiler.editor.hints
import io.github.ayfri.lithe.compiler.editor.hover
import io.github.ayfri.lithe.compiler.editor.index
import io.github.ayfri.lithe.compiler.editor.rename
import io.github.ayfri.lithe.compiler.editor.selections
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private val COMPONENT = """
<script kotlin>
	import web.dom.document
	import web.html.HTMLElement

	prop val title: String = "Hi"

	var open by state(false)

	fun toggle() {
		val next = !open
		open = next
	}
</script>

<!--
	The panel.
-->
<div class="panel" id="main" onclick { if (title > "") { toggle() } }>
	@if (open) {
		<p>{title}</p>
	} @else {
		<p>closed</p>
	}
</div>

<style>
	.panel {
		color: #ff0000;
		p { margin: 0 }
	}
</style>
""".trimStart()

class EditorFeaturesTest {
	private fun file(path: String, text: String) = EditorFile(path, LitheSource(path, text))

	private fun indexOf(text: String, vararg others: EditorFile): FileIndex {
		val app = file("src/App.lithe", text)
		val components = others.filter { it.key.endsWith(".lithe") }.map(::Component) + Component(app)
		return index(app, Project(components, others.filter { it.key.endsWith(".kt") }))
	}

	@Test
	fun theStructureHoldsTheDeclarationsTheMarkupAndTheRules() {
		fun lines(entries: List<Entry>, depth: Int): List<String> = entries.flatMap { entry ->
			assertTrue(entry.selection.start >= entry.span.start && entry.selection.end <= entry.span.end, entry.name)
			listOf("${"  ".repeat(depth)}${entry.name}: ${entry.kind}") + lines(entry.children, depth + 1)
		}
		assertEquals(
			listOf(
				"script: Script",
				"  title: Prop",
				"  open: Variable",
				"  toggle: Function",
				"div#main.panel: Element",
				"  @if (open): Block",
				"    @if (open): Block",
				"      p: Element",
				"    @else: Block",
				"      p: Element",
				"style: Style",
				"  .panel: Rule",
				"    p: Rule",
			),
			lines(entries(indexOf(COMPONENT)), 0),
		)
	}

	@Test
	fun foldsKeepTheClosingLineVisible() {
		val lines = COMPONENT.lines()
		val shown = folds(file("src/App.lithe", COMPONENT)).map { fold -> "${lines[fold.startLine].trim()} -> ${lines[fold.endLine].trim()}" }
		assertEquals(
			listOf(
				"<script kotlin> -> }",
				"import web.dom.document -> import web.html.HTMLElement",
				"fun toggle() { -> open = next",
				"<!-- -> -->",
				"<div class=\"panel\" id=\"main\" onclick { if (title > \"\") { toggle() } }> -> }",
				"@if (open) { -> <p>{title}</p>",
				"} @else { -> <p>closed</p>",
				"<style> -> }",
				".panel { -> p { margin: 0 }",
			),
			shown,
		)
		assertEquals(Fold(1, 2, FoldKind.Imports), folds(file("src/App.lithe", COMPONENT)).single { it.kind == FoldKind.Imports })
	}

	@Test
	fun aSelectionGrowsFromTheWordToTheFile() {
		fun steps(at: String): List<String> {
			val offset = COMPONENT.indexOf(at) + 1
			val chain = selections(file("src/App.lithe", COMPONENT), offset)
			for ((inner, outer) in chain.zipWithNext()) assertTrue(outer.start <= inner.start && outer.end >= inner.end && outer != inner)
			assertEquals(Span(0, COMPONENT.length), chain.last())
			return chain.map { COMPONENT.substring(it.start, it.end).replace(Regex("\\s+"), " ").trim() }
		}
		assertEquals(
			listOf("toggle", "toggle()", "{ toggle() }", "if (title > \"\") { toggle() }", "{ if (title > \"\") { toggle() } }"),
			steps("toggle() } }").take(5),
		)
		val markup = steps("title}</p>")
		assertEquals(listOf("title", "{title}", "<p>{title}</p>"), markup.take(3))
		assertTrue(markup.any { it.startsWith("@if (open) {") } && markup.any { it.startsWith("<div") })
	}

	@Test
	fun colorsAreReadFromDeclarationValuesOnly() {
		val source = LitheSource(
			"src/A.lithe",
			"""
			<p style="color: red; width: 1px"></p>
			<style>
				#add, .red:hover { color: #0f08; background: url(red.png) rgb(0 0 255 / 50%), hsl(120deg 100% 25%); }
				.b { color: ${'$'}red; border-color: var(--red) transparent; content: "blue"; /* tan */ fill: oklch(62.8% 0.2577 29.23) }
				.c { white-space: nowrap; outline-color: light-dark(#FFF, rebeccapurple); color: rgb(from red r g b) }
			</style>
			""".trimIndent(),
		)
		val found = colors(source).map { value ->
			val color = value.color
			val channels = listOf(color.red, color.green, color.blue, color.alpha).joinToString(",") { Math.round(it * 255).toString() }
			"${source.content.substring(value.span.start, value.span.end)} $channels"
		}
		assertEquals(
			listOf(
				"red 255,0,0,255", "#0f08 0,255,0,136", "rgb(0 0 255 / 50%) 0,0,255,128", "hsl(120deg 100% 25%) 0,128,0,255",
				"transparent 0,0,0,0", "oklch(62.8% 0.2577 29.23) 255,0,0,255", "#FFF 255,255,255,255", "rebeccapurple 102,51,153,255",
				"red 255,0,0,255",
			),
			found,
		)
	}

	@Test
	fun aPickedColorIsWrittenAsTheOneItReplaces() {
		val red = colors(LitheSource("src/A.lithe", "<p style=\"color: red\"></p>")).single().color
		assertEquals(listOf("#ff0000", "rgb(255 0 0)", "hsl(0 100% 50%)", "oklch(62.8% 0.258 29.2)"), colorTexts("blue", red))
		assertEquals("#FF0000", colorTexts("#00F", red).first())
		assertEquals("rgb(255, 0, 0)", colorTexts("rgb(0, 0, 255)", red).first())
		assertEquals("rgba(255, 0, 0, 0.5)", colorTexts("rgba(0, 0, 255, 1)", red.copy(alpha = 0.5)).first())
		assertEquals("hwb(0 0% 0% / 50%)", colorTexts("hwb(0 0% 0%)", red.copy(alpha = 0.5)).first())
		assertEquals("oklab(62.8% 0.225 0.126)", colorTexts("oklab(0 0 0)", red).first())
	}

	private fun apply(text: String, fix: Fix) = fix.replacements.sortedByDescending { it.span.start }
		.fold(text) { result, edit -> result.replaceRange(edit.span.start, edit.span.end, edit.text) }

	/** The fixes of every warning of [text], each applied alone to a text that then compiles without that warning and without error. */
	private fun fixed(text: String, vararg others: EditorFile): List<Pair<String, String>> {
		val index = indexOf(text, *others)
		val warnings = compile(index.file.source).diagnostics.filter { it.code != null }
		return warnings.flatMap { warning ->
			fixes(index, listOf(warning), warning.span) { sequenceOf(index) }.filterNot { it.title.startsWith("Silence") }.map { fix ->
				val result = apply(text, fix)
				val after = compile(LitheSource("src/App.lithe", result)).diagnostics
				assertTrue(after.none { !it.warning }, "$result\n$after")
				assertEquals(warnings.count { it.code == warning.code } - 1, after.count { it.code == warning.code }, "${fix.title}\n$result\n$after")
				fix.title to result
			}
		}
	}

	@Test
	fun unusedCodeCanBeRemoved() {
		val text = "<script kotlin>\n\t/** Nothing reads it. */\n\tval spare = 1\n\tprop val extra: Int = 0\n\tval kept = 2\n</script>\n\n<p>{kept}</p>\n"
		assertEquals(
			listOf(
				"Remove `spare`" to "<script kotlin>\n\tprop val extra: Int = 0\n\tval kept = 2\n</script>\n\n<p>{kept}</p>\n",
				"Remove the prop `extra`" to "<script kotlin>\n\t/** Nothing reads it. */\n\tval spare = 1\n\tval kept = 2\n</script>\n\n<p>{kept}</p>\n",
			),
			fixed(text).sortedBy { it.first.length },
		)
		/** The compiler reads the line as one statement, so removing it would take `b` too. */
		assertEquals(emptyList(), fixed("<script kotlin>\n\tval a = 1; val b = 2\n</script>\n<p>{b}</p>"))
	}

	@Test
	fun aStateNothingWritesBecomesAValue() {
		val text = "<script kotlin>\n\tvar a by state(listOf(1, 2))\n\tvar b: Int by state((1 + 2))\n</script>\n<p>{a}{b}</p>"
		assertEquals(
			listOf(
				"<script kotlin>\n\tval a = listOf(1, 2)\n\tvar b: Int by state((1 + 2))\n</script>\n<p>{a}{b}</p>",
				"<script kotlin>\n\tvar a by state(listOf(1, 2))\n\tval b: Int = (1 + 2)\n</script>\n<p>{a}{b}</p>",
			),
			fixed(text).map { it.second },
		)
	}

	@Test
	fun aStateUnderItsCommentBecomesAValue() {
		val text = "<script kotlin>\n\t/** The first {items}, never = changed. */\n\tvar a by state(listOf(1, 2))\n</script>\n<p>{a}</p>"
		assertEquals(
			"<script kotlin>\n\t/** The first {items}, never = changed. */\n\tval a = listOf(1, 2)\n</script>\n<p>{a}</p>",
			fixed(text).single().second,
		)
	}

	@Test
	fun aValueUnderAnAnnotationCanFollowWhatItReads() {
		val text = "<script kotlin>\n\tvar count by state(0)\n\t@Deprecated(message = \"x\")\n\tval twice = count * 2\n</script>\n<p onclick { count++ }>{twice}</p>"
		assertEquals(
			"<script kotlin>\n\tvar count by state(0)\n\t@Deprecated(message = \"x\")\n\tval twice by derived { count * 2 }\n</script>\n<p onclick { count++ }>{twice}</p>",
			fixed(text).single().second,
		)
	}

	@Test
	fun aValueComputedOnceCanFollowWhatItReads() {
		val text = "<script kotlin>\n\tprop val count: Int\n\tval twice: Int=count * 2 // doubled\n</script>\n<p>{twice}</p>"
		assertEquals(
			"<script kotlin>\n\tprop val count: Int\n\tval twice: Int by derived { count * 2 } // doubled\n</script>\n<p>{twice}</p>",
			fixed(text).single().second,
		)
	}

	@Test
	fun aClassNameWithNonAsciiCharactersIsCompletedWhole() {
		val text = "<p class=\"carte-légende\">a</p>\n<style>\n\t.carte-lé\n</style>"
		val offset = text.indexOf(".carte-lé") + ".carte-lé".length
		val context = cursorContext(LitheSource("src/App.lithe", text), offset)
		assertEquals(CursorContext.ClassName(Span(offset - "carte-lé".length, offset)), context)
	}

	@Test
	fun aStyleClassCanBeRenamedToANameWithNonAsciiCharacters() {
		val text = "<p class=\"carte-légende\">a</p>\n<style>\n\t.carte-légende { color: red }\n</style>"
		val app = file("src/App.lithe", text)
		val project = Project(listOf(Component(app)))
		val index = index(app, project)
		fun renamed(offset: Int, name: String): String {
			val renaming = rename(index, offset, name, sequenceOf(index)) { sources -> { key -> index(EditorFile(key, sources.getValue(key)), project) } }
			return renaming.files.single().replacements.sortedByDescending { it.span.start }
				.fold(text) { content, edit -> content.replaceRange(edit.span.start, edit.span.end, edit.text) }
		}
		assertEquals(text.replace("carte-légende", "été"), renamed(text.indexOf(".carte-lé") + 2, "été"))
	}

	@Test
	fun eventsAndImagesAreCompleted() {
		val text = "<button onClick {}>a</button>\n<img src=\"a.png\">"
		assertEquals(
			listOf("<button onclick {}>a</button>\n<img src=\"a.png\">", "<button onClick {}>a</button>\n<img alt=\"\" src=\"a.png\">"),
			fixed(text).map { it.second },
		)
	}

	@Test
	fun ariaNamesAndTabindexCanBeFixed() {
		val text = "<p aria-labeledby={\"a\"} aria-foo tabindex={2}>a</p>"
		assertEquals(
			listOf("<p aria-labelledby={\"a\"} aria-foo tabindex={2}>a</p>", "<p aria-labeledby={\"a\"} aria-foo tabindex=\"0\">a</p>"),
			fixed(text).map { it.second },
		)
	}

	@Test
	fun anUnusedSelectorCanBeRemovedOrMadeGlobal() {
		val text = "<div class=\"a\"></div>\n<style>\n\t.a, .b { color: red }\n\t.c p { color: red }\n</style>"
		assertEquals(
			listOf(
				"<div class=\"a\"></div>\n<style>\n\t.a { color: red }\n\t.c p { color: red }\n</style>",
				"<div class=\"a\"></div>\n<style>\n\t.a, :global(.b) { color: red }\n\t.c p { color: red }\n</style>",
				"<div class=\"a\"></div>\n<style>\n\t.a, .b { color: red }\n</style>",
				"<div class=\"a\"></div>\n<style>\n\t.a, .b { color: red }\n\t:global(.c p) { color: red }\n</style>",
			),
			fixed(text).map { it.second },
		)
		val first = "<div class=\"b\"></div>\n<style>\n\t.a,\n\t.b { color: red }\n</style>"
		assertEquals("<div class=\"b\"></div>\n<style>\n\t.b { color: red }\n</style>", fixed(first).first().second)
	}

	@Test
	fun aHoverShowsUniqueIdWithoutItsImport() {
		val text = "<script kotlin>\n\tval id = uniqueId()\n</script>\n<input id={id}>"
		val index = indexOf(text)
		assertContains(hover(index, Project(listOf(Component(index.file))), text.indexOf("uniqueId"))!!.markdown, "fun uniqueId(): String")
	}

	@Test
	fun namesTheFileDoesntImportCanBeImported() {
		val badge = file("src/ui/Badge.lithe", "<span></span>").let { EditorFile(it.key, LitheSource("src/ui/Badge.lithe", "<span></span>")) }
		val helpers = file("src/util/Format.kt", "package util\n\nfun format(value: Int) = \"\$value\"\n")
		val text = "<script kotlin>\n\tval total = format(2)\n</script>\n<Badge />\n<p>{total.format}</p>"
		val index = indexOf(text, badge, helpers)
		fun offered(at: String) = fixes(index, emptyList(), Span(text.indexOf(at) + 1, text.indexOf(at) + 1)) { sequenceOf(index) }

		val component = offered("<Badge").single()
		assertEquals("Import `ui.Badge`", component.title)
		assertEquals("<script kotlin>\n\timport ui.Badge\n\tval total = format(2)\n</script>\n<Badge />\n<p>{total.format}</p>", apply(text, component))
		assertEquals(listOf("Import `util.format`"), offered("format(2)").map { it.title })
		/** A member needs the type of its value. */
		assertEquals(emptyList(), offered("format}").map { it.title })
	}

	/** Java matches a repeated group by recursion, which a data URI or an SVG path of a few KB overflowed: one test per regex of the editor. */
	private val long = "a".repeat(20_000)

	@Test
	fun aLongStringOfTheStylesheetIsIndexed() {
		indexOf("<p>x</p>\n<style>\n\tp { a: url(\"$long\"); b: url('$long') }\n</style>\n")
	}

	@Test
	fun aClosingTagIsCompletedAfterALongExpression() {
		val text = "<g>\n<path d={\"$long\"} />\n</"
		val context = cursorContext(LitheSource("src/App.lithe", text), text.length)
		assertEquals("g", (context as CursorContext.TagName).closing)
	}

	@Test
	fun aLongInitialValueOfAStateTakesHints() {
		val text = "<script kotlin>\n\tvar size by state($long)\n</script>\n"
		val index = indexOf(text)
		hints(index, Project(listOf(Component(index.file))), Span(0, text.length))
	}

	@Test
	fun aDocCommentIsReadAboveALongAnnotation() {
		val text = "<script kotlin>\n\t/** Doc. */\n\t@Suppress(\"$long\")\n\tvar size by state(1)\n</script>\n<p>{size}</p>\n"
		val index = indexOf(text)
		assertContains(hover(index, Project(listOf(Component(index.file))), text.indexOf("size}"))!!.markdown, "Doc.")
	}

	@Test
	fun minifiedCssIsReadOnIndentedLines() {
		assertEquals(
			".a {\n\tcolor:red;\n\twidth:\${GAP}px\n}\n@media (x) {\n\t.b::after {\n\t\tcontent:\"};{\"\n\t}\n}\n",
			formatCss(".a{color:red;width:\${GAP}px}@media (x){.b::after{content:\"};{\"}}"),
		)
	}
}

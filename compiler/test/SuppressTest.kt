package io.github.ayfri.lithe.compiler

import io.github.ayfri.lithe.compiler.editor.Component
import io.github.ayfri.lithe.compiler.editor.EditorFile
import io.github.ayfri.lithe.compiler.editor.Project
import io.github.ayfri.lithe.compiler.editor.fixes
import io.github.ayfri.lithe.compiler.editor.index
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SuppressTest {
	private fun result(text: String, options: CompileOptions = CompileOptions()) = compile(LitheSource("src/A.lithe", text.trimIndent()), options)

	/** The line and the name of each warning, or the whole message of an error. */
	private fun found(text: String, options: CompileOptions = CompileOptions()) = result(text, options).diagnostics.map {
		if (it.warning) "${it.source.position(it.span.start).line} ${it.code!!.id}" else it.message
	}

	@Test
	fun everyWarningEndsWithItsName() {
		assertEquals(
			listOf("src/A.lithe:1:1: warning: `<button>` has nothing to read, so screen readers only say \"button\", write text in it or `aria-label=\"...\"` [nothing-to-read]"),
			result("<button></button>").diagnostics.map { it.toString() },
		)
	}

	@Test
	fun anAnnotationOfTheMarkupSilencesWhatFollowsAndWhatItHolds() {
		val markup = """
			@Suppress("nothing-to-read")
			<button></button>
			<button></button>
			<section>
				<p>a</p>
				@Suppress("nothing-to-read", "click-without-keyboard")
				<!-- Opened by the keyboard elsewhere. -->
				<div onclick { open() }><button></button></div>
				@Suppress("unknown-role") @Suppress("nothing-to-read")
				@if (ready) { <button role="buton"></button> }
				<button role="buton"></button>
			</section>
		"""
		assertEquals(listOf("3 nothing-to-read", "11 nothing-to-read", "11 unknown-role"), found(markup))
	}

	/** The page is the one without the annotation. */
	@Test
	fun anAnnotationLeavesNothingInThePage() {
		fun jvm(text: String) = result(text).component!!.jvm
		assertEquals(jvm("<p>a</p>\n<button></button>\n<p>b</p>"), jvm("<p>a</p>\n@Suppress(\"nothing-to-read\")\n<button></button>\n<p>b</p>"))
		assertEquals(jvm("<p>a <b>c</b></p>"), jvm("<p>a @Suppress(\"nothing-to-read\") <b>c</b></p>"))
		assertEquals(emptyList(), found("@Suppress(\"new-unique-id\")\n{uniqueId()}"))
		assertEquals(emptyList(), found("@Suppress(\"unused-selector\")\n<style>.a { color: red }</style>\n<p>a</p>"))
	}

	@Test
	fun thePropsAndTheStatementsOfAScriptTakeOne() {
		val script = """
			<script kotlin>
				@Suppress("unused-prop")
				/** Kept for later. */
				prop val first: Int
				@Suppress("unused-prop") prop val second: Int
				prop val third: Int

				@Suppress("UNCHECKED_CAST", "unused-declaration")
				val fourth = listOf(1)
				// @Suppress("unused-declaration")
				val fifth = 1
				@Suppress("unwritten-state") var sixth by state(1)
			</script>
			<p>{sixth}</p>
		"""
		assertEquals(listOf("6 unused-prop", "10 unused-declaration"), found(script))
		val js = result(script).component!!.js
		assertContains(js, "@Suppress(\"UNCHECKED_CAST\", \"unused-declaration\")\n")
		assertFalse("unused-prop" in js)
	}

	@Test
	fun aWholeFileIsSilencedFromItsMarkupOrItsScript() {
		val markup = result("@file:Suppress(\"nothing-to-read\", \"DEPRECATION\")\n\n<button></button><p><button></button></p>")
		assertEquals(emptyList(), markup.diagnostics)
		assertContains(markup.component!!.js.lines().first(), ", \"DEPRECATION\")")
		val script = "<script kotlin>\n\t@file:Suppress(\"unused-prop\", \"DEPRECATION\")\n\timport ui.Card\n\n\tprop val a: Int\n</script>\n<Card />"
		assertEquals(emptyList(), found(script))
		assertContains(result(script).component!!.jvm.lines().first(), ", \"DEPRECATION\")")
	}

	@Test
	fun theOptionsSilenceEveryFile() {
		val options = CompileOptions(suppressed = setOf("nothing-to-read"))
		assertEquals(emptyList(), found("<button></button>", options))
		assertEquals(emptyList(), found("<button role=\"buton\"></button>", options.suppressing(setOf("unknown-role"))))
	}

	@Test
	fun aNameThatSilencesNothingIsReported() {
		val typo = result("@Suppress(\"nothing-to-reed\")\n<button></button>").diagnostics
		assertEquals(listOf("no warning is called `nothing-to-reed`, write `nothing-to-read`", typo.last().message), typo.map { it.message })
		assertEquals(listOf("2 unknown-warning"), found("<script kotlin>\n\t@Suppress(\"whatever\") prop val a: Int\n</script>\n<p>{a}</p>"))
		assertEquals(listOf("`DEPRECATION` is a warning of Kotlin, silence it in the script or with `@file:Suppress`"), found("@Suppress(\"DEPRECATION\")\n<p>a</p>"))
		assertEquals(listOf("`@Suppress` takes the names of warnings as text, `@Suppress(\"unused-prop\")`"), found("@Suppress(name)\n<p>a</p>"))
	}

	/** The fix of an editor, for every warning of a file with one of each place: applying it leaves none. */
	@Test
	fun anEditorSilencesAWarningWhereItIs() {
		val text = """
			<script kotlin>
				/** Kept. */
				prop val extra: String
				val spare = 1
			</script>

			<ul>
				<li>a <button></button></li>
				@if (true) {
					<div tabindex="3">{uniqueId()}</div>
				}
			</ul>

			<style>
				.gone { color: red }
			</style>
		""".trimIndent()
		var current = text
		repeat(6) {
			val source = LitheSource("src/App.lithe", current)
			val warning = compile(source).diagnostics.firstOrNull() ?: return@repeat
			val index = index(EditorFile("src/App.lithe", source), Project(listOf(Component(EditorFile("src/App.lithe", source)))))
			val fix = fixes(index, listOf(warning), warning.span) { emptySequence() }.single { it.title.startsWith("Silence") }
			val edit = fix.replacements.single()
			current = current.replaceRange(edit.span.start, edit.span.end, edit.text)
		}
		assertEquals(emptyList(), compile(LitheSource("src/App.lithe", current)).diagnostics)
		assertContains(current, "\t@Suppress(\"unused-prop\")\n\tprop val extra")
		assertContains(current, "<li>a @Suppress(\"nothing-to-read\") <button>")
		assertContains(current, "\t\t@Suppress(\"positive-tabindex\")\n\t\t<div")
		assertContains(current, "\n@Suppress(\"unused-selector\")\n<style>")
	}

	@Test
	fun anAnnotationInFrontOfNothingIsAnError() {
		val message = "`@Suppress` goes before an element, a component, a block or an expression"
		for (text in listOf("@Suppress(\"unused-prop\")", "@Suppress(\"unused-prop\") text", "<p>@Suppress(\"unused-prop\")</p>", "@if (a) { @Suppress(\"unused-prop\") }")) {
			assertEquals(listOf(message), found(text), text)
		}
		assertEquals(listOf("`@file:Suppress` goes at the top level of the file"), found("<p>@file:Suppress(\"unused-prop\") a</p>"))
		assertEquals(listOf("`@file:Suppress` goes at the top of `<script kotlin>`"), found("<script kotlin>\n\tval a = 1\n\t@file:Suppress(\"unused-prop\")\n</script>\n<p>{a}</p>"))
		/** Without its parenthesis it is text, as before. */
		assertTrue(result("<p>@file and @Suppressed()</p>").diagnostics.none { "goes before" in it.message })
	}
}

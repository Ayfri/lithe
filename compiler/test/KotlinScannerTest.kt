package io.github.ayfri.lithe.compiler

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class KotlinScannerTest {
	private class Scan(text: String) {
		val source = LitheSource("a.lithe", text)
		val diagnostics = Diagnostics(source)
		val scanner = KotlinScanner(source.content, diagnostics)
		val text = source.content

		/** The text inside the bracket opened by the first `{` of [text], or null. */
		fun inner(open: Char = '{'): String? {
			val start = text.indexOf(open)
			val end = scanner.closing(start)
			return if (end < 0) null else text.substring(start + 1, end)
		}
	}

	@Test
	fun bracketsInsideStringsAndCharsDoNotCount() {
		assertEquals("a \"}\" b", Scan("{a \"}\" b} tail }").inner())
		assertEquals("'}' x", Scan("{'}' x} }").inner())
		assertEquals("'\\'' ", Scan("{'\\'' }} }").inner())
	}

	@Test
	fun templatesNestStringsAndCode() {
		assertEquals("\"\${m[\"}\"]}\"", Scan("{\"\${m[\"}\"]}\"} }").inner())
		assertEquals("\"\"\"\${ \"}\" }\"\"\"", Scan("{\"\"\"\${ \"}\" }\"\"\"} }").inner())
	}

	@Test
	fun rawStringEndsAtTheLastQuoteOfARun() {
		assertEquals("\"\"\"a\"\"\"\"", Scan("{\"\"\"a\"\"\"\"} }").inner())
	}

	@Test
	fun commentsAreSkippedAndBlockCommentsNest() {
		assertEquals("x // }\n", Scan("{x // }\n} }").inner())
		assertEquals("/* /* } */ } */ y", Scan("{/* /* } */ } */ y} }").inner())
	}

	@Test
	fun backtickIdentifierMayHoldABracket() {
		assertEquals("`a}b`", Scan("{`a}b`} }").inner())
	}

	@Test
	fun mismatchedBracketIsReportedAtTheCloser() {
		val scan = Scan("x\n(a]")
		assertEquals(-1, scan.scanner.closing(2))
		assertEquals(listOf("a.lithe:2:3: expected `)` but found `]`"), scan.diagnostics.list.map { it.toString() })
	}

	@Test
	fun unclosedBracketIsReportedAtTheOpener() {
		val scan = Scan("ab {\n x")
		assertEquals(-1, scan.scanner.closing(3))
		assertEquals(listOf("a.lithe:1:4: `{` is never closed"), scan.diagnostics.list.map { it.toString() })
	}

	@Test
	fun topLevelSplitSkipsCommasInLambdasStringsAndBrackets() {
		val scan = Scan("a, f(1, 2), { x, y -> x }, \"p,q\", 'c', b")
		val parts = scan.scanner.splitTopLevel(Span(0, scan.text.length), ',').map { scan.text.substring(it.start, it.end) }
		assertEquals(listOf("a", "f(1, 2)", "{ x, y -> x }", "\"p,q\"", "'c'", "b"), parts)
	}

	@Test
	fun lambdaParamsMatchesParametersButNotWhenBranches() {
		val lambda = Scan("e -> body")
		assertNotNull(lambda.scanner.lambdaParams(Span(0, lambda.text.length)))
		val tuple = Scan(" (a, _) -> body")
		assertEquals(Span(0, 10), tuple.scanner.lambdaParams(Span(0, tuple.text.length)))
		val pair = Scan("a, b -> body")
		assertEquals(Span(0, 7), pair.scanner.lambdaParams(Span(0, pair.text.length)))
		for (other in listOf("when (x) { 1 -> a }", "user.name", "a: Int -> b", "if (x) y")) {
			assertNull(Scan(other).let { it.scanner.lambdaParams(Span(0, it.text.length)) }, other)
		}
	}

	@Test
	fun referencesSkipStringsCommentsAndMembersButKeepTemplates() {
		val scan = Scan("val a = \"b \${c} \$h \\\$i\" + d.e // f\n + /* g */ j..k + 1f")
		assertEquals(listOf("val", "a", "c", "h", "d", "j", "k"), scan.scanner.references(Span(0, scan.text.length)).map { scan.text.substring(it.start, it.end) })
	}

	@Test
	fun stringLineRangesListLinesStartingInsideAString() {
		val scan = Scan("val s = \"\"\"\n  one\n  two\"\"\"\nval t = 1")
		val lines = scan.scanner.stringLineRanges(Span(0, scan.text.length)).map { scan.text.substring(it.start, it.end) }
		assertEquals(listOf("  one", "  two\"\"\""), lines)
	}
}

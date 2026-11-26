package io.github.ayfri.lithe.compiler

import androidx.compose.runtime.Composable
import io.github.ayfri.lithe.Element
import io.github.ayfri.lithe.Text
import io.github.ayfri.lithe.attr
import io.github.ayfri.lithe.renderToString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import io.github.ayfri.lithe.appendEscaped as runtimeEscaped

/** Checks the compiler's static HTML against the runtime's writer, which defines the bytes of a page. */
class HtmlTest {
	private val span = Span(0, 0)

	@Composable
	private fun Render(node: Node) {
		when (node) {
			is TextNode -> Text(node.value)
			is ElementNode -> Element(node.tag, { for (attribute in node.attributes) attr(attribute.name, (attribute as StaticAttr).value.orEmpty()) }) {
				for (child in node.children) Render(child)
			}
			else -> error("not part of the corpus")
		}
	}

	private fun parsedElement(html: String) = Parsed(html).also { assertEquals(emptyList(), it.errors, html) }.file.markup.single() as ElementNode

	@Test
	fun escapingMatchesTheRuntime() {
		for (text in listOf("& < > \" ' \t \r", "plain", "é日本  ", "&amp; &lt;", "a\r\nb", "")) {
			for (attribute in listOf(false, true)) {
				assertEquals(
					StringBuilder().runtimeEscaped(text, attribute).toString(),
					StringBuilder().appendEscaped(text, attribute).toString(),
					"$text attribute=$attribute",
				)
			}
		}
	}

	@Test
	fun staticElementsWriteWhatTheRuntimeWrites() {
		val corpus = listOf(
			"<p class=\"a b\" title='x \"q\" & y'>a & b < c > d \"e\" 'f' ${Char(0xE9)}</p>",
			"<div><br><input disabled value=\"\" type=text><img src=\"a.png\" alt=\"\"></div>",
			"<pre>\nx\n</pre>",
			"<textarea>\n\ny</textarea>",
			"<script type=\"module\">if (a < b && \"</div>\") { x() }</script>",
			"<div><style>a > b { color: red }</style></div>",
			"<ul><li>a</li><li>b &amp; c</li></ul>",
		)
		for (html in corpus) {
			val element = parsedElement(html)
			assertTrue(element.isStatic(), html)
			assertEquals(renderToString { Render(element) }, element.toHtml(), html)
		}
	}

	@Test
	fun carriageReturnsAreWrittenAsReferences() {
		val element = ElementNode("p", listOf(StaticAttr("title", "a\rb", span)), listOf(TextNode("c\rd", span)), false, span)
		assertEquals("<p title=\"a&#13;b\">c&#13;d</p>", element.toHtml())
		assertEquals(renderToString { Render(element) }, element.toHtml())
	}

	@Test
	fun dynamicPartsMakeAnElementNonStatic() {
		assertFalse(parsedElement("<p>{x}</p>").isStatic())
		assertFalse(parsedElement("<p class=\"a {b}\">x</p>").isStatic())
		assertFalse(parsedElement("<p><b @click={x}>y</b></p>").isStatic())
		assertTrue(parsedElement("<p>a<!-- c --><b>y</b></p>").isStatic())
	}

	@Test
	fun scriptContentCannotHoldItsOwnEndTag() {
		val script = ElementNode("script", emptyList(), listOf(TextNode("a </scripts> b", span)), true, span)
		kotlin.runCatching { script.toHtml() }.let { assertTrue(it.exceptionOrNull() is IllegalArgumentException) }
	}
}

package io.github.ayfri.lithe.compiler

import kotlin.test.Test
import kotlin.test.assertEquals

class WhitespaceTest {
	private fun collapsed(text: String) = parse(LitheSource("src/A.lithe", text)).let {
		assertEquals(emptyList(), it.diagnostics.map(Diagnostic::toString), text)
		dump(it.file.markup)
	}

	@Test
	fun whitespaceBesideBlockSiblingsGoesAndBetweenInlineOnesBecomesOneSpace() {
		assertEquals("<div><p>'a'</p><span>'b'</span>' '<b>'c'</b></div>", collapsed("<div>\n\t<p>a</p>\n\t<span>b</span>\n\t<b>c</b>\n</div>"))
	}

	@Test
	fun containersDropWhitespaceBetweenBlocksToo() {
		assertEquals("<ul>@if(a){<li></li>}@for(x in xs;){<li></li>}<B></B></ul>", collapsed("<ul>\n\t@if (a) { <li></li> } @for (x in xs) { <li></li> } <B/>\n</ul>"))
		assertEquals("<ul><B>'a '<i></i></B></ul>", collapsed("<ul><B>a <i></i></B></ul>"))
	}

	@Test
	fun inlineOnlyParentKeepsASingleSpaceAtItsEdges() {
		assertEquals("<span>' a b '</span>", collapsed("<span> a \n\t b </span>"))
		assertEquals("<div><B></B>' '<B></B></div>", collapsed("<div><B/> <B/></div>"))
	}

	@Test
	fun blockEdgesAndBracesAreTrimmed() {
		assertEquals("<p>'a'</p>", collapsed("<p> a </p>"))
		assertEquals("<p>@if(a){'yes'}</p>", collapsed("<p>@if (a) {  yes  }</p>"))
		assertEquals("<C>'x'</C>", collapsed("<C> x </C>"))
	}

	@Test
	fun preAndTextareaKeepTheirContentMinusTheFirstNewline() {
		assertEquals("<pre>'  a  b\n'</pre>", collapsed("<pre>\n  a  b\n</pre>"))
		assertEquals("<textarea>'\n y '</textarea>", collapsed("<textarea>\n\n y </textarea>"))
		assertEquals("<pre><code>'  x  '</code></pre>", collapsed("<pre><code>  x  </code></pre>"))
		assertEquals("<pre raw>'{  @a  }'</pre>", collapsed("<pre @raw>{  @a  }</pre>"))
	}

	@Test
	fun scriptContentIsNeverCollapsed() {
		assertEquals("<div><script raw>'a  //  b\n  c'</script></div>", collapsed("<div><script>a  //  b\n  c</script></div>"))
	}

	@Test
	fun onlyAsciiWhitespaceCollapses() {
		val nbsp = Char(0xA0)
		assertEquals("<p>'a$nbsp${nbsp}b c'</p>", collapsed("<p>a&nbsp;&nbsp;b  \n c</p>"))
	}

	@Test
	fun adjacentTextFromRawBlocksIsMerged() {
		assertEquals("<p>'a b c'</p>", collapsed("<p>a @raw { b } c</p>"))
	}
}

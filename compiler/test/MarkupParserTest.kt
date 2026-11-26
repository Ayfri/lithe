package io.github.ayfri.lithe.compiler

import kotlin.test.Test
import kotlin.test.assertEquals

class MarkupParserTest {
	private fun markup(text: String) = Parsed(text).also { assertEquals(emptyList(), it.errors, text) }.markup

	@Test
	fun atStartsABlockOnlyAfterANonIdentifierCharAndBeforeAnIdentifier() {
		assertEquals("<p>'a@b.com'</p>", markup("<p>a@b.com</p>"))
		assertEquals("'@ x'", markup("@ x"))
		assertEquals("@header' (note)'", markup("@header (note)"))
		assertEquals("@row(u)", markup("@row(u)"))
		assertEquals("@children", markup("@children"))
	}

	@Test
	fun closingBraceEndsABlockOnlyDirectlyInsideIt() {
		assertEquals("'a } b'", markup("a } b"))
		assertEquals("@if(a){' x '}' c'", markup("@if (a) { x } c"))
		assertEquals("@if(a){' '<p>'}'</p>' '}", markup("@if (a) { <p>}</p> }"))
	}

	@Test
	fun elseChainsContinueAcrossNewlines() {
		assertEquals("@if(a){' x '}@if(b){' y '}@else{' z '}", markup("@if (a) { x }\n@else if (b) { y }\n  @else { z }"))
		assertEquals("@if(a){' x '}' text'", Parsed("@if (a) { x } text").markup)
	}

	@Test
	fun elseWithoutIfIsAnErrorEvenAfterABlockThatIsNotAnIf() {
		assertEquals(listOf("1:1: `@else` has no `@if` before it, and a `@for` only takes `@else { }`"), Parsed("@else { x }").errors)
		assertEquals(listOf("1:15: `@else` has no `@if` before it, and a `@for` only takes `@else { }`"), Parsed("@if (a) { x } @else text").errors)
	}

	@Test
	fun forSplitsHeaderAndKeyAtTopLevelCommas() {
		assertEquals("@for((a, b) in map;a){' x '}", markup("@for ((a, b) in map, key = a) { x }"))
		assertEquals("@for(i in f(1, 2);){' x '}", markup("@for (i in f(1, 2)) { x }"))
		assertEquals(listOf("1:16: only `key = ...` can follow the loop header"), Parsed("@for (x in xs, key == x) { }").errors)
	}

	@Test
	fun forTakesAnElseBlockAndKeyABlock() {
		assertEquals("@for(x in xs;){' a '}@else{' b '}", markup("@for (x in xs) { a }\n@else { b }"))
		assertEquals("@for(x in xs;){' a '}' c'", markup("@for (x in xs) { a } c"))
		assertEquals("@key(user.id){' a '}", markup("@key (user.id) { a }"))
		assertEquals(1, Parsed("@for (x in xs) { a } @else if (b) { c }").errors.size)
		assertEquals(1, Parsed("@key { a }").errors.size)
	}

	@Test
	fun valTakesItsLineAndTheWhitespaceAfterIt() {
		assertEquals("@val(a;;1 + 1)'x'", markup("@val a = 1 + 1\n\tx"))
		assertEquals("@val(a;Map<String, (Int) -> Unit>;m)", markup("@val a: Map<String, (Int) -> Unit> = m"))
		assertEquals("@val(a;;f(1,\n 2) == \"}\")<b></b>", markup("@val a = f(1,\n 2) == \"}\"\n<b></b>"))
		assertEquals("@if(x){' '@val(a;;b)}", markup("@if (x) { @val a = b\n}"))
		for (invalid in listOf("@val", "@val a", "@val a =", "@val (a, b) = c", "@val a = b\n\t.c()")) {
			assertEquals(1, Parsed(invalid).errors.size, invalid)
		}
	}

	@Test
	fun everyAttributeForm() {
		assertEquals(
			"<input type='text' value='v' disabled id={id} {*rest} class=\"btn \$v \${a|\"b,c\"}\" title='costs \$5' data={x}></input>",
			markup("<input type=text value='v' disabled {id} {*rest} class=\"btn \$v \${a, \"b,c\"}\" title=\"costs \$5\" data={x}>"),
		)
		assertEquals("<a title='a & b' class=\"x{y}\"></a>", markup("<a title=\"a &amp; b\" class=\"x{y}\"></a>"))
	}

	@Test
	fun directivesSplitEventParametersFromTheBody() {
		assertEquals(
			"<input @input(e){x = 1} @click(){n++} @@value={name} @this(el){f(el)} @style[color>color|fontSize>font-size|\"a\" to \"b,c\"]></input>",
			markup("<input @input={e -> x = 1} @click={n++} @@value={name} @this={ el -> f(el) } @style={color, fontSize, \"a\" to \"b,c\"}>"),
		)
	}

	@Test
	fun rawTextElementsAreNeverParsed() {
		assertEquals("<script raw>'var a = \"</div>\"; {'</script>'after'", markup("<script>var a = \"</div>\"; {</SCRIPT>after"))
		assertEquals("<pre raw>'val m = f { it > 0 } @x'</pre>", markup("<pre @raw>val m = f { it > 0 } @x</pre>"))
		assertEquals("<script raw>'a &lt; b'</script>", markup("<script>a &lt; b</script>"))
	}

	@Test
	fun rawBlockCountsBracesOnly() {
		assertEquals("' a { b } '", markup("@raw { a { b } }"))
	}

	@Test
	fun componentContentDistinguishesLambdasFromExpressions() {
		assertEquals("<List items={u}>' '' '@children(user){' '<li>{user.name}</li>' '}</List>", markup("<List items={u}> { user -> <li>{user.name}</li> } </List>"))
		assertEquals("<Card>{user.name}</Card>", markup("<Card>{user.name}</Card>"))
		assertEquals("<T>@row(u){<td>{u}</td>}</T>", markup("<T>@row {u -><td>{u}</td>}</T>"))
		assertEquals("<Item @select(e){selected = e.id}></Item>", markup("<Item @select={e -> selected = e.id} />"))
		assertEquals(listOf("1:6: `@row { }` fills a children prop of a component, it only works between the tags of a component"), Parsed("<div>@row { x }</div>").errors)
	}

	@Test
	fun awaitBlocksAndTheShortForm() {
		assertEquals(
			"@await(load(id)){' . '}@then(user){' '{user}' '}@catch(e){' '{e}' '}",
			markup("@await (load(id)) { . } @then { user -> {user} } @catch { e -> {e} }"),
		)
		assertEquals("@await(x){-}@then(user){' '{user}' '}", markup("@await (x) { user -> {user} }"))
	}

	@Test
	fun headAndHtmlBlocks() {
		assertEquals("@head{' '<title>{t}</title>' '}", markup("@head { <title>{t}</title> }"))
		assertEquals("<p>@html(post.body)</p>", markup("<p>@html(post.body)</p>"))
	}

	@Test
	fun characterReferences() {
		assertEquals("'& < Tom & Jerry ${Char(0xA9)}'", markup("&amp; &#x3C; Tom & Jerry &copy;"))
		val unknown = Parsed("a &foo; b")
		assertEquals(listOf("1:3: unknown character reference `&foo;`"), unknown.errors)
		assertEquals("'a &foo; b'", unknown.markup)
	}

	@Test
	fun scriptAndStyleBlocksAreTakenOutOfTheMarkup() {
		val parsed = Parsed("<script kotlin>\nprop val a: Int\n</script>\n<style>a{}</style><style global>b{}</style><div><style>c{}</style></div>")
		assertEquals(emptyList(), parsed.errors)
		assertEquals(listOf("a"), parsed.file.props.map { it.name })
		assertEquals(listOf("a{}" to false, "b{}" to true), parsed.file.styles.map { it.css to it.global })
		assertEquals("'\n'<div><style raw>'c{}'</style></div>", parsed.markup)
	}

	@Test
	fun scriptKotlinMisplacedOrRepeatedIsAnError() {
		assertEquals(
			listOf("1:40: only one `<script kotlin>` block is allowed"),
			Parsed("<script kotlin>prop val a: Int</script><script kotlin></script>").errors,
		)
		assertEquals(listOf("1:6: `<script kotlin>` goes at the top level of the file"), Parsed("<div><script kotlin></script></div>").errors)
	}

	@Test
	fun unclosedAndStrayTagsAreAllReportedInSourceOrder() {
		assertEquals(
			listOf("1:1: `<div>` is never closed", "2:1: `<p>` is never closed", "3:1: stray `</span>`"),
			Parsed("<div>\n<p>\n</span>\n").errors,
		)
		assertEquals(listOf("1:6: `<p>` is never closed"), Parsed("<div><p>x</div>").errors)
		assertEquals(listOf("1:5: `<br>` is a void element, it has no end tag"), Parsed("<br></br>").errors)
		assertEquals("<div></div>'x'", markup("<div />x"))
	}

	@Test
	fun unclosedKotlinFragmentStopsTheParse() {
		assertEquals(listOf("1:6: `{` is never closed"), Parsed("<div>{a <p>").errors)
	}

	@Test
	fun lessThanBeforeANonLetterIsText() {
		assertEquals("'a < b <3'", markup("a < b <3"))
		assertEquals("<!-- x --><p></p>", markup("<!-- x --><p></p>"))
	}
}

package io.github.ayfri.lithe.compiler

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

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
	fun theCommasOfTypeArgumentsDoNotSplitALoopHeader() {
		assertEquals("@for(x in listOf<Pair<Int, Int>>();x){' a '}", markup("@for (x in listOf<Pair<Int, Int>>(), key = x) { a }"))
		/** A `<` that doesn't close inside its brackets is a comparison. */
		assertEquals("@for(x in xs.filter { it<max };if (x>0) x else 0){' a '}", markup("@for (x in xs.filter { it<max }, key = if (x>0) x else 0) { a }"))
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
			"<input type='text' value='v' disabled id={id} {*rest} class={a|\"b,c\"} title=\"costs \${v}\" data={x}></input>",
			markup("<input type=text value='v' disabled {id} {*rest} class={a, \"b,c\"} title=\"costs \${v}\" data={x}>"),
		)
		assertEquals("<a title='a & b' class=\"x{y}\" rel='\$a'></a>", markup("<a title=\"a &amp; b\" class=\"x{y}\" rel=\"\$a\"></a>"))
	}

	@Test
	fun listEntriesSplitAtTheCommasOfTheListOnly() {
		fun entries(value: String) = markup("<p data={$value}></p>")
		assertEquals("<p data={a|f(b, c)|\"d, e\"}></p>", entries("a, f(b, c), \"d, e\","))
		assertEquals("<p data={mapOf<String, Int>()}></p>", entries("mapOf<String, Int>()"))
		assertEquals("<p data={a<b|c}></p>", entries("a<b, c"))
		assertEquals("<p data={a < b|c > d}></p>", entries("a < b, c > d"))
		assertEquals("<p data={items.map { x, y -> x }}></p>", entries("items.map { x, y -> x }"))
	}

	@Test
	fun directivesSplitEventParametersFromTheBody() {
		assertEquals(
			"<input oninput(e){x = 1} onclick(){n++} @ref(){name} @mount(el){f(el)} @mount(it){g(it)}></input>",
			markup("<input oninput { e -> x = 1 } onclick { n++ } @ref={name} @mount={ el -> f(el) } @mount={ g(it) }>"),
		)
		assertEquals(1, Parsed("<input @ref={e -> f(e)}>").errors.size)
	}

	@Test
	fun funDeclaresTypedParametersAndMarkup() {
		assertEquals(
			"@fun row(user;User;|map;Map<String, Int>;emptyMap()|on;(Int, Int) -> Unit;){' '<td></td>' '}'x'",
			markup("@fun row(user: User, map: Map<String, Int> = emptyMap(), on: (Int, Int) -> Unit) { <td></td> }\n\tx"),
		)
		assertEquals("@fun empty(){}", markup("@fun empty() { }").replace("{' '}", "{}"))
		for (invalid in listOf("@fun { }", "@fun row { }", "@fun row(user) { }", "@fun row(user: User)")) {
			assertEquals(true, Parsed(invalid).errors.isNotEmpty(), invalid)
		}
	}

	@Test
	fun aReferenceAloneIsTheAttributeItNames() {
		assertEquals("<input value={::value} checked={form::checked}></input>", markup("<input {::value} {form::checked}>"))
		assertEquals(1, Parsed("<input {a.b}>").errors.size)
	}

	@Test
	fun whenTakesBranchesOfConditionsAndMarkup() {
		assertEquals(
			"@when(x){null->{' a '}is Foo if x.on->{' b '}else->{<p></p>}}",
			markup("@when (x) {\n\tnull -> { a }\n\tis Foo if x.on -> { b }\n\telse -> {<p></p>}\n}"),
		)
		assertEquals("@when(){a > 1->{' b '}}", markup("@when { a > 1 -> { b } }"))
		assertEquals("@when(val y = f(x)){1, 2->{' b '}}", markup("@when (val y = f(x)) { 1, 2 -> { b } }"))
		for (invalid in listOf("@when (x)", "@when (x) { a }", "@when (x) { a -> b }", "@when (x) { a -> { }")) {
			assertEquals(true, Parsed(invalid).errors.isNotEmpty(), invalid)
		}
	}

	/** A regex that looked for `-->` after each `<!--` took quadratic time, 43 s on these. */
	@Test
	fun aLongScriptIsCheckedInLinearTime() {
		val content = "<!--".repeat(25_000)
		val time = measureTime {
			assertEquals(emptyList(), Parsed("<script>$content</script>").errors)
			assertEquals(1, Parsed("<script>$content<script></script>").errors.size)
		}
		assertTrue(time < 5.seconds, "$time")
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
		assertEquals("<Item onSelect(){selected = it.id}></Item>", markup("<Item onSelect { selected = it.id } />"))
		assertEquals("<Item onSelect(_){Unit}></Item>", markup("<Item onSelect={_ -> Unit} />"))
		assertEquals("<Item onSelect(){} onDone(){x = { 1 }} {*rest}></Item>", markup("<Item onSelect{} onDone {\n\tx = { 1 }\n} {*rest} />"))
		/** A brace on the next line is an attribute of its own, and `on` alone names no event. */
		assertEquals("<Item online data={data} on={on}></Item>", markup("<Item online\n\t{data} on={on} />"))
		assertEquals(listOf("1:6: `@row { }` fills a children prop of a component, it only works between the tags of a component"), Parsed("<div>@row { x }</div>").errors)
	}

	@Test
	fun awaitTakesItsContentThenAPendingAndACatchBlock() {
		assertEquals(
			"@await(val user = load(id)){' '{user}' '}@pending{' . '}@catch(e){' '{e}' '}",
			markup("@await (val user = load(id)) { {user} } @pending { . }\n@catch (e) { {e} }"),
		)
		assertEquals("@await(save()){' x '}' pending'", markup("@await (save()) { x } pending"))
		/** The two blocks come in either order. */
		assertEquals("@await(a){' x '}@pending{' z '}@catch(e){' y '}", markup("@await (a) { x } @catch (e) { y } @pending { z }"))
		for (invalid in listOf(
			"@pending { }", "@catch (e) { }", "@await { x }", "@await (a) { } @catch { }", "@await (a) { } @catch (e: Exception) { }",
			"@await (a) { } @pending { } @pending { }",
		)) assertEquals(true, Parsed(invalid).errors.isNotEmpty(), invalid)
	}

	@Test
	fun tryTakesItsContentThenACatchThatMayNameTheErrorAndTheRetry() {
		assertEquals("@try{' '<p>{x}</p>' '}@catch(error,retry){' '<b>{error}</b>' '}", markup("@try { <p>{x}</p> } @catch { error, retry -> <b>{error}</b> }"))
		assertEquals("@try{' x '}@catch(error,){' y '}", markup("@try { x } @catch { error -> y }"))
		assertEquals("@try{' x '}@catch(,){' y '}", markup("@try { x } @catch { y }"))
		assertEquals("@try{' x '}", markup("@try { x }"))
		assertEquals("@try{' x '}' y'", markup("@try { x } y"))
		for (invalid in listOf("@catch { y }", "@try { x } @catch (e) { y }", "@try { x } @catch { a, b, c -> y }")) {
			assertEquals(true, Parsed(invalid).errors.isNotEmpty(), invalid)
		}
	}

	@Test
	fun headAndHtmlBlocks() {
		assertEquals("<head>{' '<title>{t}</title>' '}", markup("<head> <title>{t}</title> </head>"))
		assertEquals("<p>@html(post.body)</p>", markup("<p>@html(post.body)</p>"))
	}

	@Test
	fun characterReferences() {
		assertEquals("'& < Tom & Jerry ${Char(0xA9)}'", markup("&amp; &#x3C; Tom & Jerry &copy;"))
		/** The numbers a browser reads as other characters: those of windows-1252, and those that are none. */
		assertEquals("'\u2019 \u20AC \uFFFD \uFFFD'", markup("&#146; &#x80; &#0; &#xD800;"))
		/** windows-1252 has no character for these five, which a browser keeps as they are. */
		assertEquals("'\u0081\u008D\u008F\u0090\u009D'", markup("&#129;&#x8D;&#143;&#x90;&#157;"))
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

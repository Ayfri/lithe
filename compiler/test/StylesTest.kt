package io.github.ayfri.lithe.compiler

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

class StylesTest {
	private val scope = scopeClass("/src/A.lithe")

	private fun compiled(text: String, constants: Set<String> = emptySet()) = compile(LitheSource("src/A.lithe", text), CompileOptions(constants))

	/** The CSS constant of the JVM output, with the scope class written `S`. */
	private fun css(style: String, constants: Set<String> = emptySet()): String {
		val result = compiled("<div class=\"a\"><p>x</p></div>\n<style>$style</style>", constants)
		/** These stylesheets come without the elements they style. */
		assertEquals(emptyList(), result.diagnostics.filterNot { it.code == DiagnosticCode.UnusedSelector }.map { it.toString() }, style)
		val jvm = result.component!!.jvm
		return jvm.substringAfter("const val AStyles: String = \"").substringBefore("\"\n").replace(scope, "S")
	}

	private fun errors(markup: String) = compiled(markup).diagnostics.map { it.message }

	@Test
	fun selectorsAreScopedOnEveryCompoundAndMinified() {
		assertEquals(".a.S>p.S,div.S:hover::before{margin:0 auto;color:red}", css(".a > p ,\n div:hover::before {\n margin: 0  auto ;\n color: red;\n }"))
		assertEquals(".S:focus-visible{a:b}*.S{c:d}", css(":focus-visible { a: b } * { c: d }"))
		assertEquals(".a.S em,body{a:b}.b.S.open{c:d}", css(".a :global(em), :global(body) { a: b } .b:global(.open) { c: d }"))
		assertEquals(".a.S{b:c;& p.S{d:e}&.open{f:g}}", css(".a { b: c; & p { d: e } &.open { f: g } }"))
		assertEquals("input[type=\\\"a, b\\\"].S:not(.x,.y){a:b}", css("input[type=\"a, b\"]:not(.x, .y) { a: b }"))
	}

	@Test
	fun whatAGlobalHoldsStaysWhereItIsWritten() {
		assertEquals(
			".a.S a:hover,body::before{b:c}.a.S:has(img),p.S:not(.b),p.S:is(.x,.a),.c.a.S{d:e}",
			css(
				".a :global(a):hover, :global( body )::before { b: c } " +
					".a:has(:global(img)), p:not(:global(.b)), p:is(:global(.x), .a), :global(.c).a { d: e }",
			),
		)
		assertEquals(
			".a.S{&.open:hover{b:c}& em{d:e}&:has(i){f:g}}",
			css(".a { &:global(.open):hover { b: c } & :global(em) { d: e } &:has(:global(i)) { f: g } }"),
		)
		assertContains(compiled("<style global>.a :global(em) { b: c }</style>").component!!.jvm, "\".a em{b:c}\"")
	}

	/** They belong to the root element of the page, which no component writes, so a scope class on them matches nothing. */
	@Test
	fun viewTransitionPseudoElementsTakeNoScope() {
		assertEquals(
			"::view-transition-old(card){a:b}::view-transition-group(*),::view-transition{c:d}.a.S ::view-transition{e:f}",
			css("::view-transition-old(card) { a: b } ::view-transition-group(*), ::view-transition { c: d } .a ::view-transition { e: f }"),
		)
	}

	@Test
	fun anUnquotedUrlHoldsNoComment() {
		assertEquals(
			".a.S{background:url(/img/*.png) no-repeat;mask:URL( a/*b ) x;c:d}",
			css(".a { background: url(/img/*.png) /* one */ no-repeat; mask: URL( a/*b ) /* two */ x; c: d }"),
		)
	}

	/** The custom property of a runtime value sits on the elements of the component, so one without any never sets it. */
	@Test
	fun aRuntimeValueNeedsAnElementToSitOn() {
		val script = "<script kotlin>\nprop val color: String\n</script>\n"
		val style = "\n<style>:global(p) { color: \$color; }</style>"
		assertContains(compiled("$script<Card />$style").diagnostics.single().message, "no element")
		assertEquals(emptyList(), compiled("$script<Card><p>x</p></Card>$style").diagnostics)
	}

	/** One selector per entry, so each keeps the scope around the list and its own specificity, which `:is()` would level up. */
	@Test
	fun aListInAGlobalKeepsTheSelectorsAroundIt() {
		assertEquals(
			"h1,.title{a:b}.a.S h1,.a.S h2,h3 p.S,h4 p.S{b:c}",
			css(":global(h1, .title) { a: b } .a :global(h1, h2), :global(h3, h4) p { b: c }"),
		)
		assertEquals(".a.S a::before,.a.S b:after{c:d}", css(".a :global(a::before, b:after) { c: d }"))
		/** Written out, the entries of a list inside `:not()` would match what the list excludes. */
		assertEquals("p.S:not(:is(.x,.y)):has(em :is(.z,i)){c:d}", css("p:not(:global(.x, .y)):has(em :global(.z, i)) { c: d }"))
		val unused = compiled("<p>x</p>\n<style>.a :global(em, i) { c: d }</style>")
		assertEquals(1, unused.diagnostics.size, unused.diagnostics.toString())
	}

	@Test
	fun aGlobalElementNameCantBeGluedToTheSelectorBeforeIt() {
		val message = "`:global(div)` can't follow another selector without a space because an element name only comes first"
		for (style in listOf(".a:global(div) { b: c }", "p:hover:global(div) { b: c }", ".a { &:global(div) { b: c } }", ".a:global(div, .b) { b: c }")) {
			assertEquals(listOf(message), compiled("<p class=\"a\">x</p>\n<style>$style</style>").diagnostics.filterNot { it.warning }.map { it.message }, style)
		}
	}

	/** Utility class names hold characters that separate selectors when they are not escaped. */
	@Test
	fun aCustomPropertyGoesToTheRootsThatHoldWhatItStyles() {
		/** The tags of the elements of the page that carry `--S-0`, in a component whose width the rules of [style] read. */
		fun carriers(style: String, markup: String, script: String = ""): List<String> {
			val text = "<script kotlin>\n\tvar w by state(1)\n\t$script\n</script>\n$markup\n<style>$style</style>"
			val result = compiled(text)
			val jvm = checkNotNull(result.component) { result.diagnostics.joinToString { it.toString() } }.jvm
			return Regex("(?:Raw)?Element\\(\"(\\w+)\"[^\\n]*\\{\\n(?:\\t+attr[^\\n]*\\n)*?\\t+attr\\(\"style\"\\)[^\\n]*-0\"")
				.findAll(jvm).map { it.groupValues[1] }.toList()
		}
		val page = "<header><p class=\"a\">x</p></header><nav><i>y</i></nav><aside><Box><b class=\"{w}\">z</b></Box></aside>"
		assertEquals(listOf("header", "aside"), carriers(".a { width: \${w}px }", page))
		assertEquals(listOf("nav"), carriers("nav > i::after { width: \${w}px }", page))
		assertEquals(listOf("header", "nav", "aside"), carriers("i { width: \${w}px } .a:hover, p { width: \${w}px } b { width: \${w}px }", page))
		for (style in listOf(
			"i :global(em) { width: \${w}px }", "i { & em { width: \${w}px } }", "@scope (nav) { i { width: \${w}px } }",
			"i { @media (width > 1px) { & em { width: \${w}px } } }",
		)) {
			assertEquals(listOf("header", "nav", "aside"), carriers(style, page), style)
		}
		/** The rules of `@media` and the like select from the whole document, as the top level does. */
		for (style in listOf("@media (width > 1px) { i { width: \${w}px } }", "@layer a { @supports (gap: 1px) { i { width: \${w}px } } }")) {
			assertEquals(listOf("nav"), carriers(style, page), style)
		}
		/** A class set by code, and an element of a `@fun`, which renders anywhere. */
		assertEquals(listOf("header", "nav", "aside"), carriers(".a { width: \${w}px }", page, "fun f() { node.classList.add(\"a\") }"))
		assertEquals(listOf("li", "ul", "div"), carriers("li { width: \${w}px }", "@fun row() { <li>x</li> }\n<ul>@row()</ul><div>y</div>"))
	}

	@Test
	fun escapedCharactersStayPartOfTheirName() {
		assertEquals(".a\\+b.S{c:d}", css(".a\\+b { c: d }").unescaped())
		assertEquals(".a\\>b.S{c:d}", css(".a\\>b { c: d }").unescaped())
		assertEquals(".a\\~ p.S{c:d}", css(".a\\~ p { c: d }").unescaped().replace(".S p", " p"))
		assertEquals(".a\\,b.S{c:d}", css(".a\\,b { c: d }").unescaped())
		assertEquals(".a\\ b.S{c:d}", css(".a\\ b { c: d }").unescaped())
		assertEquals(".w-\\[2px\\].S p.S{c:d}", css(".w-\\[2px\\] p { c: d }").unescaped())
		assertEquals(".\\(.S>p.S{c:d}", css(".\\( > p { c: d }").unescaped())
		/** A hexadecimal escape takes the space after it, so only a second one separates two compounds. */
		assertEquals(".\\31 23.S p.S{c:d}", css(".\\31 23 p { c: d }").unescaped())
		assertEquals(".\\31 .S p.S{c:d}", css(".\\31 \n p { c: d }").unescaped())
	}

	@Test
	fun nestedAtRulesAndRelativeSelectorsAreScopedWhereTheyHaveSelectors() {
		assertEquals(
			"@layer a,b;@layer a{@supports (display:grid){p.S{a:b}}}",
			css("@layer a, b; @layer a { @supports (display:grid) { p { a: b } } }").replace("@layer a, b", "@layer a,b"),
		)
		assertEquals(".a.S{@media (hover){color:red}> p.S{b:c}& + i.S{d:e}}", css(".a { @media (hover) { color: red } > p { b: c } & + i { d: e } }").replace(">p", "> p").replace("&+i", "& + i"))
		assertEquals("@font-face{font-family:x;src:url(a.woff2)}p.S{b:c}", css("@font-face { font-family: x; src: url(a.woff2) } p { b: c }"))
		assertEquals("p.S:has(> img,.x):is(a,b){c:d}", css("p:has(> img, .x):is(a, b) { c: d }").replace(":has(>img", ":has(> img"))
		assertEquals("[data-x=\"]{,\"].S{a:\"};{\"}", css("[data-x=\"]{,\"] { a: \"};{\" }").unescaped())
	}

	/** The content of the Kotlin string literal that holds the stylesheet. */
	private fun String.unescaped() = replace("\\\\", "\u0001").replace("\\", "").replace('\u0001', '\\')

	@Test
	fun atRulesKeepTheirPreludesAndKeyframesAreNotScoped() {
		assertEquals("@media (width >= 1px){p.S{a:b}}", css("@media (width >= 1px) { p { a: b } }"))
		assertEquals("@keyframes x{from{a:b}50%{a:c}}p.S{d:e}", css("@keyframes x { from { a: b } 50% { a: c } } p { d: e }"))
		assertEquals("@import url(a.css);p.S{a:b}", css("/* c */ @import url(a.css); p { a: b /* d */ }"))
		assertEquals("a[href\$=\".pdf\"].S{content:\"\$5\"}", css("a[href\$=\".pdf\"] { content: \"\$5\" }").replace("\\", ""))
	}

	@Test
	fun theNamesOfAtRulesAreReadInAnyCase() {
		assertEquals("@KeyFrames x{from{a:b}}@MEDIA (width > 1px){p.S{c:d}}", css("@KeyFrames x { from { a: b } } @MEDIA (width > 1px) { p { c: d } }"))
		assertEquals(
			listOf("only a `const val` can go in `@font-face` because its descriptors don't read custom properties"),
			errors("<p>x</p>\n<style>@FONT-FACE { src: url(\${file}) }</style>"),
		)
	}

	@Test
	fun aCommentOnlySeparatesTheWordsItSitsBetween() {
		assertEquals(
			".a.b.S p.S{margin:1px 2px}@media screen and (width > 1px){p.S{c:d}}",
			css(".a/* c */.b /* d */ p { margin: 1px/* e *//* f */2px } @media/**/screen and/**/(width > 1px) { p { c: d } }"),
		)
	}

	@Test
	fun aDevelopmentBuildReadsTheCssFromItsTableAroundTheConstants() {
		fun page(color: String) = compile(
			LitheSource("src/A.lithe", "<p>x</p>\n<style>@media (width >= \${TABLET}px) { p { color: $color } }</style>"),
			CompileOptions(setOf("TABLET"), module = "app", devLiterals = true),
		).component!!
		val red = page("red")
		val blue = page("blue")
		assertEquals(red.jvm, blue.jvm)
		assertContains(red.jvm, "val AStyles: String get() = devLiterals(\"app/src/A.lithe\").let { __literals -> \"\${__literals[0]}\${TABLET}\${__literals[1]}\" }")
		assertEquals(listOf("@media (width >= ", "px){p.${scopeClass("app/src/A.lithe")}{color:blue}}"), blue.literals!!.jvm.take(2))
	}

	@Test
	fun constantsAreInlinedAndRuntimeValuesBecomeCustomProperties() {
		assertEquals(
			"@media (width >= \${TABLET}px){p.S{gap:\${Theme.GAP}px;width:var(--S-0);margin:var(--S-0) calc(var(--S-1) + 1px);b:var(--S-2)}}",
			css(
				"@media (width >= \${TABLET}px) { p { gap: \${Theme.GAP}px; width: \$w%; margin: \$w% calc(\${a * 2}px + 1px); b: url(\$img) } }",
				setOf("TABLET", "GAP"),
			),
		)
		val jvm = compiled("<p>x</p>\n<style>p { width: \${progress * 100}%; c: \${\"a\" on x, y}; d: url(\$img) }</style>").component!!.jvm.replace(scope, "S")
		assertContains(jvm, "styleEntry(\"--S-0\", \"\${textOf(progress * 100)}%\")")
		assertContains(jvm, "styleEntry(\"--S-1\", spaced(\"a\" on x, y))")
		assertContains(jvm, "styleEntry(\"--S-2\", \"url(\${textOf(img)})\")")
		/** Blanks inside `url( )` don't leave a `var()` inside it, which the browser wouldn't read. */
		val spaced = compiled("<p>x</p>\n<style>p { d: url( \$img ) }</style>").component!!.jvm.replace(scope, "S")
		assertContains(spaced, "styleEntry(\"--S-0\", \"url( \${textOf(img)} )\")")
		val upper = compiled("<p>x</p>\n<style>p { d: URL(\$img) }</style>").component!!.jvm.replace(scope, "S")
		assertContains(upper, "styleEntry(\"--S-0\", \"URL(\${textOf(img)})\")")
	}

	/** A custom property that holds `!important` doesn't pass it on to the declaration that reads it. */
	@Test
	fun importantStaysInTheStylesheetWhenItIsGluedToAValue() {
		val jvm = compiled("<p>x</p>\n<style>p { color: \${c}!important; width: \${w}px! Important }</style>").component!!.jvm.replace(scope, "S")
		assertContains(jvm, "p.S{color:var(--S-0)!important;width:var(--S-1)! Important}")
		assertContains(jvm, "styleEntry(\"--S-0\", c)")
		assertContains(jvm, "styleEntry(\"--S-1\", \"\${textOf(w)}px\")")
	}

	@Test
	fun runtimeValuesAreErrorsWhereCustomPropertiesDoNotWork() {
		for (style in listOf(".x-\$a { b: c }", "@media (width > \${a}px) { p { b: c } }", "p { content: \"\$a\" }", "p { \$a: b }", "color: red;")) {
			assertEquals(1, errors("<p>x</p>\n<style>$style</style>").size, style)
		}
		assertEquals(1, errors("<p>x</p>\n<style global>p { a: \$b }</style>").size)
	}

	@Test
	fun aRuntimeValueInADescriptorIsAnError() {
		fun message(rule: String) = "only a `const val` can go in `@$rule` because its descriptors don't read custom properties"
		assertEquals(
			listOf(message("font-face")),
			errors("<p>x</p>\n<style>@font-face { font-family: x; src: url(\${file}) }</style>"),
		)
		assertEquals(
			listOf(message("property")),
			errors("<p>x</p>\n<style>@property --size { syntax: '<length>'; inherits: false; initial-value: \${size} }</style>"),
		)
		assertEquals(emptyList(), errors("<p>x</p>\n<style>@media (width > 1px) { p { color: \${c} } }</style>"))
		assertEquals(emptyList(), errors("<p>x</p>\n<style>@keyframes a { from { width: \${value} } }</style>"))
		assertEquals(emptyList(), compiled("<p>x</p>\n<style>@font-face { font-family: x; src: url(\${FILE}) }</style>", setOf("FILE")).diagnostics)
	}

	@Test
	fun onlyElementsASelectorCanMatchGetTheScopeClass() {
		val jvm = compiled("<div><span class=\"a\">1</span><b class={x}>2</b><i>3</i></div>\n<style>.a { c: d }</style>").component!!.jvm.replace(scope, "S")
		assertContains(jvm, "StaticHtml(\"<span class=\\\"a S\\\">1</span>\")")
		assertContains(jvm, "attr(\"class\") { spaced(textOrNull(x), \"S\") }")
		assertContains(jvm, "StaticHtml(\"<i>3</i>\")")
	}

	@Test
	fun aClassOrIdWithNonAsciiCharactersIsScoped() {
		val result = compiled("<p class=\"carte-légende\" id=\"été\">x</p>\n<style>.carte-légende { color: red } #été { color: blue }</style>")
		assertEquals(emptyList(), result.diagnostics.map { it.toString() })
		val jvm = result.component!!.jvm.replace(scope, "S")
		assertContains(jvm, "StaticHtml(\"<p class=\\\"carte-légende S\\\" id=\\\"été\\\">x</p>\")")
		assertContains(jvm, ".carte-légende.S{color:red}#été.S{color:blue}")
		val unused = compiled("<p class=\"carte-l\">x</p>\n<style>.carte-légende { color: red }</style>").diagnostics
		assertEquals(listOf(DiagnosticCode.UnusedSelector), unused.map { it.code })
	}

	/** A string being typed is reported, the compiler doesn't fail, whether a quote comes later in the block or not. */
	@Test
	fun aStringOfTheStyleBlockThatIsNeverClosedIsAnError() {
		for (style in listOf("p::before { content: \"x }\n.b { color: red }", "p::before { content: \"x }\n.b, .c { a: \"y\" }")) {
			assertContains(errors("<p>x</p>\n<style>$style</style>"), "a string of the style block is never closed", style)
		}
	}

	/** The quoted value of an attribute selector is a string of the CSS, which doesn't make the compound match every element. */
	@Test
	fun aQuotedAttributeSelectorStillTellsWhatItMatches() {
		val jvm = compiled("<a target=\"_blank\">1</a><p>2</p>\n<style>a[target=\"_blank\"] { c: d }</style>").component!!.jvm.replace(scope, "S")
		assertContains(jvm, "StaticHtml(\"<p>2</p>\")")
		val unused = compiled("<p>x</p>\n<style>a[target=\"_blank\"] { c: d }</style>").diagnostics
		assertEquals(listOf(DiagnosticCode.UnusedSelector), unused.map { it.code })
	}

	@Test
	fun aStaticClassListOverSeveralLinesIsScoped() {
		val jvm = compiled("<span class=\"x\n\ta\">1</span>\n<style>.a { c: d }</style>").component!!.jvm.replace(scope, "S")
		assertContains(jvm, "a S\\\"")
	}
}

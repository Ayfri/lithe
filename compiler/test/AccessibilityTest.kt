package io.github.ayfri.lithe.compiler

import kotlin.test.Test
import kotlin.test.assertEquals

class AccessibilityTest {
	private fun warnings(text: String) = compile(LitheSource("src/A.lithe", text)).diagnostics.map { it.toString().removePrefix("src/A.lithe:").substringBeforeLast(" [") }

	private fun silent(vararg markups: String) {
		for (markup in markups) assertEquals(emptyList(), warnings(markup), markup)
	}

	private fun warns(expected: String, vararg markups: String) {
		for (markup in markups) assertEquals(listOf(expected), warnings(markup), markup)
	}

	@Test
	fun aClickOnALinkWithoutHrefWarns() {
		val message = "1:1: warning: `<a>` without `href` can't be reached with the keyboard, so its `onclick` needs a mouse, use a `<button>` or give it an `href`"
		warns(message, "<a onclick { println() }>Save</a>", "<a role=\"button\" onclick { println() }>Save</a>")
		silent(
			"<a href=\"/\" onclick { println() }>Save</a>",
			"<a>Save</a>",
			"<a tabindex=\"0\" role=\"button\" onclick { println() }>Save</a>",
			"<a {*attributes} onclick { println() }>Save</a>",
			"<a onclick { it.preventDefault() }>Save</a>",
			"<a onclick { println() }><button>Save</button></a>",
		)
	}

	@Test
	fun aButtonOrALinkWithNothingToReadWarns() {
		val button = "1:1: warning: `<button>` has nothing to read, so screen readers only say \"button\", write text in it or `aria-label=\"...\"`"
		warns(button, "<button></button>", "<button>  <!-- x --> </button>", "<button><svg><path /></svg></button>", "<button aria-label=\"\"><span></span></button>")
		warns(
			"1:1: warning: `<a>` has nothing to read, so screen readers only say \"link\" or spell its address, write text in it or `aria-label=\"...\"`",
			"<a href=\"/\"><img src=\"a.png\" alt=\"\"></a>",
		)
		silent(
			"<button>Save</button>",
			"<button>{label}</button>",
			"<button>@if (x) { <svg></svg> }</button>",
			"<button><Icon /></button>",
			"<button><my-icon></my-icon></button>",
			"<button><{tag}></></button>",
			"<button aria-label=\"Close\"></button>",
			"<button aria-labelledby={name}></button>",
			"<button><svg><title>Close</title></svg></button>",
			"<button><span title=\"Close\"></span></button>",
			"<a href=\"/\"><img src=\"a.png\" alt=\"Home\"></a>",
			"<a href=\"/\"><img src=\"a.png\" alt={name}></a>",
			"<button {*attributes}></button>",
			"<button @mount={ it.textContent = \"x\" }></button>",
			"<button id=\"wifi\" role=\"switch\"></button>",
			"<label>Wi-Fi <button role=\"switch\"></button></label>",
			"<button hidden></button>",
			"<a href=\"#top\" aria-hidden=\"true\" tabindex=\"-1\"></a>",
			"<a name=\"top\"></a>",
			"<div aria-hidden=\"true\"><button tabindex=\"-1\"></button><h2></h2><h4>a</h4><input></div>",
		)
		assertEquals(
			listOf("1:1: warning: `<button>` has nothing to read, so screen readers only say \"button\", write text in it or `aria-label=\"...\"`"),
			warnings("<button><style>.a { b: c }</style></button>").filter { "nothing to read" in it },
		)
	}

	@Test
	fun aFieldWithoutLabelWarns() {
		fun message(tag: String, why: String = "so screen readers don't say what it is for") =
			"1:6: warning: `<$tag>` has no label, $why, wrap it in a `<label>` or write `aria-label=\"...\"`"
		warns(message("input"), "<div><input></div>", "<div><input type=\"checkbox\" aria-label=\" \"></div>")
		warns(message("select"), "<div><select></select></div>")
		warns(
			message("textarea", "and a `placeholder` isn't one because it goes away once something is typed"),
			"<div><textarea placeholder=\"Note\"></textarea></div>",
		)
		silent(
			"<input>",
			"@if (x) { <input> }",
			"<div><input type=\"hidden\"></div>",
			"<div><input type=\"submit\"></div>",
			"<div><input type={kind}></div>",
			"<div><input aria-label=\"Name\"></div>",
			"<div><input title={name}></div>",
			"<div><input id=\"name\"></div>",
			"<div><input id={id}></div>",
			"<div><input {*attributes}></div>",
			"<label>Name <span><input></span></label>",
			"<div><input type=\"file\" class=\"hidden\"></div>",
			"<div><input type=\"file\" style=\"display: none\"></div>",
			"<div><Field><input></Field></div>",
			"<Field>@control { <div><input></div> }</Field>",
			"@fun field() { <div><input></div> }\n<label>Name @field()</label>",
			"<{tag}><input></>",
			"<my-field><input></my-field>",
		)
	}

	@Test
	fun aClickTheKeyboardCannotMakeWarns() {
		fun message(tag: String) = "1:1: warning: `<$tag onclick>` can't be used with the keyboard, use a `<button>`, or add `role`, `tabindex=\"0\"` and `onkeydown`"
		for (tag in listOf("div", "span", "p", "section", "article")) warns(message(tag), "<$tag onclick { open() }>Open</$tag>")
		warns(message("li"), "<li onclick={::open}>Open</li>")
		warns(message("img"), "<img alt=\"Open\" onclick { open() }>")
		warns(message("div"), "<div onclick { open() }>{count}</div>", "<div onclick { open() }><span>Open</span></div>", "<div onclick { it.stopPropagation(); open() }>a</div>")
		warns(message("div"), "<div onclick { open() }>@if (x) { <b>a</b> }</div>")
		silent(
			"<div onclick { open() }></div>",
			"<div onclick { open() }> <!-- backdrop --> </div>",
			"<div onclick { open() } role=\"button\">Open</div>",
			"<div onclick { open() } tabindex=\"-1\">Open</div>",
			"<div onclick { open() } onkeydown { open() }>Open</div>",
			"<div onclick { open() } aria-hidden=\"true\">Open</div>",
			"<div aria-hidden=\"true\"><div onclick { open() }>Open</div></div>",
			"<div onclick { it.stopPropagation() }>Open</div>",
			"<div onclick={event -> event.stopPropagation(); event.preventDefault()}>Open</div>",
			"<div onclick {}>Open</div>",
			"<div onclick { open() } {*attributes}>Open</div>",
			"<div onclick { open() }><button>Open</button></div>",
			"<div onclick { open() }><ul><li><a href=\"/\">Open</a></li></ul></div>",
			"<div onclick { open() }><Card /></div>",
			"<div onclick { open() }>@if (x) { <button>a</button> }</div>",
			"<div onclick { open() }>@for (x in list) { <Card /> }</div>",
			"<script kotlin>\nprop val children: @Markup () -> Unit\n</script>\n<div onclick { println() }>@children()</div>",
			"<div onclick { open() }><div @mount={ draw(it) }></div></div>",
			"<ul onclick { open() }><li>Open</li></ul>",
		)
	}

	@Test
	fun aTabindexAboveZeroWarns() {
		fun message(value: Int) =
			"1:4: warning: `tabindex=\"$value\"` puts this before every element without one in the keyboard order, write `tabindex=\"0\"` to follow the order of the page"
		warns(message(3), "<p tabindex=\"3\">a</p>")
		warns(message(1), "<p tabindex={1}>a</p>")
		silent("<p tabindex=\"0\">a</p>", "<p tabindex=\"-1\">a</p>", "<p tabindex={order}>a</p>")
	}

	@Test
	fun aHeadingThatSkipsALevelWarns() {
		fun message(column: Int, level: Int, above: Int) =
			"1:$column: warning: `<h$level>` after `<h$above>` skips a level, so screen reader users look for a section that isn't there, write `<h${above + 1}>`"
		warns(message(11, 3, 1), "<h1>a</h1><h3>b</h3>")
		warns(message(36, 3, 1), "<h1>a</h1> <p>{text}<b>b</b></p> @ <h3>b</h3>")
		warns(message(32, 4, 2), "<h1>a</h1><div><h2>b</h2></div><h4>c</h4>")
		silent(
			"<h1>a</h1><h2>b</h2><h3>c</h3><h2>d</h2><h3>e</h3>",
			"<h3>a</h3><h1>b</h1>",
			"<h1>a</h1><div><h2>b</h2></div><h3>c</h3>",
			"<h1>a</h1><Section /><h3>b</h3>",
			"<h1>a</h1><div><Section /></div><h3>b</h3>",
			"<h1>a</h1>@if (x) { <h2>b</h2> }<h3>c</h3>",
			"<script kotlin>\nprop val children: @Markup () -> Unit\n</script>\n<h1>a</h1>@children()<h3>c</h3>",
			"<h1>a</h1><my-title></my-title><h3>c</h3>",
			"<h1>a</h1><div role=\"heading\" aria-level=\"2\">b</div><h3>c</h3>",
			"<h1>a</h1><h2 {*attributes}>b</h2><h3>c</h3>",
			"<h1>a</h1><section><h3>b</h3></section>",
			"<h1>a</h1><h3 aria-hidden=\"true\">b</h3>",
		)
	}

	@Test
	fun aFrameWithoutTitleWarns() {
		val message = "1:1: warning: `<iframe>` without `title` is announced as a frame with no name, write `title=\"...\"` to say what it shows"
		warns(message, "<iframe src=\"/map\"></iframe>", "<iframe src=\"/map\" title=\"\"></iframe>")
		silent(
			"<iframe title=\"Map\"></iframe>",
			"<iframe title={name}></iframe>",
			"<iframe aria-label=\"Map\"></iframe>",
			"<iframe {*attributes}></iframe>",
			"<iframe src=\"/t\" style=\"display:none\"></iframe>",
		)
	}

	@Test
	fun anUnknownAriaAttributeWarns() {
		fun message(name: String, meant: String?) =
			"1:4: warning: `$name` isn't an ARIA attribute, so screen readers ignore it" + meant?.let { ", write `$it`" }.orEmpty()
		warns(message("aria-labeledby", "aria-labelledby"), "<p aria-labeledby=\"a\">b</p>")
		warns(message("aria-lable", "aria-label"), "<p aria-lable={name}>b</p>")
		warns(message("aria-foo", null), "<p aria-foo>b</p>")
		assertEquals(listOf("1:9: warning: `aria-hiden` isn't an ARIA attribute, so screen readers ignore it, write `aria-hidden`"), warnings("<svg><g aria-hiden=\"true\"></g></svg>"))
		silent("<p aria-describedby=\"a\" aria-description=\"b\" Aria-Live=\"polite\">c</p>", "<p data-aria-foo>b</p>")
	}

	@Test
	fun anUnknownRoleWarns() {
		warns("1:6: warning: `role=\"buton\"` isn't a WAI-ARIA role, so screen readers ignore it, write one such as `button` or remove it", "<div role=\"buton\">a</div>")
		silent(
			"<div role=\"button\">a</div>",
			"<div role=\"switch checkbox\">a</div>",
			"<div role=\"newrole group\">a</div>",
			"<div role=\"doc-chapter\">a</div>",
			"<div role=\"graphics-symbol\">a</div>",
			"<div role=\"\">a</div>",
			"<div role={kind}>a</div>",
			"<div role=\"{kind}-x\">a</div>",
			"<Card role=\"buton\" />",
		)
	}

	@Test
	fun aHiddenElementTheKeyboardReachesWarns() {
		val message = "warning: `aria-hidden=\"true\"` hides this from screen readers while the keyboard still reaches it, so focus lands on nothing, " +
			"remove `aria-hidden` or write `tabindex=\"-1\"`"
		for (markup in listOf(
			"<button aria-hidden=\"true\">a</button>", "<a href=\"/\" aria-hidden=\"true\">a</a>", "<div tabindex=\"0\" aria-hidden=\"true\">a</div>",
			"<input aria-hidden=\"true\">", "<select aria-hidden=\"true\"></select>", "<textarea aria-hidden=\"true\"></textarea>",
		)) {
			assertEquals(listOf("1:${markup.indexOf("aria") + 1}: $message"), warnings(markup), markup)
		}
		silent(
			"<div aria-hidden=\"true\">a</div>",
			"<a aria-hidden=\"true\">a</a>",
			"<button aria-hidden=\"true\" tabindex=\"-1\">a</button>",
			"<button aria-hidden=\"true\" tabindex={order}>a</button>",
			"<button aria-hidden={closed}>a</button>",
			"<button aria-hidden=\"false\">a</button>",
			"<button aria-hidden=\"true\" disabled>a</button>",
			"<button aria-hidden=\"true\" {*attributes}>a</button>",
			"<input type=\"hidden\" aria-hidden=\"true\">",
		)
	}

	@Test
	fun anEmptyHeadingWarns() {
		warns("1:1: warning: `<h2>` has nothing to read, so screen readers announce an empty heading, write text in it or remove it", "<h2></h2>", "<h2> <span></span> </h2>")
		silent(
			"<h2>{title}</h2>",
			"<script kotlin>\nprop val children: @Markup () -> Unit\n</script>\n<h2>@children()</h2>",
			"<h2 aria-label=\"Title\"></h2>",
			"<h2><img src=\"a.png\" alt=\"Title\"></h2>",
			"<h2 {*attributes}></h2>",
			"<h2 @ref={title}></h2>",
			"<h2 aria-hidden=\"true\"></h2>",
		)
	}

	@Test
	fun svgTemplateAndRawContentOnlyGetTheChecksOfAria() {
		silent(
			"<svg><a onclick { open() }></a></svg>",
			"<template><button></button></template>",
			"<button @raw></button>",
			"<div @raw onclick { open() }>a</div>",
		)
	}
}

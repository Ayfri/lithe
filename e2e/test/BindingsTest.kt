package io.github.ayfri.lithe.e2e

import kotlin.test.Test
import kotlin.test.assertEquals

class BindingsTest : ExampleTest("examples/features/bindings") {
	private fun Page.controls() = string(
		"['#name', '#bio', '#plain'].map(s => document.querySelector(s).value).concat(['#accept', '#mirror'].map(s => document.querySelector(s).checked)).join('|')",
	)

	@Test
	fun boundControlsAndStateStayInSync() = page {
		assertEquals("Ada|First line|start|true|true", controls())
		/** The range is bound after `min`, `max` and `step`, so its value is not clamped to the defaults. */
		assertEquals("30", string("document.querySelector('#volume').value"))

		type("#name", "Linus")
		/** The handler of the input runs after the binding, so it reads the typed name. */
		assertEquals("Linus", text("#typed"))
		type("#bio", "Second\nline")
		click("#accept")
		assertEquals("Linus | Second\nline | false | 30", text("#summary"))
		assertEquals("false", string("String(document.querySelector('#mirror').checked)"))

		/** Controls the user touched still follow the state: their properties are written, not only their attributes. */
		type("#plain", "typed")
		click("#mirror")
		click("#reset")
		/** `accepted` did not change, so the user's click on the mirror stays, until the state changes again. */
		assertEquals("Grace|Second\nline|reset|false|true", controls())
		click("#accept")
		click("#accept")
		assertEquals("Grace|Second\nline|reset|false|false", controls())

		/** Picking an option, like a user does, makes its `selected` attribute stop counting. */
		eval("(() => { const select = document.querySelector('#size'); select.value = 'm'; select.value = 'l' })()")
		click("#medium")
		assertEquals("m", string("document.querySelector('#size').value"))

		click("#star")
		assertEquals("Rating 3", text("#rating"))
		assertEquals("3 stars", text("#star"))
		click("#max")
		assertEquals("5 stars", text("#star"))
	}

	private fun Page.groups() = text("#groups")

	@Test
	fun groupsSelectsNumbersAndDetailsFollowTheirState() = page {
		/** The server wrote the first option of a select, the browser picks the one of the state once the page is up. */
		assertEquals("pro | a | lyon | lyon | 12.5 | false", groups())
		assertEquals("lyon|lyon", string("[document.querySelector('#city').value, [...document.querySelector('#cities').selectedOptions].map(o => o.value).join()].join('|')"))
		assertEquals("true|false", string("[document.querySelector('#plan-pro').checked, document.querySelector('#plan-free').checked].join('|')"))
		assertEquals("12.5", string("document.querySelector('#price').value"))

		click("#plan-team")
		click("#tag-b")
		click("#tag-c")
		click("#tag-a")
		assertEquals("team | b,c | lyon | lyon | 12.5 | false", groups())
		/** The radio that lost the group follows the state. */
		assertEquals("false", string("String(document.querySelector('#plan-pro').checked)"))

		eval("(() => { const s = document.querySelector('#city'); s.value = 'nice'; s.dispatchEvent(new Event('change', {bubbles: true})) })()")
		eval(
			"(() => { const s = document.querySelector('#cities'); for (const o of s.options) o.selected = o.value !== 'lyon'; " +
				"s.dispatchEvent(new Event('change', {bubbles: true})) })()",
		)
		frame()
		assertEquals("team | b,c | nice | paris,nice | 12.5 | false", groups())

		type("#price", "20")
		click("#box summary")
		/** A `Double` is a JavaScript number, which prints without its `.0`. */
		assertEquals("team | b,c | nice | paris,nice | 20 | true", groups())
		assertEquals("20", string("document.querySelector('#price').value"))
	}

	/** Loads the page again and runs [script] once it is parsed, before the client runs. */
	private fun Page.beforeHydration(script: String) {
		beforeEveryLoad("document.addEventListener('readystatechange', () => { if (document.readyState === 'interactive') { $script } })")
		navigate(string("location.href")!!)
	}

	/** A radio checked before the client runs is the pick, also when it comes before the one the server checked, which loses it. */
	@Test
	fun aRadioCheckedBeforeHydrationKeepsThePick() = page {
		beforeHydration("document.querySelector('#plan-free').click()")
		assertEquals("free", groups()?.substringBefore(" |"))
		assertEquals("true|false", string("[document.querySelector('#plan-free').checked, document.querySelector('#plan-pro').checked].join('|')"))
	}

	/** The radio the server checked is bound before this one, and must not take the pick back. */
	@Test
	fun aRadioAfterTheCheckedOnePickedBeforeHydrationKeepsThePick() = page {
		beforeHydration("document.querySelector('#plan-team').click()")
		assertEquals("team", groups()?.substringBefore(" |"))
		assertEquals("true|false", string("[document.querySelector('#plan-team').checked, document.querySelector('#plan-pro').checked].join('|')"))
	}

	@Test
	fun aGroupFollowsTheValueOfItsControl() = page {
		fun checked() = string("['#own-check', '#own-radio'].map(s => document.querySelector(s).checked).join('|')")
		assertEquals("false|false", checked())
		click("#swap")
		assertEquals("true|true", checked())
	}

	@Test
	fun aSelectNobodyPickedKeepsItsState() = page {
		assertEquals("|none", text("#unpicked"))
	}

	@Test
	fun anOptionPickedBeforeHydrationIsThePick() = page {
		beforeHydration("document.querySelector('#fit').value = 'M'; document.querySelector('#seat').value = 'Window'")
		assertEquals("M|Window", text("#unpicked"))
	}

	@Test
	fun aRangeTheBrowserCreatesHasItsBoundsBeforeItsValue() = page {
		click("#more")
		fun values() = string("['#late-scrub', '#late-step', '#late-spread'].map(s => document.querySelector(s).value).join('|')")
		assertEquals("150|0.5|150", values())
		click("#longer")
		assertEquals("250|0.8|150", values())
	}

	@Test
	fun aRangeOrColorInputTheBrowserCreatesShowsTheState() = page {
		click("#more")
		assertEquals("30|#336699", string("['#late-volume', '#tint'].map(s => document.querySelector(s).value).join('|')"))
		assertEquals("Ada | First line | true | 30", text("#summary"))
	}
}

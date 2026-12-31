package io.github.ayfri.lithe.e2e

import kotlin.test.Test
import kotlin.test.assertEquals

/** The events of a pick in the `<select>` called `s`, as the browser fires them. */
private const val PICKED = "s.dispatchEvent(new Event('input', {bubbles: true})); s.dispatchEvent(new Event('change', {bubbles: true}))"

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

		eval("(() => { const s = document.querySelector('#city'); s.value = 'nice'; $PICKED })()")
		eval("(() => { const s = document.querySelector('#cities'); for (const o of s.options) o.selected = o.value !== 'lyon'; $PICKED })()")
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
	fun anEffectSeesTheRadiosOfTheState() = page {
		fun seen() = string("document.body.dataset.radios")
		assertEquals("pro:pro", seen())
		click("#to-free")
		assertEquals("free:free", seen())
		/** Radios the browser creates are checked before the effect of the same pass too. */
		click("#more")
		assertEquals("free:free left:left", seen())
	}

	@Test
	fun aGroupFollowsTheValueOfItsControl() = page {
		fun checked() = string("['#own-check', '#own-radio'].map(s => document.querySelector(s).checked).join('|')")
		assertEquals("false|false", checked())
		click("#swap")
		assertEquals("true|true", checked())
	}

	@Test
	fun aResetGivesTheBoundStateWhatItsControlsShowAgain() = page {
		val initial = "Hello | true | red | round | Dog | 2"
		assertEquals(initial, text("#order"))
		type("#note", "Bye")
		for (control in listOf("#agreed", "#blue", "#square")) click(control)
		eval("(() => { const s = document.querySelector('#pet'); s.value = 'Cat'; $PICKED })()")
		type("#amount", "7")
		val changed = "Bye | false | red,blue | square | Cat | 7"
		assertEquals(changed, text("#order"))

		/** A cancelled reset resets nothing. */
		click("#lock")
		click("#clear")
		assertEquals(changed, text("#order"))
		click("#lock")
		click("#clear")
		assertEquals(initial, text("#order"))
	}

	/** With a real click, the page follows what the handler wrote before the browser resets the controls to their defaults. */
	@Test
	fun aStateTheHandlerOfTheResetWritesIsNotReadOverFromItsControl() = page {
		mouseClick("#restore")
		assertEquals("saved | true | two | b | Dog | 5", text("#kept"))
		assertEquals(
			"saved|true|false|true|false|true|Dog|5",
			string(
				"(() => { const q = s => document.querySelector(s); return [q('#kept-text').value, q('#kept-box').checked, q('#kept-one').checked, " +
					"q('#kept-two').checked, q('#kept-a').checked, q('#kept-b').checked, q('#kept-select').value, q('#kept-number').value].join('|') })()",
			),
		)
	}

	@Test
	fun aResetOfAFormTheBrowserCreatedEmptiesItsState() = page {
		click("#more")
		type("#late-note", "typed")
		click("#late-right")
		assertEquals("typed|right", text("#late-state"))
		click("#late-clear")
		assertEquals("|right", text("#late-state"))
		assertEquals("true", string("String(document.querySelector('#late-right').checked)"))
	}

	@Test
	fun aChangeThatKeepsTheValueOfAControlLeavesWhatTheUserDidThere() = page {
		type("#own-name", "typed")
		type("#own-spread", "typed")
		click("#own-box")
		click("#revise")
		assertEquals("1", string("document.querySelector('#own-spread').dataset.revision"))
		assertEquals("typed|typed|false", string("['#own-name', '#own-spread'].map(s => document.querySelector(s).value).join('|') + '|' + document.querySelector('#own-box').checked"))
	}

	@Test
	fun aNameASpreadDropsTakesItsPropertyWithIt() = page {
		fun shown() = string(
			"(() => { const [t, b] = ['#gone-text', '#gone-box'].map(s => document.querySelector(s)); " +
				"return [t.value, b.checked, b.value, b.hasAttribute('value')].join('|') })()"
		)
		assertEquals("draft|true|yes|true", shown())
		type("#gone-text", "typed")
		click("#drop")
		assertEquals("|false|on|false", shown())
	}

	@Test
	fun aVideoIsMutedWhileItsAttributeSaysSo() = page {
		click("#more")
		fun muted() = string("['#clip', '#late-clip'].map(s => document.querySelector(s).muted).join('|')")
		assertEquals("true|true", muted())
		click("#sound")
		assertEquals("false|false", muted())
	}

	@Test
	fun aReferenceTwoElementsShareKeepsTheOneInThePage() = page {
		fun held(): String? {
			click("#hold")
			return text("#holder")
		}
		assertEquals("wide-field", held())
		click("#widen")
		assertEquals("narrow-field", held())
		/** The element that comes is built before the one that leaves is disposed. */
		click("#widen")
		assertEquals("wide-field", held())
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
	fun aRangeGetsItsValueAgainWithNewBounds() = page {
		fun values() = string("['#short-spread', '#short-scrub', '#bound-scrub'].map(s => document.querySelector(s).value).join('|')")
		assertEquals("100|100|30", values())
		/** What a user drags on a bound range is in its state, which new bounds leave alone. */
		eval("(() => { const range = document.querySelector('#bound-scrub'); range.value = '80'; range.dispatchEvent(new Event('input')) })()")
		click("#extend")
		assertEquals("150|150|80", values())
	}

	@Test
	fun aRangeOrColorInputTheBrowserCreatesShowsTheState() = page {
		click("#more")
		assertEquals("30|#336699", string("['#late-volume', '#tint'].map(s => document.querySelector(s).value).join('|')"))
		assertEquals("Ada | First line | true | 30", text("#summary"))
	}

	@Test
	fun aBoundSelectShowsItsStateWhenItsOptionsChange() = page {
		fun shown() = string(
			"['#country', '#visited'].map(s => [...document.querySelector(s).selectedOptions].map(option => option.value).join(',')).join('|')",
		)
		/** No option holds the state, which keeps its value until one does. */
		click("#some-countries")
		assertEquals("|", shown())
		assertEquals("ca|ca", text("#country-state"))
		click("#all-countries")
		assertEquals("ca|ca", shown())
		/** An option without a key changes its text where it is. */
		click("#turn-countries")
		assertEquals("ca|ca", shown())
		/** What the user picked is in the state, which the next options show. */
		eval("(() => { const s = document.querySelector('#country'); s.value = 'be'; $PICKED })()")
		click("#all-countries")
		assertEquals("be|ca", shown())
		assertEquals("be|ca", text("#country-state"))
	}

	/** Real picks, whose `input` and `change` leave the microtask of the handler between them. */
	@Test
	fun aPickSurvivesAHandlerThatChangesTheOptions() = page {
		eval("document.querySelector('#step').focus()")
		press("ArrowDown", 40, "")
		assertEquals("b|", text("#stepped"))
		assertEquals("b", string("document.querySelector('#step').value"))
		mouseClick("#walked option[value=b]")
		assertEquals("b|b", text("#stepped"))
	}

	@Test
	fun aSpreadValueIsNotLostToAnotherRunOfTheSpread() = page {
		click("#rewrite")
		assertEquals("three|5", string("(() => { const t = document.querySelector('#draft'); return t.value + '|' + t.dataset.length })()"))
		click("#more")
		assertEquals("b", string("document.querySelector('#mounted').value"))
	}

	@Test
	fun aNullValueInASpreadLeavesWhatTheServerWrote() = page {
		assertEquals("Server default|b", string("['#kept-default', '#kept-pick'].map(s => document.querySelector(s).value).join('|')"))
	}

	/** A server page may hold another text than the client renders: what it doesn't claim goes, or a reset of the form would bring it back. */
	@Test
	fun aTextareaKeepsNoServerTextItsContentDoesNotClaim() = page {
		beforeHydration("document.querySelector('#bio').textContent = 'First line, longer'")
		assertEquals("First line", string("document.querySelector('#bio').textContent"))
	}

	@Test
	fun aSpreadGivesATextareaItsTextAndASelectItsPick() = page {
		fun values(vararg ids: String) = ids.joinToString("|") { string("document.querySelector('$it').value").orEmpty() }
		assertEquals("Draft 100|lyon", values("#spread-bio", "#spread-city"))
		click("#extend")
		assertEquals("Draft 200|lyon", values("#spread-bio", "#spread-city"))
		click("#more")
		assertEquals("late|nice", values("#late-spread-bio", "#late-spread-city"))
	}

	@Test
	fun textBeingComposedIsNotWrittenOver() = page {
		fun shown() = string("document.querySelector('#caps').value")
		eval("document.querySelector('#caps').focus()")
		for (text in listOf("n", "ni", "nih", "niho")) compose(text)
		assertEquals("NIHO", text("#caps-state"))
		assertEquals("niho", shown())
		insert("nihon")
		assertEquals("NIHON", text("#caps-state"))
		assertEquals("NIHON", shown())
		/** A browser may send the `input` of the picked text after `compositionend`. */
		eval(
			"(() => { const input = document.querySelector('#caps'); input.dispatchEvent(new CompositionEvent('compositionstart')); input.value = 'osaka'; " +
				"input.dispatchEvent(new CompositionEvent('compositionend')); input.dispatchEvent(new InputEvent('input')) })()",
		)
		frame()
		assertEquals("OSAKA", text("#caps-state"))
		assertEquals("OSAKA", shown())
	}
}

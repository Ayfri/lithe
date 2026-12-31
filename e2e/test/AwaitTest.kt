package io.github.ayfri.lithe.e2e

import kotlin.test.Test
import kotlin.test.assertEquals

class AwaitTest : ExampleTest("examples/features/await") {
	private fun Page.texts(selector: String) = string("[...document.querySelectorAll('$selector')].map(node => node.textContent).join('|')")

	/** Resolves the oldest load of [id] with [name], or fails it when there is none. */
	private fun Page.answer(id: Int, name: String?) {
		eval("answer($id, ${name?.let(::quote)})")
		frame()
	}

	private fun Page.loads() = string("(() => { const loads = document.body.dataset.loads ?? ''; document.body.dataset.loads = ''; return loads })()")

	private fun Page.author() = string("[...document.querySelectorAll('meta[name=author]')].map(meta => meta.content).join('|')")

	@Test
	fun theServerContentStaysUntilTheBrowserHasTheValue() = page {
		assertEquals("1;11;30;40;50;60;61;", loads())
		assertEquals("built 1: 0|after", texts("#reloading > *"))
		assertEquals("kept built 11", texts("#keeping p"))
		assertEquals("built 30", texts("tbody td"))
		assertEquals("built 1", author())
		click(".like")
		assertEquals("built 1: 0", text(".like"))

		answer(1, "ada")
		answer(11, "grace")
		answer(30, "linus")
		assertEquals("ada: 0|after", texts("#reloading > *"))
		assertEquals("kept grace", texts("#keeping p"))
		assertEquals("linus", texts("tbody td"))
		assertEquals("ada", author())
		click(".like")
		assertEquals("ada: 1", text(".like"))
	}

	@Test
	fun aChangeLoadsAgainAndIgnoresTheResultsThatArriveLate() = page {
		answer(1, "ada")
		answer(11, "grace")
		loads()
		click("#next")
		assertEquals("2;12;", loads())
		assertEquals("loading 2|after", texts("#reloading > *"))
		assertEquals("kept grace", texts("#keeping p"))

		click("#next")
		answer(3, "last")
		answer(2, "late")
		assertEquals("last: 0|after", texts("#reloading > *"))
		answer(13, null)
		answer(12, "late")
		assertEquals("failed: no user 13", texts("#keeping p"))

		click("#next")
		assertEquals("loading 4|after", texts("#reloading > *"))
		answer(4, null)
		assertEquals("failed: no user 4|after", texts("#reloading > *"))
	}

	@Test
	fun contentTheBrowserCreatesShowsThePendingBlock() = page {
		click("#show")
		assertEquals("waiting", texts("#later p"))
		answer(20, "ada")
		assertEquals("ada", texts("#later p"))
		click("#show")
		assertEquals("", texts("#later p"))
		click("#show")
		click("#show")
		/** The block is gone, so its result has nowhere to go. */
		answer(20, "gone")
		assertEquals("", texts("#later p"))

		/** Without `@catch`, what shows stays and the error is reported. */
		click("#show")
		answer(20, null)
		assertEquals("waiting", texts("#later p"))
		assertEquals("1", string("String(__errors.filter(error => error.includes('no user 20')).length)"))
		eval("__errors.length = 0")
	}

	@Test
	fun anInnerAwaitLoadsOnceTheOuterOneHasItsValue() = page {
		assertEquals("built 40|built 41|end", texts("#nested p"))
		loads()
		answer(40, "outer")
		assertEquals("41;", loads())
		assertEquals("outer|end", texts("#nested p"))
		answer(41, "inner")
		assertEquals("outer|inner|end", texts("#nested p"))
	}

	@Test
	fun anExpressionWithoutAValueAndAnUnreadErrorWork() = page {
		assertEquals("saved", text("#saved p"))
		answer(50, null)
		assertEquals("not saved", text("#saved p"))
	}

	/** A boundary around an `@await` keeps the server nodes of both, and one inside its content works once the value replaced them. */
	@Test
	fun boundariesAndAwaitNest() = page {
		assertEquals("built 60|behind|built 61|end", texts("#guarded p"))
		answer(60, "ada")
		answer(61, "bad")
		assertEquals("ada|behind|bad name|end", texts("#guarded p"))
	}

	@Test
	fun replacingTheServerContentBeforeItAnswersWorks() = page {
		click("#next")
		assertEquals("loading 2|after", texts("#reloading > *"))
		assertEquals("kept built 11", texts("#keeping p"))
		answer(1, "late")
		answer(2, "ada")
		answer(12, "grace")
		assertEquals("ada: 0|after", texts("#reloading > *"))
		assertEquals("kept grace", texts("#keeping p"))
	}
}

package io.github.ayfri.lithe.e2e

import kotlin.test.Test
import kotlin.test.assertEquals

class KeptTest : ExampleTest("examples/features/kept") {
	private fun Page.query() = string("decodeURIComponent(location.search + location.hash)")

	/** The pages share their browser, so the first load shows what the test before kept, which then goes. */
	private fun clean(test: Page.() -> Unit) = page(hydratedText = null) {
		eval("localStorage.clear(); sessionStorage.clear(); for (const entry of document.cookie.split('; ')) document.cookie = entry.split('=')[0] + '=; path=/; max-age=0'")
		loads { eval("location.reload()") }
		test()
	}

	@Test
	fun theUrlKeepsWhatDiffersFromTheDefaults() = clean {
		assertEquals(" 1 Newest 0", text("#query"))
		eval("history.replaceState(null, '', '?other=x#here')")
		click("#next")
		click("#order")
		click("#tags")
		assertEquals("?other=x&page=2&order=Oldest&tags=a&b#here", query())
		type("#search", "é")
		assertEquals("é 2 Oldest 1", text("#query"))
		loads { eval("location.reload()") }
		assertEquals("é 2 Oldest 1", text("#query"))
		assertEquals("é", string("document.querySelector('#search').value"))
		click("#first")
		assertEquals("?other=x&order=Oldest&tags=a&b&q=é#here", query())

		/** A text that is no number counts as none, and stays in the URL. */
		loads { eval("location.href = '?page=two'") }
		assertEquals(" 1 Newest 0", text("#query"))
		assertEquals("?page=two", query())
	}

	@Test
	fun theUrlIsFollowedAndKeepsTheStateOfItsEntry() = clean {
		eval("navigation.updateCurrentEntry({ state: 7 })")
		click("#next")
		assertEquals("7", string("String(navigation.currentEntry.getState())"))
		eval("history.pushState(null, '', '?page=9')")
		frame()
		assertEquals(" 9 Newest 0", text("#query"))
		eval("history.back()")
		eval("new Promise(done => setTimeout(() => done(true), 100))")
		assertEquals(" 2 Newest 0", text("#query"))
	}

	@Test
	fun theBrowserKeepsValuesThatEveryComponentFollows() = clean {
		click("#one")
		assertEquals("Theme: light Theme: light", string("document.querySelector('#one').textContent + ' ' + document.querySelector('#two').textContent"))
		click("#ratio")
		click("#compact")
		click("#name")
		assertEquals("light 0.75", string("localStorage.getItem('theme') + ' ' + sessionStorage.getItem('ratio')"))
		loads { eval("location.reload()") }
		assertEquals(listOf("Theme: light", "0.75", "true", "Zoé; 100%"), listOf("#two", "#ratio", "#compact", "#name").map(::text))

		/** What another tab does, whose events an `<iframe>` of the site gives too. */
		val other = "document.body.appendChild(Object.assign(document.createElement('iframe'), { src: '/app.mjs' })).contentWindow"
		eval("window.__other = $other; new Promise(done => setTimeout(() => done(true), 300))")
		eval("__other.localStorage.setItem('theme', 'blue'); new Promise(done => setTimeout(() => done(true), 100))")
		assertEquals("Theme: blue", text("#one"))
		eval("__other.localStorage.clear(); new Promise(done => setTimeout(() => done(true), 100))")
		assertEquals("Theme: dark", text("#one"))
	}

	@Test
	fun aBrowserThatRefusesToKeepAnythingLeavesThePageWorking() = clean {
		beforeEveryLoad(
			"""for (const name of ['localStorage', 'sessionStorage']) Object.defineProperty(window, name, { get() { throw new DOMException('no', 'SecurityError') } });
			Object.defineProperty(Document.prototype, 'cookie', { get: () => '', set() {} })""",
		)
		loads { eval("location.reload()") }
		click("#one")
		click("#ratio")
		click("#compact")
		assertEquals(listOf("Theme: light", "0.75", "true"), listOf("#one", "#ratio", "#compact").map(::text))
	}

	@Test
	fun fullStorageKeepsTheValueOfThePage() = clean {
		eval("Storage.prototype.setItem = () => { throw new DOMException('full', 'QuotaExceededError') }")
		click("#one")
		assertEquals("Theme: light", text("#one"))
		/** The other component reads what is kept, which didn't change. */
		assertEquals("Theme: dark", text("#two"))
	}
}

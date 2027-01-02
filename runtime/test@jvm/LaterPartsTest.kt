package io.github.ayfri.lithe

import kotlin.concurrent.thread
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LaterPartsTest {
	private val failures = ArrayList<Throwable>()

	/** A value a test gives when it wants to. */
	private class Value<T> {
		private lateinit var waiting: Continuation<T>
		val load: suspend () -> T = { suspendCoroutine { waiting = it } }
		fun give(value: T) = waiting.resume(value)
		fun fail(error: Throwable) = waiting.resumeWithException(error)
	}

	private fun page(islands: Map<String, (IslandProps) -> Unit> = emptyMap(), content: context(Ui) ServerPage.() -> Unit) =
		renderPage(islands, onLaterFailure = failures::add, content = content)

	/** A part without the script that places it. */
	private fun Iterator<String>.content() = next().also { assertContains(it, "</template><script>(s=>{") }.substringBefore("</template><script>") + "</template>"

	@Test
	fun theContentsComeInTheOrderOfTheirValues() {
		val slow = Value<String>()
		val quick = Value<String>()
		val page = page {
			Element("p") { Await(slow.load, pending = { Text("slow?") }) { value -> Text(value) } }
			Element("p") { Await(quick.load, pending = { Text("quick?") }) { value -> Text(value) } }
			Element("p") { Await({ "there" }, pending = { Text("never") }) { value -> Text(value) } }
		}
		assertEquals("<p><!--[1-->slow?<!--]1--></p><p><!--[2-->quick?<!--]2--></p><p><!--[-->there<!--]--></p>", page.body)
		val parts = page.later.iterator()
		quick.give("quick")
		assertEquals("<template lithe-for=\"2\">quick</template>", parts.content())
		thread { slow.give("slow") }
		assertEquals("<template lithe-for=\"1\">slow</template>", parts.content())
		assertTrue(!parts.hasNext() && page.isComplete)
	}

	@Test
	fun aContentMayWaitForMore() {
		val outer = Value<String>()
		val inner = Value<String>()
		val page = page {
			Await(outer.load, pending = { Text("?") }) { value ->
				Text(value)
				Await(inner.load, pending = { Text("more?") }) { more -> Text(more) }
			}
		}
		val parts = page.later.iterator()
		outer.give("a")
		assertEquals("<template lithe-for=\"1\">a<!--[2-->more?<!--]2--></template>", parts.content())
		inner.give("b")
		assertEquals("<template lithe-for=\"2\">b</template>", parts.content())
		assertTrue(!parts.hasNext())
	}

	@Test
	fun aFailureShowsItsCatchOrNothing() {
		val caught = Value<String>()
		val lost = Value<String>()
		val page = page {
			Await(caught.load, pending = { Text("?") }, catch = { failure -> Text { failure().message!! } }) { value -> Text(value) }
			Await(lost.load, pending = { Text("?") }) { value -> Text(value) }
		}
		val parts = page.later.iterator()
		caught.fail(IllegalStateException("caught"))
		assertEquals("<template lithe-for=\"1\">caught</template>", parts.content())
		assertEquals(emptyList(), failures)
		lost.fail(IllegalStateException("lost"))
		assertEquals("<template lithe-for=\"2\"></template>", parts.content())
		assertEquals(listOf<String?>("lost"), failures.map { it.message })
	}

	/** Its value comes from another thread, since the page waits for it. */
	@Test
	fun thePageWaitsWhereAContentCantComeLater() {
		val late: suspend () -> String = {
			suspendCoroutine { continuation ->
				thread {
					Thread.sleep(150)
					continuation.resume("late")
				}
			}
		}
		val page = page {
			Element("svg") { Await(late, pending = { Text("?") }) { value -> Text(value) } }
			Try({ Await(late, pending = { Text("?") }) { value -> Text(value) } }, { _, _ -> })
			Await(late) { value -> Text(value) }
		}
		assertTrue(page.isComplete && "?" !in page.body)
		assertEquals(3, Regex("late").findAll(page.body).count())
	}

	@Test
	fun theHeadOfALateContentIsToldAbout() {
		val late = Value<String>()
		val page = page { Await(late.load, pending = { Text("?") }) { value -> Head { Element("title") { Text(value) } } } }
		val parts = page.later.iterator()
		late.give("Title")
		assertEquals("<template lithe-for=\"1\"></template>", parts.content())
		assertContains(failures.single().message!!, "comes after the one of the page is sent")
	}

	@Test
	fun aLateContentKnowsTheSelectAndTheIslandItIsIn() {
		val late = Value<List<String>>()
		val page = page(mapOf("Choice" to { })) {
			Island("Choice", mapOf()) {
				Element("select", { attr("lithe:value", "b") }) {
					Await(late.load, pending = { Element("option") { Text("?") } }) { values -> for (value in values()) Element("option") { Text(value) } }
				}
			}
		}
		val parts = page.later.iterator()
		late.give(listOf("a", "b"))
		assertEquals("<template lithe-for=\"1\"><option>a</option><option selected>b</option></template>", parts.content())
	}
}

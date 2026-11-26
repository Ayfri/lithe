package io.github.ayfri.lithe.e2e

import kotlin.test.Test
import kotlin.test.assertEquals

class FlowTest : ExampleTest("examples/features/flow") {
	private fun Page.items() = string("[...document.querySelectorAll('#list li[data-item]')].map(item => item.dataset.item).join()")

	/** True when every item still on screen is the node it was at the start, which is what `key` is for. */
	private fun Page.sameNodes() = string(
		"String([...document.querySelectorAll('#list li[data-item]')].every(item => !window.start[item.dataset.item] || window.start[item.dataset.item] === item))",
	)

	/**
	 * Random inserts, removals and reorders of a keyed list whose rows hold several nodes, some in blocks that change size at the same time. After each
	 * step the page lists exactly what the state describes, and a kept row is still the same node. The seed makes a failure repeatable.
	 */
	private fun Page.shuffle(steps: Int) = string(
		"""
		(async () => {
			let seed = 20261126;
			const random = bound => { seed = (seed * 48271) % 2147483647; return seed % bound };
			const input = document.querySelector('#order');
			let level = 0;
			let previous = new Map();
			for (let step = 0; step < $steps; step++) {
				const pool = Array.from({ length: 12 }, (_, index) => index + 1);
				const ids = Array.from({ length: random(pool.length + 1) }, () => pool.splice(random(pool.length), 1)[0]);
				input.value = ids.join(' ');
				input.dispatchEvent(new Event('input'));
				if (random(4) === 0) {
					document.querySelector('#level').click();
					level = (level + 1) % 3;
				}
				await new Promise(done => setTimeout(done));
				const expected = ids.flatMap(id => [
					...(id % 3 === 0 ? [id + ' first'] : []),
					String(id),
					...Array.from({ length: id % (level + 1) }, (_, copy) => id + ' copy ' + copy),
				]).join('|');
				const actual = [...document.querySelectorAll('#ordered li')].map(item => item.textContent).join('|');
				if (actual !== expected) return 'step ' + step + ' ' + ids + ' level ' + level + ': expected ' + expected + ', got ' + actual;
				const rows = new Map([...document.querySelectorAll('#ordered li[data-key]')].map(item => [item.dataset.key, item]));
				for (const [key, node] of rows) if (previous.has(key) && previous.get(key) !== node) return 'step ' + step + ': row ' + key + ' was rebuilt';
				previous = rows;
			}
			return 'ok';
		})()
		""",
	)

	@Test
	fun aKeyedListFollowsRandomReorders() = page { assertEquals("ok", shuffle(400)) }

	@Test
	fun branchesSwitchAndKeyedListsMoveTheirNodes() = page {
		val paragraph = "document.querySelector('p').textContent.replace(/\\s+/g, ' ')"
		assertEquals("before zero after", string(paragraph))
		click("#level")
		assertEquals("before one after", string(paragraph))
		click("#level")
		assertEquals("before two 2 after", string(paragraph).orEmpty().replace("two2", "two 2"))
		click("#level")
		assertEquals("before zero after", string(paragraph))

		eval("window.start = Object.fromEntries([...document.querySelectorAll('#list li[data-item]')].map(item => [item.dataset.item, item]))")
		click("#reverse")
		assertEquals("4,3,2,1", items())
		assertEquals("true", sameNodes())
		click("#rotate")
		assertEquals("3,2,1,4", items())
		click("#add")
		assertEquals("5,3,2,1,4", items())
		click("#remove")
		assertEquals("5,2,1,4", items())
		assertEquals("true", sameNodes())
		assertEquals(
			"head|item 5|-|item 2|-|item 1|-|item 4|-|tail",
			string("[...document.querySelector('#list').children].map(item => item.textContent).join('|')"),
		)
		assertEquals("odd5;1;", string("document.querySelector('#odd').textContent"))
		click("#clear")
		assertEquals("headtail", text("#list"))
		assertEquals("oddnone", text("#odd"))
		assertEquals("evennone", text("#even"))
		click("#add")
		assertEquals("6", items())
	}
}

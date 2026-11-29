package io.github.ayfri.lithe.e2e

import kotlin.test.Test
import kotlin.test.assertEquals

class ListsTest : ExampleTest("examples/features/lists") {
	/**
	 * Writes orders into the list, random ones from a fixed seed between the shapes that take a shortcut, and checks after each that every kind of row
	 * shows it, and that a kept row of components is still the same node.
	 */
	private fun Page.reorder(steps: Int) = string(
		"""
		(async () => {
			let seed = 20261126;
			const random = bound => { seed = (seed * 48271) % 2147483647; return seed % bound };
			const shuffled = size => {
				const pool = Array.from({ length: size }, (_, index) => index + 1);
				return Array.from({ length: random(size + 1) }, () => pool.splice(random(pool.length), 1)[0]);
			};
			const input = document.querySelector('#order');
			let previous = new Map();
			let ids = [1, 2, 3, 4, 5];
			const edits = [
				() => [], () => shuffled(30), () => ids.toReversed(), () => [...ids.slice(-1), ...ids.slice(0, -1)], () => [...ids.slice(1), ...ids.slice(0, 1)],
				() => ids.length < 2 ? ids : [ids.at(-1), ...ids.slice(1, -1), ids[0]], () => ids.slice(1), () => ids.slice(0, -1),
				() => ids.filter((_, index) => index !== 2), () => [...ids, 31 + random(5)].filter((id, index, all) => all.indexOf(id) === index),
				() => [41 + random(5), ...ids.filter(id => id < 41)], () => [...ids.slice(0, 2), 51, ...ids.slice(2).filter(id => id !== 51)].filter((id, index, all) => all.indexOf(id) === index),
				() => ids.map(id => id + 100),
			];
			const read = selector => document.querySelector(selector).textContent.replace(/\s/g, '');
			for (let step = 0; step < $steps; step++) {
				ids = edits[random(edits.length)]();
				if (ids.length === 0 && random(2)) ids = shuffled(30);
				input.value = ids.join(' ');
				input.dispatchEvent(new Event('input'));
				await new Promise(done => setTimeout(done));
				const expected = {
					'#texts': ids.map(id => id + ';').join(''),
					'#components': ids.join(''),
					'#blocks': ids.filter(id => id % 2 === 0).join(''),
					'#nothing': '',
					'#nested': ids.flatMap(id => Array.from({ length: id % 3 }, (_, copy) => id + '.' + copy + ';')).join(''),
					'#loaded': ids.map(id => 'item' + id).join(''),
				};
				for (const [selector, text] of Object.entries(expected)) {
					if (read(selector) !== text) return 'step ' + step + ' ' + selector + ' ' + ids + ': expected ' + text + ', got ' + read(selector);
				}
				const rows = new Map([...document.querySelectorAll('#components li')].map(item => [item.dataset.key, item]));
				for (const [key, node] of rows) if (previous.has(key) && previous.get(key) !== node) return 'step ' + step + ': row ' + key + ' was rebuilt';
				previous = rows;
			}
			return 'ok';
		})()
		""",
	)

	/** The five `@await` rows replace what the server wrote, between two comments, once hydration is done. */
	private fun loadedPage(test: Page.() -> Unit) = page(
		hydrationChanges = List(5) { "added <li>" } + List(5) { "removed <li>" } + List(10) { "removed #comment" },
		replacedNodes = List(5) { listOf("#comment", "<li>", "#text", "#comment") }.flatten(),
		test = test,
	)

	@Test
	fun rowsOfEveryShapeFollowReorders() = loadedPage { assertEquals("ok", reorder(600)) }

	/** Chrome has `moveBefore`, which keeps the focus of a node it moves. */
	@Test
	fun aRowThatMovesKeepsItsFocus() = loadedPage {
		eval("(() => { const row = document.querySelector('#components li'); row.tabIndex = 0; row.focus() })()")
		for (order in listOf("2 3 4 5 1", "1 5 4 3 2", "5 4 1 3 2")) {
			eval("(() => { const input = document.querySelector('#order'); input.value = '$order'; input.dispatchEvent(new Event('input')) })()")
			assertEquals("1 $order", string("document.activeElement.dataset.key + ' ' + [...document.querySelectorAll('#components li')].map(row => row.dataset.key).join(' ')"))
		}
	}

	/** Without `moveBefore`, as in Safari, rows move with `insertBefore`. */
	@Test
	fun rowsFollowReordersWithoutMoveBefore() = loadedPage {
		beforeEveryLoad("delete Element.prototype.moveBefore")
		navigate(string("location.href")!!)
		assertEquals("false", string("String('moveBefore' in Element.prototype)"))
		assertEquals("ok", reorder(200))
	}

	@Test
	fun aDuplicateKeyIsReportedAndLeavesTheListAsItWas() = loadedPage {
		type("#order", "3 1 2")
		assertEquals("3;1;2;", text("#texts"))
		for (duplicated in listOf("3 1 2 1", "3 3 1 2", "7 7", "3 1 2 3")) {
			type("#order", duplicated)
			assertEquals("3;1;2;", text("#texts"), duplicated)
			assertEquals("true", string("String(__errors.length > 0 && __errors.every(error => error.includes('same key')))"), duplicated)
			eval("__errors.length = 0")
		}
		type("#order", "2 4 3")
		assertEquals("2;4;3;", text("#texts"))
		assertEquals("243", string("document.querySelector('#components').textContent.replace(/\\s/g, '')"))
	}

	/** A new row that fails is left out, and the list keeps the other rows where they are, so the next change works on what the page holds. */
	@Test
	fun aNewRowThatFailsLeavesTheOthersInPlace() = loadedPage {
		val components = "document.querySelector('#components').textContent.replace(/\\s/g, '')"
		type("#order", "1 -1 2 3")
		assertEquals("123", string(components))
		assertEquals("1;-1;2;3;", text("#texts"))
		assertEquals("true", string("String(__errors.length > 0 && __errors.every(error => error.includes('be built')))"))
		eval("__errors.length = 0")
		type("#order", "3 1 2 4")
		assertEquals("3124", string(components))
		type("#order", "4 3")
		assertEquals("43", string(components))
	}

	/** The list keeps its place in the element being built, what follows it is built, and its rows come there once the keys are right. */
	@Test
	fun aListWhoseFirstRowsFailKeepsItsPlace() = loadedPage {
		val end = "[...document.querySelector('#app').children].slice(-3).map(node => node.id + ':' + node.children.length).join(' ')"
		type("#order", "7 7")
		eval("__errors.length = 0")
		click("#late")
		assertEquals("late:0 late-rows:0 after:0", string(end))
		assertEquals("true", string("String(__errors.length > 0 && __errors.every(error => error.includes('same key')))"))
		eval("__errors.length = 0")
		type("#order", "2 4 3")
		assertEquals("late:0 late-rows:3 after:0", string(end))
		assertEquals("243", text("#late-rows"))
		type("#order", "4 3")
		assertEquals("43", text("#late-rows"))
		click("#late")
		assertEquals("loaded late", string("[...document.querySelector('#app').children].slice(-2).map(node => node.id).join(' ')"))
	}
}

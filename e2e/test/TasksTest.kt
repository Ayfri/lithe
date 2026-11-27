package io.github.ayfri.lithe.e2e

import kotlin.test.Test
import kotlin.test.assertEquals

/** The task app, a complete one, which the browser fills from its storage. */
class TasksTest : ExampleTest("examples/tasks", styled = true) {
	private fun Page.titles() = string("[...document.querySelectorAll('#tasks .title')].map(title => title.textContent).join('|')")

	private fun Page.run(script: String) {
		eval("(() => { $script })()")
		frame()
	}

	/** The row of the task called [title]. */
	private fun row(title: String) = "[...document.querySelectorAll('#tasks .task')].find(row => row.querySelector('.title').textContent === ${quote(title)})"

	/** Clicks the element matching [selector] that holds [text] only, or starts with it. */
	private fun Page.pick(selector: String, text: String) =
		run("[...document.querySelectorAll(${quote(selector)})].find(element => element.firstElementChild?.textContent === ${quote(text)} || element.textContent.trim() === ${quote(text)}).click()")

	private fun Page.choose(selector: String, value: String) = run(
		"const element = document.querySelector(${quote(selector)}); element.value = ${quote(value)};" +
			"element.dispatchEvent(new Event('input', { bubbles: true })); element.dispatchEvent(new Event('change', { bubbles: true }))",
	)

	private fun Page.key(key: String, target: String = "document.body", ctrl: Boolean = false, alt: Boolean = false) =
		run("$target.dispatchEvent(new KeyboardEvent('keydown', { key: ${quote(key)}, ctrlKey: $ctrl, altKey: $alt, bubbles: true, cancelable: true }))")

	private fun Page.summary() = string("document.querySelector('.summary').textContent.trim()")

	private fun Page.focused() = string("document.activeElement.id")

	private fun Page.stored() = string("localStorage.getItem('tasks.board')").orEmpty()

	/** The server renders no task: what the list holds comes from the browser, which replaces the loading text. */
	@Test
	fun managesTasksAndKeepsThem() = page(hydrationChanges = null, hydratedText = null, replacedNodes = listOf("#text")) {
		assertEquals("Send the invoice to the printer|Water the plants", titles())
		assertEquals("2 open, 0 done", summary())
		assertEquals("(5) Tasks", string("document.title"))

		type("#new-task", "Call the bank")
		click("#add")
		assertEquals("Call the bank|Send the invoice to the printer|Water the plants", titles())
		assertEquals("", string("document.querySelector('#new-task').value"))
		assertEquals("new-task", focused())
		assertEquals("(6) Tasks", string("document.title"))

		run("${row("Water the plants")}.querySelector('.check').click()")
		assertEquals("Call the bank|Send the invoice to the printer", titles())
		assertEquals("2 open, 1 done", summary())
		pick(".filters button", "Done")
		assertEquals("Water the plants", titles())
		pick(".filters button", "Open")

		pick(".entry", "Everything")
		choose("#order", "Priority")
		assertEquals("Send the invoice to the printer", titles()?.substringBefore('|'))
		choose("#order", "Due")
		assertEquals("Read the chapter on type inference", titles()?.substringAfterLast('|'))
		choose("#order", "Manual")

		/** The search looks in the titles and the notes. */
		type("#search", "ten slides")
		assertEquals("Prepare the slides for Thursday", titles())
		type("#search", "nothing like it")
		assertEquals("No task matches \"nothing like it\".", text(".empty")?.trim())
		key("Escape")
		assertEquals("", string("document.querySelector('#search').value"))
		run("document.activeElement.blur()")
		key("n")
		assertEquals("new-task", focused())
		run("document.activeElement.blur()")
		key("/")
		assertEquals("search", focused())
		run("document.activeElement.blur()")

		run("${row("Book the train tickets")}.querySelector('.body').click()")
		assertEquals("aside", string("document.activeElement.localName"))
		type("#edit-title", "Book two tickets")
		type("#edit-notes", "Window seats")
		choose("#edit-list", "3")
		choose("#edit-due", string("document.querySelector('#new-due').value || new Date().toLocaleDateString('en-CA')")!!)
		pick(".choices button", "Urgent")
		assertEquals("Urgent Today Home Notes", string("${row("Book two tickets")}.querySelector('.meta').textContent.replace(/\\s+/g, ' ').trim()"))
		key("Escape", "document.activeElement")
		assertEquals(null, text("aside"))

		/** Alt and an arrow move the row in front, which keeps the focus. */
		val before = titles()!!.split('|')
		run("${row(before[1])}.querySelector('.body').focus()")
		key("ArrowUp", "document.activeElement", alt = true)
		assertEquals(listOf(before[1], before[0]), titles()!!.split('|').take(2))
		assertEquals(before[1], string("document.activeElement.querySelector('.title').textContent"))
		run("${row(before[1])}.querySelector('.down').click()")
		assertEquals(before, titles()!!.split('|'))
		run(
			"const data = new DataTransfer(), from = ${row(before[2])}, to = ${row(before[0])};" +
				"from.dispatchEvent(new DragEvent('dragstart', { bubbles: true, dataTransfer: data }));" +
				"to.dispatchEvent(new DragEvent('drop', { bubbles: true, cancelable: true, dataTransfer: data }))",
		)
		assertEquals(listOf(before[2], before[0], before[1]), titles()!!.split('|').take(3))

		val ordered = titles()
		run("${row(before[0])}.querySelector('.remove').click()")
		assertEquals("Deleted \"${before[0]}\"", text(".toast span"))
		click("#undo")
		assertEquals(ordered, titles())
		assertEquals(null, text(".toast"))
		run("${row(before[0])}.querySelector('.remove').click()")
		key("z", ctrl = true)
		assertEquals(ordered, titles())

		/** The newest task comes back next to one added after it left. */
		run("${row("Call the bank")}.querySelector('.body').click()")
		click(".delete")
		assertEquals(null, text("aside"))
		type("#new-task", "Call the plumber")
		click("#add")
		click("#undo")
		assertEquals(true, titles()!!.contains("Call the plumber"))
		assertEquals(true, titles()!!.contains("Call the bank"))

		type("#new-list-name", "Garden")
		run("document.querySelector('#new-list-name').form.requestSubmit()")
		assertEquals("Garden", text("#heading"))
		assertEquals("Garden", string("document.querySelector('#new-list').selectedOptions[0].textContent"))
		type("#new-task", "Prune the roses")
		click("#add")
		assertEquals("Prune the roses", titles())
		click("[aria-label='Delete the list Garden']")
		assertEquals("Inbox", text("#heading"))
		assertEquals(true, titles()!!.startsWith("Prune the roses"))
		click("#undo")
		pick(".entry", "Garden")
		assertEquals("Prune the roses", titles())

		click("#complete")
		assertEquals("0 open, 1 done", summary())
		assertEquals("No task to do. Add one above.", text(".empty")?.trim())
		click("#clear")
		assertEquals("Nothing here yet", summary())
		click("#undo")
		assertEquals("0 open, 1 done", summary())

		choose("#theme", "dark")
		assertEquals("dark", string("document.documentElement.dataset.theme"))

		val url = string("location.href")!!
		val saved = stored()
		navigate(url)
		assertEquals(saved, stored())
		assertEquals("dark", string("document.documentElement.dataset.theme"))
		assertEquals("dark", string("document.querySelector('#theme').value"))
		pick(".entry", "Garden")
		pick(".filters button", "All")
		assertEquals("Prune the roses", titles())

		/** What another tab saves shows here. */
		val other = saved.replace("Prune the roses", "Prune the hedge")
		run("dispatchEvent(new StorageEvent('storage', { key: 'tasks.board', newValue: ${quote(other)} }))")
		assertEquals("Prune the hedge", titles())

		/** A board the app can't read stays next to the new one. */
		run("localStorage.setItem('tasks.board', 'something else')")
		navigate(url)
		assertEquals("Send the invoice to the printer|Water the plants", titles())
		assertEquals("something else", string("localStorage.getItem('tasks.board.unreadable')"))
	}
}

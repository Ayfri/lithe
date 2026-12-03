/**
 * The `todo` page of `examples/todo` with Compose HTML alone: the same elements, ids, texts and behavior, which the behavior checks of `load.ts` verify.
 * Compose HTML renders on the browser only, so it composes the page into an empty `#app` instead of adopting the HTML of a server.
 */
package todo

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.browser.document
import kotlinx.browser.window
import org.jetbrains.compose.web.attributes.ButtonType
import org.jetbrains.compose.web.attributes.disabled
import org.jetbrains.compose.web.attributes.onSubmit
import org.jetbrains.compose.web.attributes.placeholder
import org.jetbrains.compose.web.attributes.type
import org.jetbrains.compose.web.css.px
import org.jetbrains.compose.web.dom.Article
import org.jetbrains.compose.web.dom.Button
import org.jetbrains.compose.web.dom.CheckboxInput
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.Footer
import org.jetbrains.compose.web.dom.Form
import org.jetbrains.compose.web.dom.H1
import org.jetbrains.compose.web.dom.H2
import org.jetbrains.compose.web.dom.Header
import org.jetbrains.compose.web.dom.Label
import org.jetbrains.compose.web.dom.Li
import org.jetbrains.compose.web.dom.Output
import org.jetbrains.compose.web.dom.P
import org.jetbrains.compose.web.dom.Pre
import org.jetbrains.compose.web.dom.Section
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Table
import org.jetbrains.compose.web.dom.TagElement
import org.jetbrains.compose.web.dom.Td
import org.jetbrains.compose.web.dom.Text
import org.jetbrains.compose.web.dom.TextArea
import org.jetbrains.compose.web.dom.TextInput
import org.jetbrains.compose.web.dom.Th
import org.jetbrains.compose.web.dom.Tr
import org.jetbrains.compose.web.dom.Ul
import org.jetbrains.compose.web.renderComposable
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement

data class Todo(val id: Int, val title: String, val done: Boolean = false)

val initialTodos = listOf(Todo(1, "Write the compiler", done = true), Todo(2, "Test it end to end"))

fun List<Todo>.toggle(id: Int) = map { if (it.id == id) it.copy(done = !it.done) else it }

fun main() {
	renderComposable(rootElementId = "app") { App() }
}

@Composable
fun App() {
	var todos by remember { mutableStateOf(initialTodos) }
	var draft by remember { mutableStateOf("") }
	var showDone by remember { mutableStateOf(true) }
	var showTicker by remember { mutableStateOf(false) }
	var step by remember { mutableIntStateOf(2) }
	val input = remember { arrayOfNulls<HTMLInputElement>(1) }
	val visible by remember { derivedStateOf { todos.filter { showDone || !it.done } } }
	val progress by remember { derivedStateOf { if (todos.isEmpty()) 0.0 else todos.count { it.done }.toDouble() / todos.size } }

	fun add() {
		if (draft.isBlank()) return
		val id = (todos.maxOfOrNull { it.id } ?: 0) + 1
		todos = todos + Todo(id, draft.trim())
		draft = ""
		input[0]?.focus()
	}

	val total = todos.size
	DisposableEffect(total) {
		document.title = "$total todos"
		onDispose { document.documentElement!!.setAttribute("data-previous-count", "$total") }
	}

	Header {
		H1 { Text("Todos") }
		P {
			Text("Static intro ")
			/** Compose HTML has no `Strong`. */
			TagElement<HTMLElement>("strong", null) { Text("with markup") }
			Text(" & entities.")
		}
	}

	Card("Tasks") {
		Form(attrs = {
			onSubmit {
				it.preventDefault()
				add()
			}
		}) {
			TextInput(draft) {
				id("draft")
				ref { element ->
					input[0] = element
					onDispose { input[0] = null }
				}
				onInput { draft = it.value }
				attr("aria-label", "New task")
				placeholder("What next?")
				attr("autocomplete", "off")
			}
			Button({
				id("add")
				type(ButtonType.Submit)
				if (draft.isBlank()) disabled()
			}) { Text("Add") }
		}

		P {
			Label {
				CheckboxInput(showDone) {
					id("show-done")
					onInput { showDone = it.value }
				}
				Text(" Show done")
			}
			Button({
				id("reverse")
				type(ButtonType.Button)
				onClick { todos = todos.reversed() }
			}) { Text("Reverse") }
			Button({
				id("complete")
				type(ButtonType.Button)
				onClick { todos = todos.map { it.copy(done = true) } }
			}) { Text("Complete all") }
		}

		Ul({ id("todos") }) {
			for (todo in visible) key(todo.id) {
				TodoItem(todo, toggle = { todos = todos.toggle(todo.id) }, remove = { todos = todos - todo })
			}
		}

		when (visible.size) {
			0 -> P({ id("empty") }) { Text("Nothing to show.") }
			1 -> P({ id("summary") }) { Text("Only one task shown.") }
			else -> P({ id("summary") }) { Text("${visible.size} shown, ${todos.count { !it.done }} left") }
		}
	}

	Div({
		classes("bar")
		attr("aria-hidden", "true")
		style { property("--progress", "${progress * 100}%") }
	}) { Span() }
	P({ id("percent") }) { Text("${progress * 100}% done") }

	Stepper(step, onValue = { step = it })
	P({ id("step") }) { Text("Step is $step") }

	Button({
		id("ticker")
		type(ButtonType.Button)
		attr("aria-pressed", "$showTicker")
		onClick { showTicker = !showTicker }
	}) { Text("Ticker") }
	if (showTicker) Ticker()

	Table {
		Tr {
			Th { Text("Open") }
			Th { Text("Done") }
		}
		Tr {
			Td({ id("open") }) { Text("${todos.count { !it.done }}") }
			Td({ id("done") }) { Text("${todos.count { it.done }}") }
		}
	}

	Pre { Text("val x = { \"@literal\" }") }
	Article({
		ref { element ->
			element.innerHTML = "<em>trusted</em> HTML"
			onDispose {}
		}
	})
	TextArea(draft) {
		id("notes")
		onInput { draft = it.value }
	}
	Footer({
		attr("data-count", "${todos.size}")
		classes("foot")
		style { property("border-top-width", "${todos.size}px") }
	}) { Text("Footer") }
	TagElement<HTMLElement>("script", { attr("type", "application/ld+json") }) {
		Text("{\"@context\": \"https://schema.org\", \"@type\": \"WebSite\"}")
	}

	/** After the composables above, whose `ref` set the input first, like the `mount` block of the Lithe page. */
	DisposableEffect(Unit) {
		document.documentElement!!.setAttribute("data-mounted", "${input[0]?.localName}")
		onDispose {}
	}
}

@Composable
fun Card(title: String, content: @Composable () -> Unit) {
	Section({ classes("card") }) {
		H2 { Text(title) }
		content()
	}
}

@Composable
fun Stepper(value: Int, onValue: (Int) -> Unit, step: Int = 1) {
	var clicks by remember { mutableIntStateOf(0) }
	Div({
		classes("stepper")
		attr("data-clicks", "$clicks")
		style { property("gap", (step * 4).px) }
		ref { element ->
			element.setAttribute("data-ready", element.localName)
			onDispose { element.setAttribute("data-ready", "gone") }
		}
	}) {
		Button({
			classes("less")
			type(ButtonType.Button)
			onClick {
				onValue(value - step)
				clicks++
			}
		}) { Text("-") }
		Output { Text("Value $value") }
		Button({
			classes("more")
			type(ButtonType.Button)
			onClick {
				onValue(value + step)
				clicks++
			}
		}) { Text("+") }
	}
}

@Composable
fun Ticker() {
	var seconds by remember { mutableIntStateOf(0) }
	DisposableEffect(Unit) {
		val interval = window.setInterval({ seconds++ }, 20)
		onDispose {
			window.clearInterval(interval)
			document.documentElement!!.setAttribute("data-ticker", "stopped")
		}
	}
	P({ id("ticks") }) { Text("$seconds ticks") }
}

@Composable
fun TodoItem(todo: Todo, toggle: () -> Unit, remove: () -> Unit) {
	Li({ classes(*listOfNotNull("item", "done".takeIf { todo.done }).toTypedArray()) }) {
		Label {
			CheckboxInput(todo.done) { onChange { toggle() } }
			Span { Text(todo.title) }
		}
		Button({
			type(ButtonType.Button)
			attr("aria-label", "Remove ${todo.title}")
			onClick { remove() }
		}) { Text("x") }
	}
}

package io.github.ayfri.lithe.lsp

import io.github.ayfri.lithe.workspace.LitheModules
import io.github.ayfri.lithe.workspace.loadModules
import io.github.ayfri.lithe.compiler.LitheSource
import io.github.ayfri.lithe.compiler.compile
import io.github.ayfri.lithe.compiler.editor.Component
import io.github.ayfri.lithe.compiler.editor.EditorFile
import io.github.ayfri.lithe.compiler.editor.Project
import io.github.ayfri.lithe.compiler.editor.complete
import io.github.ayfri.lithe.compiler.editor.definition
import io.github.ayfri.lithe.compiler.editor.highlights
import io.github.ayfri.lithe.compiler.editor.hover
import io.github.ayfri.lithe.compiler.editor.index
import io.github.ayfri.lithe.compiler.editor.outline
import io.github.ayfri.lithe.compiler.editor.tokens
import io.github.ayfri.lithe.compiler.Span
import io.github.ayfri.lithe.compiler.editor.RenameRefused
import io.github.ayfri.lithe.compiler.editor.colors
import io.github.ayfri.lithe.compiler.editor.entries
import io.github.ayfri.lithe.compiler.editor.fixes
import io.github.ayfri.lithe.compiler.editor.folds
import io.github.ayfri.lithe.compiler.editor.formatCss
import io.github.ayfri.lithe.compiler.editor.scriptDeclarations
import io.github.ayfri.lithe.compiler.editor.selections
import io.github.ayfri.lithe.compiler.editor.WebDocumentation
import io.github.ayfri.lithe.compiler.editor.hints
import io.github.ayfri.lithe.compiler.editor.prepareRename
import io.github.ayfri.lithe.compiler.editor.signature
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.ByteArrayOutputStream
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.extension
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.io.path.writeText
import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private val BUTTON = """
	<script kotlin>
		import web.html.HTMLButtonElement

		prop val label: String
		*prop val attributes: Attributes<HTMLButtonElement>
	</script>

	<button {*attributes}>{label}</button>
""".trimIndent()

private val APP = """
	<script kotlin>
		import ui.Button
	</script>

	<Button label="Save" data-kind="primary" />
	<p>é 😀</p><img src="a.png">
""".trimIndent()

class LanguageServerTest {
	private val root = Files.createTempDirectory("lithe-lsp")
	private val app = write("app/src/App.lithe", APP)
	private val button = write("app/src/ui/Button.lithe", BUTTON)

	init {
		write("app/module.yaml", "product: js/app\n")
	}

	private fun write(path: String, text: String): Path = root.resolve(path).also {
		it.parent.createDirectories()
		it.writeText(text)
	}

	/** Runs the server on [messages], the handshake around them, and returns what it sends. */
	private fun session(
		vararg messages: JsonObject,
		initialize: JsonObjectBuilder.() -> Unit = {},
		documentation: (Client) -> WebDocumentation = { WebDocumentation.None },
	): List<JsonObject> {
		val sent = listOf(request(0, "initialize", initialize)) + messages + listOf(request(99, "shutdown") {}, notification("exit") {})
		val input = ByteArrayOutputStream()
		val writer = JsonRpc(ByteArray(0).inputStream(), input)
		sent.forEach(writer::write)
		val (code, received) = raw(input.toByteArray(), documentation)
		assertEquals(0, code)
		return received
	}

	/** Runs the server on [input] as it is, and returns the exit code and what it sends. */
	private fun raw(input: ByteArray, documentation: (Client) -> WebDocumentation = { WebDocumentation.None }): Pair<Int, List<JsonObject>> {
		val output = ByteArrayOutputStream()
		val code = LanguageServer(input.inputStream(), output, documentation).serve()
		val reader = JsonRpc(output.toByteArray().inputStream(), ByteArrayOutputStream())
		return code to generateSequence(reader::read).toList()
	}

	/** A message with [body] as its body, whatever it holds. */
	private fun frame(body: String) = "Content-Length: ${body.encodeToByteArray().size}\r\n\r\n$body"

	private fun JsonObject.errorCode() = getValue("error").jsonObject.int("code")

	private fun notification(method: String, params: JsonObjectBuilder.() -> Unit) = buildJsonObject {
		put("jsonrpc", "2.0")
		put("method", method)
		putJsonObject("params", params)
	}

	private fun request(id: Int, method: String, params: JsonObjectBuilder.() -> Unit) = buildJsonObject {
		put("jsonrpc", "2.0")
		put("id", id)
		put("method", method)
		putJsonObject("params", params)
	}

	private fun open(file: Path, text: String = file.readText()) = notification("textDocument/didOpen") {
		putJsonObject("textDocument") {
			put("uri", file.toUri().toString())
			put("text", text)
		}
	}

	private fun change(file: Path, text: String) = notification("textDocument/didChange") {
		putJsonObject("textDocument") { put("uri", file.toUri().toString()) }
		putJsonArray("contentChanges") { add(buildJsonObject { put("text", text) }) }
	}

	private fun at(id: Int, method: String, file: Path, line: Int, character: Int) = request(id, method) {
		putJsonObject("textDocument") { put("uri", file.toUri().toString()) }
		putJsonObject("position") {
			put("line", line)
			put("character", character)
		}
	}

	private fun List<JsonObject>.result(id: Int): JsonElement = single { it["id"]?.jsonPrimitive?.content == "$id" }.getValue("result")

	/** The diagnostics published last for [file], as `line:character severity message`. */
	private fun List<JsonObject>.diagnostics(file: Path): List<String> = last {
		it["method"]?.jsonPrimitive?.content == "textDocument/publishDiagnostics" &&
			it.getValue("params").jsonObject.getValue("uri").jsonPrimitive.content == file.toUri().toString()
	}.getValue("params").jsonObject.getValue("diagnostics").jsonArray.map { element ->
		val diagnostic = element.jsonObject
		val start = diagnostic.getValue("range").jsonObject.getValue("start").jsonObject
		"${start.int("line")}:${start.int("character")} ${diagnostic.int("severity")} ${diagnostic.getValue("message").jsonPrimitive.content}"
	}

	private fun JsonObject.int(key: String) = getValue(key).jsonPrimitive.int

	@Test
	fun openFilesGetTheDiagnosticsOfTheBuildAsTheyChange() {
		assertEquals(listOf("5:11 2"), session(open(app)).diagnostics(app).map { it.substringBefore(" `") })

		val broken = APP.replace("data-kind=\"primary\"", "href=\"/\"")
		val found = session(open(app), change(app, broken)).diagnostics(app)
		assertEquals("4:21 1 `<Button>` has no prop `href`, and `<button>`, which takes its other attributes, has no attribute of that name", found.first())

		/** The build compiles the same text with the same options, so it reports the same. */
		app.writeText(broken)
		val project = LitheModules(loadModules(root.resolve("app")))
		val entry = project.sources.single { it.file == app }
		assertEquals(
			compile(entry.source, project.options(entry)).diagnostics.map { it.message },
			found.map { it.substringAfter(' ').substringAfter(' ') },
		)
	}

	/** The way IntelliJ IDEA asks for diagnostics. */
	@Test
	fun anEditorThatAsksForDiagnosticsGetsThemOnceUntilTheyChange() {
		val capabilities: JsonObjectBuilder.() -> Unit = {
			putJsonObject("capabilities") { putJsonObject("textDocument") { putJsonObject("diagnostic") {} } }
		}
		fun pull(id: Int, previous: String? = null) = request(id, "textDocument/diagnostic") {
			putJsonObject("textDocument") { put("uri", app.toUri().toString()) }
			previous?.let { put("previousResultId", it) }
		}
		val broken = APP.replace("data-kind=\"primary\"", "href=\"/\"")
		val first = session(open(app, broken), pull(1), initialize = capabilities).result(1).jsonObject
		assertEquals("full", first.getValue("kind").jsonPrimitive.content)
		val message = first.getValue("items").jsonArray.first().jsonObject.getValue("message").jsonPrimitive.content
		assertEquals("`<Button>` has no prop `href`, and `<button>`, which takes its other attributes, has no attribute of that name", message)

		val known = first.getValue("resultId").jsonPrimitive.content
		val sent = session(open(app, broken), pull(1, known), change(app, APP), pull(2, known), initialize = capabilities)
		assertEquals("unchanged", sent.result(1).jsonObject.getValue("kind").jsonPrimitive.content)
		assertEquals("full", sent.result(2).jsonObject.getValue("kind").jsonPrimitive.content)
		assertTrue(sent.none { it["method"]?.jsonPrimitive?.content == "textDocument/publishDiagnostics" })
	}

	@Test
	fun aPropAddedToAnOpenComponentChangesTheFilesThatUseIt() {
		val broken = APP.replace("data-kind=\"primary\"", "kind=\"primary\"")
		val declared = BUTTON.replace("prop val label: String", "prop val label: String\n\tprop val kind: String = \"\"")
		val sent = session(open(app, broken), open(button), change(button, declared))
		assertEquals(listOf("5:11 2"), sent.diagnostics(app).map { it.substringBefore(" `") })
	}

	@Test
	fun definitionsGoToTheComponentAndItsProps() {
		val sent = session(open(app), at(1, "textDocument/definition", app, 4, 3), at(2, "textDocument/definition", app, 4, 10))
		for (id in 1..2) assertEquals(button.toUri().toString(), sent.result(id).jsonObject.getValue("uri").jsonPrimitive.content)
		assertEquals(3, sent.result(2).jsonObject.getValue("range").jsonObject.getValue("start").jsonObject.int("line"))
	}

	@Test
	fun completionHoverAndColorsKnowTheComponents() {
		val typing = "<script kotlin>\n</script>\n\n<But\n<Button \n<div oncl"
		val sent = session(
			open(app, typing),
			at(1, "textDocument/completion", app, 3, 4),
			at(2, "textDocument/completion", app, 4, 8),
			at(3, "textDocument/completion", app, 5, 9),
		)
		fun items(id: Int) = (sent.result(id) as JsonArray).map { it.jsonObject }
		fun JsonObject.label() = getValue("label").jsonPrimitive.content
		val component = items(1).single { it.label() == "Button" }
		assertEquals("\timport ui.Button\n", component.getValue("additionalTextEdits").jsonArray.single().jsonObject.getValue("newText").jsonPrimitive.content)
		/** Without the import, the tag names nothing the file knows. */
		assertTrue(items(2).none { it.label() == "label" })
		val click = items(3).single { it.label() == "onclick" }
		assertEquals("onclick { \$0 }", click.getValue("textEdit").jsonObject.getValue("newText").jsonPrimitive.content)

		val imported = session(
			open(app, APP.replace("<Button label=\"Save\" data-kind=\"primary\" />", "<Button ")),
			at(1, "textDocument/completion", app, 4, 8),
			open(app),
			at(2, "textDocument/hover", app, 4, 3),
			request(3, "textDocument/semanticTokens/full") { putJsonObject("textDocument") { put("uri", app.toUri().toString()) } },
		)
		val labels = (imported.result(1) as JsonArray).map { it.jsonObject.label() }
		assertTrue(labels.containsAll(listOf("label", "disabled", "onclick", "class")), "$labels")
		assertTrue("href" !in labels)
		val hovered = imported.result(2).toString()
		assertTrue("prop val label: String\\n*prop val attributes: Attributes<HTMLButtonElement>" in hovered, hovered)
		/** The component is colored, the `<p>` and `<img>` tags are left to the grammar of the editor. */
		val project = Project(listOf(Component(LitheSource("src/ui/Button.lithe", BUTTON))))
		val colored = tokens(index(EditorFile("app", LitheSource("src/App.lithe", APP)), project))
			.map { APP.substring(it.span.start, it.span.end) to it.type.protocolName }
		assertTrue("Button" to "class" in colored, "$colored")
		assertTrue(colored.none { (text, _) -> text == "p" || text == "img" }, "$colored")
		val data = imported.result(3).jsonObject.getValue("data").jsonArray
		assertTrue(data.isNotEmpty() && data.size % 5 == 0)
	}

	@Test
	fun anEditorThatDeclaresATypeForComponentsGetsTheirTagsInIt() {
		fun typeOfButtonTag(initialize: JsonObjectBuilder.() -> Unit): String {
			val sent = session(open(app), request(1, "textDocument/semanticTokens/full") { putJsonObject("textDocument") { put("uri", app.toUri().toString()) } }, initialize = initialize)
			val legend = sent.result(0).jsonObject.getValue("capabilities").jsonObject.getValue("semanticTokensProvider").jsonObject
				.getValue("legend").jsonObject.getValue("tokenTypes").jsonArray.map { it.jsonPrimitive.content }
			var line = 0
			for (token in sent.result(1).jsonObject.getValue("data").jsonArray.map { it.jsonPrimitive.int }.chunked(5)) {
				line += token[0]
				/** `<Button` is on the fifth line of the file, after the `<`. */
				if (line == 4 && token[3] != -1 && token[2] == "Button".length) return legend[token[3]]
			}
			error("no token for the tag")
		}
		assertEquals("class", typeOfButtonTag {})
		assertEquals("component", typeOfButtonTag { putJsonObject("initializationOptions") { put("componentTokens", true) } })
	}

	@Test
	fun blocksEndTagsAndLocalMarkupAreCompletedAndFound() {
		val text = "@fun row(name: String) {\n\t<li>{name}</li>\n}\n\n<ul>@row(\"a\")</ul>\n@\n<div></"
		val sent = session(
			open(app, text),
			at(1, "textDocument/completion", app, 5, 1),
			at(2, "textDocument/completion", app, 6, 7),
			at(3, "textDocument/definition", app, 4, 6),
		)
		val blocks = (sent.result(1) as JsonArray).map { it.jsonObject.getValue("label").jsonPrimitive.content }
		assertTrue(blocks.containsAll(listOf("@if", "@for", "@row")), "$blocks")
		assertEquals(listOf("div"), (sent.result(2) as JsonArray).map { it.jsonObject.getValue("label").jsonPrimitive.content })
		val start = sent.result(3).jsonObject.getValue("range").jsonObject.getValue("start").jsonObject
		assertEquals(0 to 5, start.int("line") to start.int("character"))
	}

	/** VS Code writes the drive letter of Windows in lower case and encodes its colon, and may send a byte order mark. */
	@Test
	fun aUriWrittenDifferentlyNamesTheSameFile() {
		val uri = app.toUri().toString().replace(Regex("(?<=file:///)([A-Za-z]):")) { "${it.groupValues[1].lowercase()}%3A" }
		val sent = session(
			notification("textDocument/didOpen") {
				putJsonObject("textDocument") {
					put("uri", uri)
					put("text", "${Char(0xFEFF)}<Missing\n")
				}
			},
			request(1, "textDocument/definition") {
				putJsonObject("textDocument") { put("uri", uri) }
				putJsonObject("position") {
					put("line", 0)
					put("character", 3)
				}
			},
			open(button),
			/** The module is read from the path of the first file, which the other one doesn't spell the same way. */
			at(2, "textDocument/definition", button, 0, 0),
		)
		val published = sent.filter { it["method"]?.jsonPrimitive?.content == "textDocument/publishDiagnostics" }
		val own = published.first { it.getValue("params").jsonObject.getValue("uri").jsonPrimitive.content == uri }
		assertTrue(own.getValue("params").jsonObject.getValue("diagnostics").jsonArray.isNotEmpty())
		sent.result(2)
		/** The module is found, so the component resolves although the URI differs from the one of the path. */
		val imported = session(
			notification("textDocument/didOpen") {
				putJsonObject("textDocument") {
					put("uri", uri)
					put("text", APP)
				}
			},
			request(1, "textDocument/definition") {
				putJsonObject("textDocument") { put("uri", uri) }
				putJsonObject("position") {
					put("line", 4)
					put("character", 3)
				}
			},
		)
		/** The target keeps the spelling of the editor, so paths are compared rather than texts. */
		assertEquals(button, Path.of(URI(imported.result(1).jsonObject.getValue("uri").jsonPrimitive.content)))
	}

	private fun rename(id: Int, file: Path, line: Int, character: Int, newName: String) = request(id, "textDocument/rename") {
		putJsonObject("textDocument") { put("uri", file.toUri().toString()) }
		putJsonObject("position") {
			put("line", line)
			put("character", character)
		}
		put("newName", newName)
	}

	/** [text] with the `TextEdit`s of the protocol. */
	private fun edited(file: Path, text: String, edits: JsonElement): String {
		val positions = Positions(LitheSource("src/${file.name}", text))
		return edits.jsonArray.map { PROTOCOL.decodeFromJsonElement<TextEdit>(it) }.sortedByDescending { positions.offset(it.range.start) }
			.fold(text) { done, edit -> done.replaceRange(positions.offset(edit.range.start), positions.offset(edit.range.end), edit.newText) }
	}

	private fun List<JsonObject>.changes(id: Int, file: Path) = result(id).jsonObject.getValue("changes").jsonObject.getValue(file.toUri().toString())

	@Test
	fun aPropIsRenamedInEveryFileThatNamesIt() {
		val sent = session(open(app), open(button), rename(1, button, 3, 11, "text"))
		assertEquals(BUTTON.replace("label", "text"), edited(button, BUTTON, sent.changes(1, button)))
		assertEquals(APP.replace("label=", "text="), edited(app, APP, sent.changes(1, app)))
	}

	@Test
	fun aShorthandKeepsTheNameThatDoesNotChange() {
		val text = APP.replace("</script>", "\tval label = \"Save\"\n</script>").replace("label=\"Save\"", "{label}")
		val sent = session(open(app, text), open(button), rename(1, app, 2, 6, "title"), rename(2, button, 3, 11, "text"))
		assertEquals(text.replace("val label", "val title").replace("{label}", "label={title}"), edited(app, text, sent.changes(1, app)))
		assertEquals(text.replace("{label}", "text={label}"), edited(app, text, sent.changes(2, app)))
	}

	@Test
	fun aRenamedComponentRenamesItsFile() {
		val capabilities: JsonObjectBuilder.() -> Unit = {
			putJsonObject("capabilities") {
				putJsonObject("workspace") { putJsonObject("workspaceEdit") { putJsonArray("resourceOperations") { add("rename") } } }
			}
		}
		/** The file of the button isn't open, which its edit says with a null version. */
		val sent = session(open(app), rename(1, app, 4, 3, "Action"), request(2, "workspace/diagnostic") {}, initialize = capabilities)
		val reports = sent.result(2).jsonObject.getValue("items").jsonArray.map { it.jsonObject }
		assertEquals(2, reports.count { "version" in it })
		val changes = sent.result(1).jsonObject.getValue("documentChanges").jsonArray.map { it.jsonObject }
		assertTrue(changes.dropLast(1).all { "version" in it.getValue("textDocument").jsonObject })
		assertEquals(APP.replace("Button", "Action"), edited(app, APP, changes.first().getValue("edits")))
		val moved = changes.last()
		assertEquals(button.resolveSibling("Action.lithe"), Path.of(URI(moved.getValue("newUri").jsonPrimitive.content)))
	}

	@Test
	fun aRenameThatWouldChangeWhatANameStandsForIsRefused() {
		val text = "<script kotlin>\n\tval first = 1\n\tval second = 2\n</script>\n\n<p>{first} {second}</p>"
		val sent = session(open(app, text), rename(1, app, 1, 6, "second"), rename(2, app, 1, 6, "fun"), rename(3, app, 5, 1, "div"))
		for (id in 1..3) {
			val answer = sent.single { it["id"]?.jsonPrimitive?.content == "$id" }
			assertEquals(-32803, answer.getValue("error").jsonObject.int("code"), "$answer")
		}
	}

	@Test
	fun hintsAndSignaturesNameWhatTheCodeLeavesOut() {
		val text = "<script kotlin>\n\tvar count by state(0)\n</script>\n\n@fun row(name: String, size: Int) {\n\t<li>{name}</li>\n}\n\n" +
			"<button onclick { println(it); count++ }>{count}</button>\n<ul>@row(\"a\", 2)</ul>\n<p>@row(\"b\", </p>"
		val sent = session(
			open(app, text),
			request(1, "textDocument/inlayHint") {
				putJsonObject("textDocument") { put("uri", app.toUri().toString()) }
				putJsonObject("range") {
					putJsonObject("start") { put("line", 0); put("character", 0) }
					putJsonObject("end") { put("line", 20); put("character", 0) }
				}
			},
			at(2, "textDocument/signatureHelp", app, 10, 13),
		)
		val labels = sent.result(1).jsonArray.map { it.jsonObject.getValue("label").jsonPrimitive.content }
		/** The call still being written has the hint of what it already holds. */
		assertEquals(listOf(": Int", "it: PointerEvent ->", "name:", "size:", "name:"), labels)
		val signature = sent.result(2).jsonObject
		assertEquals(1, signature.int("activeParameter"))
		assertEquals("row(name: String, size: Int)", signature.getValue("signatures").jsonArray.single().jsonObject.getValue("label").jsonPrimitive.content)
	}

	@Test
	fun hintsSayWhatReactiveBlocksFollowAndWhatPageValuesAre() {
		val runtime = EditorFile("Listeners.kt", LitheSource("Listeners.kt", "package io.github.ayfri.lithe.dom\n\nfun Window.onkeydown(handler: (KeyboardEvent) -> Unit) = add(handler)\n"))
		val source = "<script kotlin>\n\tvar count by state(0)\n\tvar last by state(0)\n\tvar other by state(0)\n\tval width by window.innerWidth()\n" +
			"\teffect {\n\t\tlast = count\n\t\tuntracked { println(other) }\n\t\tqueueMicrotask { println(other) }\n" +
			"\t\twindow.setTimeout({ println(other) }, 10)\n\t}\n\twindow.onkeydown { println(it) }\n</script>\n"
		val file = EditorFile("App", LitheSource("src/App.lithe", source))
		val project = Project(listOf(Component(file)), listOf(runtime))
		val found = hints(index(file, project), project, Span(0, source.length)).map { it.label }
		assertEquals(listOf(": Int", ": Int", ": Int", ": Int", "follows count", "it: KeyboardEvent ->"), found)
	}

	@Test
	fun blocksThatDeclareAValueHintItsTypeUnlessItIsWritten() {
		val source = "@if (val n = 5) {\n\t{n}\n} @else if (val s = \"a\") {\n\t{s}\n} @else if (val t: Number = 6) {\n\t{t}\n}\n" +
			"@await (val q = true) {\n\t{q}\n}\n@when (val w = 2L) {\n\t1L -> { {w} }\n\telse -> { a }\n}\n@if (val u = load()) { {u} }\n@if (n == 5) { b }"
		val file = EditorFile("App", LitheSource("src/App.lithe", source))
		val project = Project(listOf(Component(file)))
		val found = hints(index(file, project), project, Span(0, source.length)).map { source.substring(source.lastIndexOf('(', it.offset) + 1, it.offset) + it.label }
		assertEquals(listOf("val n: Int", "val s: String", "val q: Boolean", "val w: Long"), found)
	}

	/** Without an IDE, a documentation that answers with what it is asked tells which type each member is looked up on. */
	@Test
	fun membersAreLookedUpOnTheTypeTheFileTells() {
		val source = "<script kotlin>\n\timport web.dom.document\n\n\tval name: String = load()\n\tvar items by state(listOf(\"a\"))\n" +
			"\tname.isBlank()\n\titems.first()\n\tdocument.title\n\tload().size\n</script>\n\n<button onclick { it.clientX }></button>"
		val file = EditorFile("App", LitheSource("src/App.lithe", source))
		val project = Project(listOf(Component(file)))
		val web = object : WebDocumentation {
			override fun member(receiver: String?, name: String) = "$receiver.$name"
		}
		val index = index(file, project)
		val found = listOf("isBlank", "first", "title", "size", "clientX").map { hover(index, project, source.indexOf(it) + 1, web)?.markdown }
		assertEquals(listOf("String.isBlank", "List.first", "Document.title", "null.size", "PointerEvent.clientX"), found)
	}

	/** An editor that resolves the Kotlin itself gets no guess about the standard library from the hover, only the MDN page of a browser member. */
	@Test
	fun anEditorThatResolvesKotlinOnlyGetsTheBrowserDocumentation() {
		val source = "<script kotlin>\n\timport web.dom.document\n\n\tval name: String = load()\n\tname.isBlank()\n\tdocument.title\n\tprintln(name)\n</script>"
		val file = EditorFile("App", LitheSource("src/App.lithe", source))
		val project = Project(listOf(Component(file)))
		val web = object : WebDocumentation {
			override fun member(receiver: String?, name: String) = "library $receiver.$name"
			override fun browserMember(receiver: String, name: String) = "MDN $receiver.$name".takeIf { receiver == "Document" }
			override fun library(name: String) = "library $name"
		}
		val index = index(file, project)
		fun at(word: String, kotlin: Boolean) = hover(index, project, source.indexOf(word) + 1, web, kotlin)?.markdown
		assertEquals(listOf(null, "MDN Document.title", null), listOf("isBlank", "title", "println").map { at(it, kotlin = true) })
		assertEquals(listOf("library String.isBlank", "library Document.title", "library println"), listOf("isBlank", "title", "println").map { at(it, kotlin = false) })
	}

	/** A component calls the components it imports and the ones of its package: in a module of the toolchain, the Kotlin the IDE analyzes declares them. */
	@Test
	fun theKotlinOfAFileOfTheToolchainDeclaresTheComponentsItCalls() {
		write("app/module.yaml", "product: js/app\n")
		write("app/src/ui/Card.lithe", "<script kotlin>\n\timport model.Todo\n\n\tprop val title: String\n\tprop val todo: Todo? = null\n</script>\n\n<h2>{title}</h2>\n")
		val text = "<script kotlin>\n\timport ui.Card\n\n\tvar count by state(0)\n</script>\n\n<Card title=\"Tasks\" />\n<p>{count}</p>\n"
		val app = write("app/src/App.lithe", text)
		val map = session(open(app), request(1, "lithe/kotlinMap") { putJsonObject("textDocument") { put("uri", app.toUri().toString()) } }).result(1).jsonObject
		val code = map.getValue("code").jsonPrimitive.content
		assertTrue("context(_: Ui)\nfun Card(" in code, code)
		assertTrue("import model.Todo" in code, code)
		/** The import of the component would be unresolved: the call reaches the declaration of the file. */
		assertTrue("import ui.Card" !in code, code)
		/** Every place still holds the text it comes from, after the imports moved it down. */
		val lines = code.lines()
		for (copy in map.getValue("copies").jsonArray.map { it.jsonObject }) {
			val (line, column, length, offset) = listOf("line", "column", "length", "offset").map { copy.int(it) }
			assertEquals(text.substring(offset, offset + length), lines[line].substring(column, column + length))
		}
	}

	/** An editor that declares the components itself gets the header of each one in its package, and the Kotlin of a file as it compiles, imports included. */
	@Test
	fun anEditorDeclaresTheComponentsOfAModuleOfTheToolchainItself() {
		write("app/module.yaml", "product: js/app\n")
		val card = write("app/src/ui/Card.lithe", "<script kotlin>\n\timport model.Todo\n\n\tprop val title: String\n\tprop val todo: Todo? = null\n</script>\n\n<h2>{title}</h2>\n")
		val app = write("app/src/App.lithe", "<script kotlin>\n\timport ui.Card\n</script>\n\n<Card title=\"Tasks\" />\n")
		val messages = session(
			open(app),
			request(1, "lithe/componentStubs") { putJsonObject("textDocument") { put("uri", app.toUri().toString()) } },
			request(2, "lithe/kotlinMap") {
				putJsonObject("textDocument") { put("uri", app.toUri().toString()) }
				put("components", false)
			},
		)
		val stubs = messages.result(1).jsonArray.map { it.jsonObject }.associateBy { it.getValue("name").jsonPrimitive.content }
		val stub = stubs.getValue("Card")
		assertEquals(card.toUri().toString(), stub.getValue("uri").jsonPrimitive.content)
		assertEquals("ui", stub.getValue("packageName").jsonPrimitive.content)
		val code = stub.getValue("code").jsonPrimitive.content
		assertTrue(code.startsWith("package ui\n") && "import model.Todo" in code && "fun Card(" in code && code.trimEnd().endsWith(") {}"), code)
		assertTrue("import ui.Card" in messages.result(2).jsonObject.getValue("code").jsonPrimitive.content)
	}

	/** A Gradle module has the Kotlin of its components in a source folder, so an editor declares none of them. */
	@Test
	fun aGradleModuleHasNoComponentStubs() {
		write("site/build.gradle.kts", "plugins { id(\"io.github.ayfri.lithe\") }\n")
		val app = write("site/src/jsMain/kotlin/App.lithe", "<p>Hi</p>\n")
		val messages = session(open(app), request(1, "lithe/componentStubs") { putJsonObject("textDocument") { put("uri", app.toUri().toString()) } })
		assertEquals(0, messages.result(1).jsonArray.size)
	}

	/** The hover of a style class shows its whole rule, which a `${...}` of Kotlin inside doesn't end. */
	@Test
	fun theHoverOfAStyleClassShowsItsWholeRule() {
		val source = "<script kotlin>\n\tvar step by state(1)\n</script>\n\n<div class=\"stepper\"></div>\n\n<style>\n\t.stepper { display: flex; gap: \${step * 4}px; }\n</style>\n"
		val file = EditorFile("App", LitheSource("src/App.lithe", source))
		val project = Project(listOf(Component(file)))
		val hovered = hover(index(file, project), project, source.indexOf("stepper") + 2)?.markdown.orEmpty()
		assertTrue(".stepper { display: flex; gap: \${step * 4}px; }\n```" in hovered, hovered)
	}

	/** A declaration of a `.kt` file is one the editor that resolves Kotlin shows itself, so the hover only tells its uses, and a declaration of the file stays. */
	@Test
	fun anEditorThatResolvesKotlinOnlyGetsTheUsesOfADeclarationOfAKotlinFile() {
		val helpers = EditorFile("Helpers.kt", LitheSource("Helpers.kt", "package app\n\n/** Says hi. */\nfun greet(name: String) = \"Hi \$name\"\n"))
		val source = "<script kotlin>\n\timport app.greet\n\n\tvar name by state(\"a\")\n\tgreet(name)\n</script>"
		val file = EditorFile("App", LitheSource("src/App.lithe", source))
		val project = Project(listOf(Component(file)), listOf(helpers))
		val index = index(file, project)
		fun at(word: String, kotlin: Boolean) = hover(index, project, source.lastIndexOf(word) + 1, kotlin = kotlin) { "used" }?.markdown.orEmpty()
		assertEquals("used", at("greet", kotlin = true))
		assertTrue("Says hi." in at("greet", kotlin = false), at("greet", kotlin = false))
		assertTrue("var name" in at("name", kotlin = true), at("name", kotlin = true))
	}

	/** Without a JetBrains IDE, the standard library a build downloaded documents and completes the members of a value whose type the file tells. */
	@Test
	fun theMembersOfAValueOfAKnownTypeAreDescribedAndCompletedWithoutAnIde() {
		val jar = StandardLibrary.downloaded()
		assumeTrue(jar != null, "no build downloaded the sources of the standard library")
		val web = LibraryDocumentation(jar!!)
		val source = "<script kotlin>\n\tprop val unString: String\n</script>\n\n<p>{unString.lowercase()}</p>\n<p>{unString.}</p>\n"
		val file = EditorFile("App", LitheSource("src/App.lithe", source))
		val project = Project(listOf(Component(file)))
		val index = index(file, project)
		assertContains(hover(index, project, source.indexOf("lowercase") + 2, web)!!.markdown, "fun String.lowercase(): String")
		val completed = complete(index, project, source.indexOf("unString.}") + "unString.".length, web).map { it.label }
		for (name in listOf("lowercase", "length", "isBlank", "let")) assertTrue(name in completed, "$name in $completed")
		assertTrue("toLowerCase" !in completed, "deprecated")
		/** A value whose type the file doesn't tell gets no list, rather than a wrong one. */
		val unknown = "<script kotlin>\n\tval value = load()\n</script>\n\n<p>{value.}</p>\n"
		val other = EditorFile("Other", LitheSource("src/Other.lithe", unknown))
		val otherProject = Project(listOf(Component(other)))
		assertEquals(emptyList(), complete(index(other, otherProject), otherProject, unknown.indexOf("value.}") + "value.".length, web))
	}

	@Test
	fun theBlocksLitheReadsAreDescribedAndCompleted() {
		val source = "<page prerender={false} route=\"/me\" />\n\n<script kotlin>\n\tvar count by state(0)\n</script>\n\n<p>{count}</p>\n<div><style>p {}</style></div>\n\n" +
			"<style global>\n\tbody { margin: 0; }\n</style>\n\n<"
		val file = EditorFile("App", LitheSource("src/demo/pages/App.lithe", source))
		val project = Project(listOf(Component(file)))
		val index = index(file, project)
		fun at(word: String, from: String = word) = hover(index, project, source.indexOf(from) + from.indexOf(word) + 1)?.markdown.orEmpty()
		assertContains(at("page"), "The options of a file of the package `pages`")
		assertContains(at("prerender"), "`kobweb export` writes the page without its content")
		assertContains(at("route"), "`@Page(\"/me\")`")
		assertContains(at("script", "<script kotlin"), "The Kotlin of the component")
		assertContains(at("script", "</script"), "The Kotlin of the component")
		assertContains(at("kotlin", "script kotlin"), "the block holds the Kotlin of the component")
		assertContains(at("style", "<style global"), "The CSS of the component")
		assertContains(at("global"), "applies to the whole page")
		/** A `<style>` inside an element is the HTML one. */
		assertTrue("The CSS of the component" !in at("style", "<div><style"))
		val tags = complete(index, project, source.length).map { it.label }
		for (block in listOf("script kotlin", "style", "style global", "page")) assertTrue(block in tags, block)
		val options = "<page  />"
		val page = EditorFile("Page", LitheSource("src/demo/pages/Page.lithe", options))
		val pageProject = Project(listOf(Component(page)))
		assertEquals(listOf("prerender", "route", "layout"), complete(index(page, pageProject), pageProject, "<page ".length).map { it.label })
	}

	/** The functions of the runtime document themselves, whatever the IDE has: a name the build declares is its own, and an import tells the others. */
	@Test
	fun theFunctionsOfTheRuntimeAreDescribedOnHover() {
		val source = "<script kotlin>\n\timport io.github.ayfri.lithe.matchRoute\n\timport web.window.window\n\n\tvar count by state(0)\n\tval doubled by derived { count * 2 }\n" +
			"\tvar path by window.route()\n\tvar search by window.query(\"q\", \"\")\n\tval item = localStorage.item(\"a\", 1)\n\tval hit = matchRoute(\"/a/:b\", path)\n\tfun effect() {}\n\teffect()\n</script>\n"
		val file = EditorFile("App", LitheSource("src/App.lithe", source))
		val project = Project(listOf(Component(file)))
		val index = index(file, project)
		fun at(word: String, from: String = word) = hover(index, project, source.indexOf(from) + from.indexOf(word) + word.length / 2)?.markdown.orEmpty()
		for ((expected, word, from) in listOf(
			Triple("fun <T> derived(compute: () -> T): Derived<T>", "derived", "by derived"), Triple("fun <T> state(initial: T)", "state", "by state"),
			Triple("matchRoute(pattern: String, path: String)", "matchRoute", "matchRoute(\""), Triple("`var path by window.route()`", "route", "route()"),
			Triple("fun Window.query(", "query", "query(\""), Triple("fun Storage?.item(", "item", "item(\""),
		)) assertTrue(expected in at(word, from), "$word: ${at(word, from)}")
		assertTrue("fun Storage" !in at("item", "item ="))
		/** The file declares its own `effect`, so the runtime's isn't what is called. */
		assertTrue("fun effect(block" !in at("effect", "effect()\n"))
	}

	/** The hover of a name says its type as the hint after it does, wherever the name is used: what the file writes or a literal tells, not what only Kotlin infers. */
	@Test
	fun hoverTellsTheTypeOfWhatTheFileTypes() {
		val source = "<script kotlin>\n\tvar user by state(\"ada\")\n\tvar age by state(42)\n\tvar names by state(listOf(\"a\", \"b\"))\n\tvar maybe by state<String?>(null)\n" +
			"\tvar typed: Int by state(1)\n\tval title = \"Lithe\"\n\tvar width by window.innerWidth()\n\tvar page by window.query(\"page\", 1)\n\tval doubled by derived { age * 2 }\n</script>\n\n" +
			"<p>{user} {age} {names} {maybe} {typed} {title} {width} {page} {doubled}</p>\n"
		val file = EditorFile("App", LitheSource("src/App.lithe", source))
		val project = Project(listOf(Component(file)))
		val index = index(file, project)
		fun at(name: String) = hover(index, project, source.indexOf("{$name}") + 1)?.markdown.orEmpty()
		assertContains(at("user"), "Variable of type `String`, which the page follows")
		assertContains(at("age"), "Variable of type `Int`, which the page follows")
		assertContains(at("names"), "Variable of type `List<String>`, which the page follows")
		assertContains(at("maybe"), "Variable of type `String?`, which the page follows")
		assertContains(at("title"), "Value of type `String`")
		assertContains(at("width"), "Variable of type `Int`, which the page follows")
		assertContains(at("page"), "Variable of type `Int`, which the page follows")
		/** A type the file writes is in the code already, and one Kotlin infers isn't known here. */
		assertTrue("of type" !in at("typed"), at("typed"))
		assertTrue("of type" !in at("doubled"), at("doubled"))
	}

	@Test
	fun theMarksOfAStringTemplateAreColoredLikeOperators() {
		val source = "<script kotlin>\n\tval name = \"a\"\n\tval greeting = \"Hi \$name and \${name}\${name}!\"\n</script>"
		val file = EditorFile("App", LitheSource("src/App.lithe", source))
		val line = source.indexOf("\"Hi")
		val colored = tokens(index(file, Project(listOf(Component(file))))).filter { it.span.start >= line && it.span.end <= source.indexOf("\n</script>") }
			.map { "${source.substring(it.span.start, it.span.end)}:${it.type.protocolName}" }
		assertEquals(
			listOf(
				"\"Hi :string", "\$:operator", "name:variable", " and :string", "\${:operator", "name:variable", "}:operator", "\${:operator",
				"name:variable", "}:operator", "!\":string",
			),
			colored,
		)
	}

	/** What an editor that opens files for the server, such as IntelliJ IDEA, declares. */
	private val opensDocuments: JsonObjectBuilder.() -> Unit = {
		putJsonObject("capabilities") { putJsonObject("window") { putJsonObject("showDocument") { put("support", true) } } }
	}

	private fun document(id: Int, method: String, file: Path, params: JsonObjectBuilder.() -> Unit = {}) = request(id, method) {
		putJsonObject("textDocument") { put("uri", file.toUri().toString()) }
		params()
	}

	private fun range(line: Int, character: Int) = buildJsonObject {
		putJsonObject("start") {
			put("line", line)
			put("character", character)
		}
		putJsonObject("end") {
			put("line", line)
			put("character", character)
		}
	}

	@Test
	fun structureFoldingAndSelectionFollowTheFile() {
		val sent = session(
			open(app),
			document(1, "textDocument/documentSymbol", app),
			document(2, "textDocument/foldingRange", app),
			document(3, "textDocument/selectionRange", app) { putJsonArray("positions") { add(range(4, 3).getValue("start")) } },
		)
		val symbols = sent.result(1).jsonArray.map { it.jsonObject.getValue("name").jsonPrimitive.content }
		assertEquals(listOf("script", "Button", "p", "img"), symbols)
		assertEquals(listOf("0..1"), sent.result(2).jsonArray.map { "${it.jsonObject.int("startLine")}..${it.jsonObject.int("endLine")}" })
		val selection = sent.result(3).jsonArray.single().jsonObject
		val steps = generateSequence(selection) { it["parent"]?.jsonObject }.count()
		assertTrue(steps >= 3, "$selection")
	}

	@Test
	fun colorsAreShownAndWrittenBack() {
		val styled = "<p></p>\n<style>\n\tp { color: #f00 }\n</style>"
		val sent = session(
			open(app, styled),
			document(1, "textDocument/documentColor", app),
			document(2, "textDocument/colorPresentation", app) {
				putJsonObject("color") {
					put("red", 0.0)
					put("green", 0.0)
					put("blue", 1.0)
					put("alpha", 1.0)
				}
				putJsonObject("range") {
					put("start", range(2, 12).getValue("start"))
					put("end", range(2, 16).getValue("start"))
				}
			},
		)
		val color = sent.result(1).jsonArray.single().jsonObject.getValue("color").jsonObject
		assertEquals("1.0", color.getValue("red").jsonPrimitive.content)
		assertEquals("#0000ff", sent.result(2).jsonArray.first().jsonObject.getValue("label").jsonPrimitive.content)
	}

	@Test
	fun aWarningUnderTheCursorHasItsFix() {
		fun actions(id: Int, only: String? = null) = document(id, "textDocument/codeAction", app) {
			put("range", range(5, 15))
			putJsonObject("context") {
				putJsonArray("diagnostics") {}
				only?.let { putJsonArray("only") { add(it) } }
			}
		}
		val sent = session(open(app), actions(1), actions(2, "refactor"))
		val (fix, silence) = sent.result(1).jsonArray.map { it.jsonObject }
		assertEquals("Silence `image-without-alt` here with `@Suppress`", silence.getValue("title").jsonPrimitive.content)
		assertEquals("Add `alt=\"\"`, for a decorative image", fix.getValue("title").jsonPrimitive.content)
		assertEquals("quickfix", fix.getValue("kind").jsonPrimitive.content)
		assertEquals("image-without-alt", fix.getValue("diagnostics").jsonArray.single().jsonObject.getValue("code").jsonPrimitive.content)
		val edit = fix.getValue("edit").jsonObject.getValue("changes").jsonObject.getValue(app.toUri().toString()).jsonArray.single().jsonObject
		assertEquals(" alt=\"\"", edit.getValue("newText").jsonPrimitive.content)
		assertEquals(0, sent.result(2).jsonArray.size)
	}

	@Test
	fun lensesCountTheUsesAndOpenTheGeneratedCode() {
		val uri = button.toUri().toString()
		val lenses = session(open(button), document(1, "textDocument/codeLens", button), initialize = opensDocuments).result(1).jsonArray
		val titles = lenses.map { it.jsonObject["command"]?.jsonObject?.getValue("title")?.jsonPrimitive?.content }
		/** The component and its two props are counted once the lens shows. */
		assertEquals(listOf("Generated Kotlin/JS", "Generated Kotlin/JVM", null, null, null), titles)

		val resolve = lenses.drop(2).mapIndexed { index, lens ->
			request(10 + index, "codeLens/resolve") { lens.jsonObject.forEach { (key, value) -> put(key, value) } }
		}
		val generated = request(2, "workspace/executeCommand") {
			put("command", "lithe.server.showGenerated")
			putJsonArray("arguments") {
				add(uri)
				add("Js")
			}
		}
		val counted = session(open(button), *resolve.toTypedArray(), generated, initialize = opensDocuments)
		assertEquals(
			/** The import of the component isn't a use, its `label` is written by the parent and read by the markup. */
			listOf("1 usage", "2 usages", "1 usage"),
			resolve.indices.map { counted.result(10 + it).jsonObject.getValue("command").jsonObject.getValue("title").jsonPrimitive.content },
		)
		val shown = counted.single { it["method"]?.jsonPrimitive?.content == "window/showDocument" }
		val written = Path.of(URI(shown.getValue("params").jsonObject.getValue("uri").jsonPrimitive.content))
		assertEquals("Button.js.kt", written.name)
		assertTrue("fun Button(" in written.readText())

		/** A click on a count opens the next use. */
		val data = lenses[2].jsonObject.getValue("data")
		val click = request(3, "workspace/executeCommand") {
			put("command", "lithe.server.showUsage")
			putJsonArray("arguments") { add(data) }
		}
		val opened = session(open(button), click, initialize = opensDocuments).single { it["method"]?.jsonPrimitive?.content == "window/showDocument" }
		assertEquals(app.toUri().toString(), opened.getValue("params").jsonObject.getValue("uri").jsonPrimitive.content)
	}

	@Test
	fun anEditorWithACommandForPlacesGetsThemWithTheCount() {
		val listing: JsonObjectBuilder.() -> Unit = { putJsonObject("initializationOptions") { put("referencesCommand", "lithe.showReferences") } }
		val lenses = session(open(button), document(1, "textDocument/codeLens", button), initialize = listing).result(1).jsonArray
		/** It can't open files, so no lens leads to the generated code. */
		assertEquals(3, lenses.size)
		val resolved = session(open(button), request(2, "codeLens/resolve") { lenses.first().jsonObject.forEach { (key, value) -> put(key, value) } }, initialize = listing)
		val command = resolved.result(2).jsonObject.getValue("command").jsonObject
		assertEquals("lithe.showReferences", command.getValue("command").jsonPrimitive.content)
		assertEquals(1, command.getValue("arguments").jsonArray[2].jsonArray.size)
	}

	@Test
	fun aMalformedMessageIsAnsweredAndTheServerGoesOn() {
		val input = listOf("""{"jsonrpc":""", "[1]", """{"jsonrpc":"2.0","id":5,"method":{}}""", request(0, "initialize") {}.toString(), request(99, "shutdown") {}.toString(), notification("exit") {}.toString())
		val (code, sent) = raw(input.joinToString("", transform = ::frame).encodeToByteArray())
		assertEquals(0, code)
		val answers = sent.filter { "id" in it }
		assertEquals(listOf(-32700, -32600, -32600), answers.take(3).map { it.errorCode() })
		assertEquals(listOf("null", "null", "5"), answers.take(3).map { it.getValue("id").toString() })
		assertEquals(0, answers[3].getValue("id").jsonPrimitive.int)
		assertTrue("result" in answers[3])
	}

	@Test
	fun aHeaderWithoutLengthEndsTheServerCleanly() {
		assertEquals(1, raw("Content-Type: x\r\n\r\n{}".encodeToByteArray()).first)
		assertEquals(1, raw("Content-Length: x\r\n\r\n{}".encodeToByteArray()).first)
	}

	/** An editor that colors Kotlin code blocks better with a language of its own names it, and the others keep `kotlin`. */
	@Test
	fun theCodeBlocksOfAHoverUseTheLanguageTheEditorAsksFor() {
		val text = "<script kotlin>\n\tvar count by state(0)\n</script>\n\n<p>{count}</p>"
		fun hover(initialize: JsonObjectBuilder.() -> Unit) =
			session(open(app, text), at(1, "textDocument/hover", app, 4, 5), initialize = initialize).result(1).jsonObject.getValue("contents").jsonObject.getValue("value").jsonPrimitive.content
		assertContains(hover {}, "```kotlin\nvar count by state(0)")
		val colored = hover { putJsonObject("initializationOptions") { put("codeLanguage", "lithe-script") } }
		assertContains(colored, "```lithe-script\nvar count by state(0)")
		assertTrue("```kotlin" !in colored, colored)
	}

	@Test
	fun aStackOverflowInAHandlerIsAnInternalError() {
		val text = "<script kotlin>\n\tval name: String = load()\n\tname.isBlank()\n</script>"
		val overflowing = object : WebDocumentation {
			override fun member(receiver: String?, name: String): String? = throw StackOverflowError()
		}
		val sent = session(open(app, text), at(1, "textDocument/hover", app, 2, 8), document(2, "textDocument/documentSymbol", app), documentation = { overflowing })
		assertEquals(-32603, sent.single { it["id"]?.jsonPrimitive?.content == "1" }.errorCode())
		sent.result(2)
	}

	@Test
	fun anUnknownRequestIsAnError() {
		val answer = session(request(1, "textDocument/moniker") {}).single { it["id"]?.jsonPrimitive?.content == "1" }
		assertEquals(-32601, answer.getValue("error").jsonObject.int("code"))
	}

	/** Every file of the repository, whole and cut at every few characters, as one being typed is. */
	@Test
	fun noTextMakesTheAnalysisFail() {
		val examples = Path.of("..", "examples")
		val sources = Files.walk(examples).use { files -> files.filter { it.extension == "lithe" }.toList() }
		assertTrue(sources.size > 20)
		val cuts = sources.flatMap { file ->
			val text = file.readText()
			((0..text.length step 3) + text.length).map { end -> Triple(file, text, end) }
		}
		/** On every core: the cuts share nothing, and there are tens of thousands of them. */
		cuts.parallelStream().forEach { (file, text, end) ->
			val source = LitheSource("src/${file.name}", text.substring(0, end))
			try {
				val edited = EditorFile(file.name, source)
				val project = Project(listOf(Component(edited)))
				val read = index(edited, project)
				val middle = source.content.length / 2
				val compiled = compile(source)
				tokens(read)
				complete(read, project, source.content.length)
				complete(read, project, middle)
				hover(read, project, middle)
				definition(read, project, middle)
				highlights(read, project, middle)
				outline(source)
				hints(read, project, Span(0, source.content.length))
				signature(read, project, middle)
				entries(read)
				scriptDeclarations(read)
				folds(edited)
				selections(edited, middle)
				selections(edited, source.content.length)
				colors(source)
				fixes(read, compiled.diagnostics, Span(0, source.content.length)) { sequenceOf(read) }
				compiled.component?.css?.let(::formatCss)
				try {
					prepareRename(read, project, middle)
				} catch (_: RenameRefused) {
				}
			} catch (failure: Throwable) {
				throw AssertionError("$file cut at $end fails: $failure", failure)
			}
		}
	}

	@Test
	fun theKotlinOfAFileOfAGradleProjectIsWhereThePluginWritesIt() {
		write("site/build.gradle.kts", "plugins { id(\"io.github.ayfri.lithe\") }\n")
		write("site/src/jsMain/kotlin/demo/model/Labels.kt", "package demo.model\n\nconst val LABEL = \"Count\"\n")
		val text = "<script kotlin>\n\timport demo.model.LABEL\n\n\tvar count by state(0)\n\tval parity by derived { count % 2 }\n</script>\n\n<p>{LABEL}: {parity}</p>\n"
		val counter = write("site/src/jsMain/kotlin/demo/Counter.lithe", text)
		val sent = session(open(counter), at(1, "lithe/kotlinPosition", counter, 4, 5), at(2, "lithe/kotlinPosition", counter, 7, 2))
		val answer = sent.result(1).jsonObject
		val generated = root.resolve("site/build/generated/lithe/kotlin/demo/Counter.lithe.kt")
		assertEquals(generated.toUri().toString(), answer.getValue("uri").jsonPrimitive.content)
		val position = answer.getValue("position").jsonObject
		val line = generated.readText().lines()[position.int("line")]
		assertEquals("parity by derived", line.substring(position.int("character")).take("parity by derived".length))
		/** Markup has no Kotlin of its own at that place. */
		assertEquals(JsonNull, sent.result(2))
		/** A module of the toolchain has no file that a Kotlin server reads with its project. */
		assertEquals(JsonNull, session(open(app), at(3, "lithe/kotlinPosition", app, 1, 2)).result(3))
	}

	/** The components of a server are in `commonMain`, and the Kotlin an editor asks about is the one of the browser. */
	@Test
	fun theKotlinOfAComponentOfAServerIsTheOneOfTheBrowser() {
		write("server/build.gradle.kts", "plugins { id(\"io.github.ayfri.lithe\") }\n")
		val text = "<script kotlin>\n\tvar count by state(0)\n</script>\n\n<button onclick { count++ }>{count}</button>\n"
		val counter = write("server/src/commonMain/kotlin/demo/ui/Counter.lithe", text)
		val answer = session(open(counter), at(1, "lithe/kotlinPosition", counter, 1, 6)).result(1).jsonObject
		val generated = root.resolve("server/build/generated/lithe/server/js/demo/ui/Counter.lithe.kt")
		assertEquals(generated.toUri().toString(), answer.getValue("uri").jsonPrimitive.content)
		assertTrue("\npackage demo.ui\n" in generated.readText(), generated.readText())
	}

	@Test
	fun theKotlinMapGivesTheKotlinAndWhereItsPlacesComeFromInAnyModule() {
		val text = "<script kotlin>\n\tvar count by state(0)\n\tval parity by derived { count % 2 }\n</script>\n\n<p>{parity}</p>\n"
		val counter = write("app/src/Counter.lithe", text)
		val edited = text.replace("{parity}", "{parity.toString()}")
		val sent = session(
			open(counter),
			request(1, "lithe/kotlinMap") { putJsonObject("textDocument") { put("uri", counter.toUri().toString()) } },
			request(2, "lithe/kotlinMap") {
				putJsonObject("textDocument") { put("uri", counter.toUri().toString()) }
				put("text", edited)
			},
		)
		/** Each copy is the same text in the source and in the Kotlin: the offsets of the one and the line and column of the other. */
		fun copies(id: Int, source: String): List<String> {
			val map = sent.result(id).jsonObject
			val lines = map.getValue("code").jsonPrimitive.content.lines()
			return map.getValue("copies").jsonArray.map { it.jsonObject }.map { copy ->
				val written = source.substring(copy.int("offset"), copy.int("offset") + copy.int("length")).lines().first()
				assertEquals(written, lines[copy.int("line")].drop(copy.int("column")).take(written.length))
				written
			}
		}
		/** A file of a module of the Kotlin toolchain is mapped too, which hover, errors and completion need there. */
		assertTrue("count % 2" in copies(1, text).joinToString("\n"))
		assertTrue("parity.toString()" in copies(2, edited).joinToString("\n"))
	}

	@Test
	fun theExamplesHaveNoError() {
		val modules = Files.walk(Path.of("..", "examples"), 3).use { files -> files.filter { it.name == "module.yaml" }.map { it.parent.toAbsolutePath().normalize() }.toList() }
		assertTrue(modules.size > 15)
		for (module in modules) {
			val workspace = Workspace(Documents())
			for (entry in LitheModules(loadModules(module)).sources) {
				val file = workspace.analyze(entry.file)
				val errors = compile(file.source, file.options).diagnostics.filterNot { it.warning }
				assertEquals(emptyList(), errors, "$module")
			}
		}
	}
}

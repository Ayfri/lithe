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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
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
import kotlin.test.Test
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
	private fun session(vararg messages: JsonObject): List<JsonObject> {
		val sent = listOf(request(0, "initialize") {}) + messages + listOf(request(99, "shutdown") {}, notification("exit") {})
		val input = ByteArrayOutputStream()
		val writer = JsonRpc(ByteArray(0).inputStream(), input)
		sent.forEach(writer::write)
		val output = ByteArrayOutputStream()
		assertEquals(0, LanguageServer(input.toByteArray().inputStream(), output).serve())
		val reader = JsonRpc(output.toByteArray().inputStream(), ByteArrayOutputStream())
		return generateSequence(reader::read).toList()
	}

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
			compile(entry.source, project.options(entry.module)).diagnostics.map { it.message },
			found.map { it.substringAfter(' ').substringAfter(' ') },
		)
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
		val typing = "<script kotlin>\n</script>\n\n<But\n<Button \n<div @cli"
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
		assertTrue(items(3).any { it.label() == "@click" })

		val imported = session(
			open(app, APP.replace("<Button label=\"Save\" data-kind=\"primary\" />", "<Button ")),
			at(1, "textDocument/completion", app, 4, 8),
			open(app),
			at(2, "textDocument/hover", app, 4, 3),
			request(3, "textDocument/semanticTokens/full") { putJsonObject("textDocument") { put("uri", app.toUri().toString()) } },
		)
		val labels = (imported.result(1) as JsonArray).map { it.jsonObject.label() }
		assertTrue(labels.containsAll(listOf("label", "disabled", "@click", "class")), "$labels")
		assertTrue("href" !in labels)
		assertTrue("Button(label: String, *attributes: Attributes<HTMLButtonElement>)" in imported.result(2).toString())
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

	@Test
	fun anUnknownRequestIsAnError() {
		val answer = session(request(1, "textDocument/rename") {}).single { it["id"]?.jsonPrimitive?.content == "1" }
		assertEquals(-32601, answer.getValue("error").jsonObject.int("code"))
	}

	/** Every file of the repository, whole and cut at every few characters, as one being typed is. */
	@Test
	fun noTextMakesTheAnalysisFail() {
		val examples = Path.of("..", "examples")
		val sources = Files.walk(examples).use { files -> files.filter { it.extension == "lithe" }.toList() }
		assertTrue(sources.size > 20)
		for (file in sources) {
			val text = file.readText()
			for (end in (0..text.length step 3) + text.length) {
				val source = LitheSource("src/${file.name}", text.substring(0, end))
				try {
					val edited = EditorFile(file.name, source)
					val project = Project(listOf(Component(edited)))
					val read = index(edited, project)
					val middle = source.content.length / 2
					compile(source)
					tokens(read)
					complete(read, project, source.content.length)
					complete(read, project, middle)
					hover(read, project, middle)
					definition(read, project, middle)
					highlights(read, project, middle)
					outline(source)
				} catch (failure: Throwable) {
					throw AssertionError("$file cut at $end fails: $failure", failure)
				}
			}
		}
	}

	@Test
	fun theExamplesHaveNoError() {
		val modules = Files.walk(Path.of("..", "examples"), 3).use { files -> files.filter { it.name == "module.yaml" }.map { it.parent.toAbsolutePath().normalize() }.toList() }
		assertTrue(modules.size > 15)
		for (module in modules) {
			val workspace = Workspace(emptyMap())
			for (entry in LitheModules(loadModules(module)).sources) {
				val file = workspace.analyze(entry.file)
				val errors = compile(file.source, file.options).diagnostics.filterNot { it.warning }
				assertEquals(emptyList(), errors, "$module")
			}
		}
	}
}

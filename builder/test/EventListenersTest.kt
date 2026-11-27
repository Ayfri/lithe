package io.github.ayfri.lithe.builder

import org.junit.jupiter.api.Assumptions.assumeTrue
import java.nio.file.Path
import java.util.zip.ZipFile
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Generates `runtime/src@js/dom/Listeners.kt`, one function per typed event the wrappers declare for the window, the document and elements, and checks the
 * committed file is what the wrappers of the runtime give. Set `UPDATE_GOLDENS` to rewrite it, after a version bump of the wrappers.
 */
class EventListenersTest {
	@Test
	fun theListenersMatchTheEventsOfTheWrappers() {
		val project = Path.of("..").toAbsolutePath().normalize()
		val version = VERSION.find(project.resolve("runtime/module.yaml").readText())!!.groupValues[1]
		val artifact = "org/jetbrains/kotlin-wrappers/kotlin-browser-js/$version/kotlin-browser-js-$version-sources.jar"
		val jar = defaultToolchainCache().resolve(".m2.cache/$artifact")
		assumeTrue(jar.exists(), "No sources of the wrappers at $jar")

		val file = project.resolve("runtime/src@js/dom/Listeners.kt")
		val generated = listeners(jar, version)
		if (System.getenv("UPDATE_GOLDENS") != null) {
			file.parent.createDirectories()
			file.writeText(generated)
		}
		assertEquals(generated, file.readText(), "$file differs, set UPDATE_GOLDENS to write the new output")
	}

	private fun listeners(jar: Path, version: String): String = ZipFile(jar.toFile()).use { zip ->
		val imports = sortedSetOf("io.github.ayfri.lithe.addListener")
		val functions = TARGETS.flatMap { path ->
			val code = zip.getInputStream(zip.getEntry("webMain/${path.replace('.', '/')}.kt")).reader().readText()
			val ownPackage = path.substringBeforeLast('.')
			val receiver = path.substringAfterLast('.')
			imports += path
			val written = IMPORT.findAll(code).map { it.groupValues[1] }.associateBy { it.substringAfterLast('.') }
			val events = EVENT.findAll(code).filter { it.groupValues[1] == receiver }.toList()
			assertEquals(DECLARATION.findAll(code).count(), events.size, "$path declares events in a form the generator doesn't read")
			events.map { match ->
				val (_, type, name) = match.destructured
				for (used in TYPE_NAME.findAll(type).map { it.value }) {
					val imported = written[used] ?: "$ownPackage.$used".takeIf { zip.getEntry("webMain/${ownPackage.replace('.', '/')}/$used.kt") != null }
					if (imported != null) imports += imported
				}
				"fun $receiver.on$name(handler: ($type) -> Unit) = addListener(\"$name\", handler)"
			}.sorted()
		}
		buildString {
			append("/*\n")
			append(" * Generated from kotlin-browser $version by `EventListenersTest` of the builder, which rewrites it with `UPDATE_GOLDENS` set.\n")
			append(" * `window.onkeydown { }` listens until what is running goes, see `addListener`. The `onkeydown` property of the wrappers\n")
			append(" * stays: an assignment sets it, a block calls these functions.\n")
			append(" */\n")
			append("@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)\n\n")
			append("package io.github.ayfri.lithe.dom\n\n")
			for (import in imports) append("import ").append(import).append('\n')
			for (function in functions) append('\n').append(function).append('\n')
		}
	}

	private companion object {
		val TARGETS = listOf("web.window.Window", "web.dom.Document", "web.dom.Element", "web.html.HTMLElement")
		val VERSION = Regex("kotlin-wrappers:kotlin-browser:([\\w.\\-]+)")
		val IMPORT = Regex("^import ([\\w.]+)$", RegexOption.MULTILINE)
		val DECLARATION = Regex("^inline val <C : \\w+> C\\.\\w+Event:", RegexOption.MULTILINE)
		val EVENT = Regex(
			"^inline val <C : (\\w+)> C\\.\\w+Event: EventInstance<(.+), C, [\\w.]+>\\s+get\\(\\) = EventInstance\\(this, \"(\\w+)\"\\)",
			RegexOption.MULTILINE,
		)
		val TYPE_NAME = Regex("\\b[A-Z]\\w*")
	}
}

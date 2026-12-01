@file:OptIn(ExperimentalBuildToolsApi::class, ExperimentalCompilerArgument::class, ExperimentalPathApi::class)

package website.api

import io.github.ayfri.lithe.compiler.LitheSource
import io.github.ayfri.lithe.compiler.SourceMap
import org.jetbrains.kotlin.buildtools.api.CompilationResult
import org.jetbrains.kotlin.buildtools.api.ExperimentalBuildToolsApi
import org.jetbrains.kotlin.buildtools.api.KotlinLogger
import org.jetbrains.kotlin.buildtools.api.KotlinToolchains
import org.jetbrains.kotlin.buildtools.api.SharedApiClassesClassLoader
import org.jetbrains.kotlin.buildtools.api.arguments.CommonJsAndWasmArguments
import org.jetbrains.kotlin.buildtools.api.arguments.CommonJsAndWasmCompilerLinkingArguments
import org.jetbrains.kotlin.buildtools.api.arguments.ExperimentalCompilerArgument
import org.jetbrains.kotlin.buildtools.api.arguments.JsCompilerLinkingArguments
import org.jetbrains.kotlin.buildtools.api.arguments.enums.JsEcmaVersion
import org.jetbrains.kotlin.buildtools.api.arguments.enums.JsMainCallMode
import org.jetbrains.kotlin.buildtools.api.arguments.enums.JsModuleKind
import org.jetbrains.kotlin.buildtools.api.js.JsPlatformToolchain
import website.model.Problem
import java.net.URLClassLoader
import java.nio.file.Path
import java.util.concurrent.locks.ReentrantLock
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteRecursively
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.readText
import kotlin.io.path.writeText

/** What a build of the playground gives: the linked [script], null when it failed, and the [problems] of the Kotlin compiler, placed in the `.lithe` file. */
class PlaygroundOutput(val script: String?, val problems: List<Problem>)

/**
 * Compiles the browser Kotlin of a playground component and links it with the Lithe runtime into one ES module, with the Kotlin compiler loaded in this
 * JVM through the Build Tools API. The compiler and the klibs come from the folder `build/playground` of the working directory, which the Gradle task
 * `playgroundFiles` writes, or the folder `LITHE_PLAYGROUND` names.
 *
 * The compiler never runs the code it compiles, so a build is safe to do for anyone: the visitor's browser runs the script, in a sandboxed frame. Static
 * rendering would run it on the server, which is why the playground doesn't render on the JVM.
 *
 * The compiler keeps state between the compile and the link of a build in one folder, so builds run one at a time: [build] returns null while one runs.
 */
object PlaygroundBuild {
	private val root = Path.of(System.getenv("LITHE_PLAYGROUND") ?: "build/playground").toAbsolutePath()
	private val work = root.resolve("work")
	private val lane = ReentrantLock()

	private val klibs by lazy { root.resolve("klibs").listDirectoryEntries("*.klib") }

	/** The API classes are the ones of this class loader, the implementation and its own Kotlin standard library come from the compiler folder. */
	private val toolchains by lazy {
		val jars = root.resolve("compiler").listDirectoryEntries("*.jar").map { it.toUri().toURL() }.toTypedArray()
		KotlinToolchains.loadImplementation(URLClassLoader(jars, SharedApiClassesClassLoader()))
	}
	private val session by lazy { toolchains.createBuildSession() }
	private val policy by lazy { toolchains.createInProcessExecutionPolicy() }
	private val js by lazy { toolchains.getToolchain(JsPlatformToolchain::class.java) }

	val available get() = root.resolve("compiler").exists() && root.resolve("klibs").exists()

	/** Builds [code], the browser Kotlin of [source] compiled with source maps, [map] being its map. */
	fun build(source: LitheSource, code: String, map: SourceMap): PlaygroundOutput? {
		if (!lane.tryLock()) return null
		try {
			work.deleteRecursively()
			val sources = work.resolve("src").createDirectories()
			val component = sources.resolve("App.lithe.kt").apply { writeText(code) }
			/** An empty root is rendered from scratch, what the server would have rendered is built by the browser. */
			val main = sources.resolve("main.kt").apply { writeText(MAIN) }
			val log = StringBuilder()
			val klib = work.resolve("klib")
			val out = work.resolve("out")
			val built = compile(listOf(component, main), klib, log) && link(klib.resolve("playground.klib"), out, log)
			return PlaygroundOutput(if (built) out.resolve("playground.mjs").readText() else null, problems(log, source, map))
		} finally {
			lane.unlock()
		}
	}

	private fun compile(sources: List<Path>, destination: Path, log: StringBuilder): Boolean {
		val arguments = js.jsKlibCompilationOperationBuilder(sources, destination)
		arguments.compilerArguments[CommonJsAndWasmArguments.X_IR_MODULE_NAME] = "playground"
		arguments.compilerArguments[CommonJsAndWasmArguments.IR_OUTPUT_NAME] = "playground"
		arguments.compilerArguments[CommonJsAndWasmArguments.LIBRARIES] = klibs
		return session.executeOperation(arguments.build(), policy, Messages(log)) == CompilationResult.COMPILATION_SUCCESS
	}

	/** The whole program in one file without the dead code, which a frame loads inline: the per-module output would need a module per library. */
	private fun link(klib: Path, destination: Path, log: StringBuilder): Boolean {
		val arguments = js.jsLinkingOperationBuilder(klib, destination)
		arguments.compilerArguments[CommonJsAndWasmArguments.IR_OUTPUT_NAME] = "playground"
		arguments.compilerArguments[CommonJsAndWasmArguments.LIBRARIES] = klibs
		arguments.compilerArguments[JsCompilerLinkingArguments.MODULE_KIND] = JsModuleKind.ES
		arguments.compilerArguments[JsCompilerLinkingArguments.TARGET] = JsEcmaVersion.ES2015
		arguments.compilerArguments[CommonJsAndWasmCompilerLinkingArguments.MAIN] = JsMainCallMode.CALL
		arguments.compilerArguments[JsCompilerLinkingArguments.X_ES_LONG_AS_BIGINT] = true
		arguments.compilerArguments[CommonJsAndWasmCompilerLinkingArguments.X_IR_DCE] = true
		return session.executeOperation(arguments.build(), policy, Messages(log)) == CompilationResult.COMPILATION_SUCCESS
	}

	/** The messages of the Kotlin compiler, each placed in the `.lithe` file when it names a place of the component. */
	private fun problems(log: StringBuilder, source: LitheSource, map: SourceMap): List<Problem> = log.lines().filter { it.isNotBlank() }.map { line ->
		val warning = line.startsWith(WARNING)
		val text = line.removePrefix(WARNING)
		val place = PLACE.find(text)
		val message = (if (place == null) text else text.substring(place.range.last + 1)).trim().removePrefix(":").trim()
		val position = place?.let { map.position(it.groupValues[1].toInt(), it.groupValues[2].toInt()) }
		val offset = position?.let { source.offset(it.line, it.column) } ?: 0
		Problem(offset, offset, position?.line ?: 1, position?.column ?: 1, message, warning)
	}

	/** The offset of the 1-based [line] and [column]. */
	private fun LitheSource.offset(line: Int, column: Int): Int {
		var start = 0
		repeat(line - 1) { start = text.indexOf('\n', start) + 1 }
		return (start + column - 1).coerceIn(0, text.length)
	}

	private class Messages(private val log: StringBuilder) : KotlinLogger {
		override val isDebugEnabled = false

		override fun error(msg: String, throwable: Throwable?) {
			log.appendLine(msg)
		}

		override fun warn(msg: String, throwable: Throwable?) {
			log.appendLine("$WARNING$msg")
		}

		override fun info(msg: String) {}

		override fun debug(msg: String) {}

		override fun lifecycle(msg: String) {}
	}

	private const val WARNING = "warning: "

	/** A place in the generated file of the component, as the Kotlin compiler writes it. */
	private val PLACE = Regex("file:\\S*App\\.lithe\\.kt:(\\d+):(\\d+)")

	private val MAIN = """
		import io.github.ayfri.lithe.hydrate
		import web.dom.document

		fun main() {
			hydrate(document.querySelector("#app")!!) { App() }
		}
	""".trimIndent()
}

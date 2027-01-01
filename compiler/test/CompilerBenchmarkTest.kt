package io.github.ayfri.lithe.compiler

import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.measureTime

/** Times the compiler on every component of the examples, and on one large generated component, with `LITHE_BENCH` set. */
class CompilerBenchmarkTest {
	private val project = listOf(".", "..").map(::File).first { it.resolve("examples").isDirectory }

	/** The constants and states of the Kotlin files, see `LitheModules`. */
	private val constants: Set<String>
	private val states: StateDeclarations

	init {
		val files = project.resolve("examples").walk().filter { it.extension == "kt" }.map { it.readText() }.toList()
		constants = files.flatMap { code -> Regex("const\\s+val\\s+(\\w+)").findAll(code).map { it.groupValues[1] } }.toSet()
		states = files.fold(StateDeclarations()) { found, code -> found + stateDeclarations(code) }
	}

	/** Every component of the examples with the options of its own example, which hold its other components and their rest props. */
	private val examples = project.resolve("examples").walk().filter { it.isDirectory && it.name == "src" }.sortedBy { it.path }.flatMap { src ->
		val sources = src.walk().filter { it.extension == "lithe" }.sortedBy { it.path }
			.map { LitheSource("src/${it.relativeTo(src).invariantSeparatorsPath}", it.readText()) }.toList()
		val options = CompileOptions(constants, states = states, components = componentIndex(sources))
		sources.map { it to options }
	}.toList()

	/** 300 sections with a script of 300 declarations, text, expressions, blocks, bindings and a style block. */
	private val large = LitheSource(
		"src/Large.lithe",
		buildString {
			append("<script kotlin>\n")
			repeat(300) { append("\tvar value$it by state($it)\n\tval double$it by derived { value$it * 2 }\n") }
			append("</script>\n\n")
			repeat(300) {
				append(
					"""
					<section id="s$it" class={"card", "on" on (value$it > 0)}>
						<h2>Section $it: {double$it} of {value$it} &amp; more text to read through, with a few words</h2>
						<input aria-label="Value $it" oninput { value$it++ }>
						@if (value$it > 10) {
							<p>Large</p>
						} @else {
							<ul>
								@for (item in 0..<value$it, key = item) {
									<li title="Item {item}">{item}</li>
								}
							</ul>
						}
						<p class="note">A static paragraph with <strong>some</strong> <em>inline</em> markup.</p>
					</section>
					""".trimIndent(),
				)
				append('\n')
			}
			append("<style>\n.card { padding: 1rem; }\nh2 { margin: ${'$'}{value1}px; }\n.note { color: gray; }\n</style>\n")
		},
	)

	private fun measure(name: String, runs: Int, sources: List<Pair<LitheSource, CompileOptions>>) {
		val times = List(runs * 2) {
			measureTime {
				for ((source, options) in sources) compile(source, options).let { assertTrue(it.component != null, "${source.path}: ${it.diagnostics}") }
			}.inWholeMicroseconds / 1000.0
		}.drop(runs).sorted()
		val characters = sources.sumOf { it.first.content.length }
		println("Compile $name, $characters chars: median ${times[times.size / 2]} ms, p10 ${times[times.size / 10]} ms, p90 ${times[times.size * 9 / 10]} ms")
	}

	@Test
	fun compileExamplesAndALargeComponent() {
		assumeTrue(System.getenv("LITHE_BENCH") != null, "Set LITHE_BENCH to run the benchmarks")
		measure("${examples.size} example components", 300, examples)
		measure("a large component", 20, listOf(large to CompileOptions(constants, states = states)))
	}
}

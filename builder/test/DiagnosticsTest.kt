package io.github.ayfri.lithe.builder

import io.github.ayfri.lithe.compiler.CompileOptions
import io.github.ayfri.lithe.compiler.LitheSource
import io.github.ayfri.lithe.compiler.compile
import kotlin.test.Test
import kotlin.test.assertEquals

class DiagnosticsTest {
	@Test
	fun errorsOfTheKotlinCompilerPointAtTheComponent() {
		val source = LitheSource("src/ui/Keys.lithe", "<p>\n\tKeys: {nope}\n</p>")
		val component = compile(source, CompileOptions(sourceMaps = true)).component!!
		val lines = component.jvm.lines()
		val line = lines.indexOfFirst { "nope" in it }
		val place = "${line + 1}:${lines[line].indexOf("nope") + 1}"
		val path = "generated/jvm/app/ui/Keys.lithe.kt"
		val generated = mapOf(path to Generated("app/src/ui/Keys.lithe", component.jvmMap!!))

		/** A project folder that is itself called `generated`, and a file that no component gave. */
		val log = "compile lithe: 3 ms\nfile:///C:/generated/jvm/build/lithe/app/$path:$place Unresolved reference 'nope'.\n" +
			"file:///C:/build/lithe/app/src/Other.kt:1:2 Unresolved reference 'x'."
		assertEquals(
			"compile lithe: 3 ms\napp/src/ui/Keys.lithe:2:9: Unresolved reference 'nope'.\nfile:///C:/build/lithe/app/src/Other.kt:1:2 Unresolved reference 'x'.",
			mapToSources(log, generated),
		)
	}
}

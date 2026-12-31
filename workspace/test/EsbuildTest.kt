package io.github.ayfri.lithe.workspace

import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class EsbuildTest {
	@Test
	fun onlyAnUnusedPropertyObjectIsRemoved() {
		val unused = "  getLocalDelegateReference('a', KMutableProperty0, true);\n"
		val kept = "function getLocalDelegateReference(name, superType, mutable) {}\n" +
			"  return a.get(null, getLocalDelegateReference('a', KProperty0, false));\n"
		assertEquals("function read(a) {\n}\n$kept", stripUnusedReferences("function read(a) {\n$unused}\n$kept"))
	}

	@Test
	fun theAccessorsOfDelegatedVariablesAreInlined() {
		fun getter(name: String) = "function $name(\$count) {\n" +
			"  // Inline function 'io.github.ayfri.lithe.Signal.getValue' call\n" +
			"  return \$count.a1();\n}\n"
		val setter = "function App\$lambda_0(\$count, _set) {\n" +
			"  // Inline function 'io.github.ayfri.lithe.State.setValue' call\n" +
			"  \$count.b1(_set);\n  return Unit\$instance;\n}\n"
		/** Passed around as a value too, so the function stays beside the call that is inlined. */
		val used = getter("App\$lambda_1")
		val linked = getter("App\$lambda") + setter + used +
			"App\$lambda_0(count, App\$lambda(count) + 1 | 0);\nApp\$lambda_1(other);\nrun(App\$lambda_1);\n"
		assertEquals("${used}count.b1(count.a1() + 1 | 0);\nother.a1();\nrun(App\$lambda_1);\n", stripUnusedReferences(linked))
	}

	@Test
	fun aTarEntryIsReadPastThePaddedOnesBeforeIt() {
		val archive = ByteArrayOutputStream()
		for ((name, content) in listOf("package/README.md" to "x".repeat(700), "package/bin/esbuild" to "binary")) {
			val header = ByteArray(512)
			name.encodeToByteArray().copyInto(header)
			content.length.toString(8).padStart(11, '0').encodeToByteArray().copyInto(header, 124)
			archive.write(header)
			archive.write(content.encodeToByteArray())
			archive.write(ByteArray((512 - content.length % 512) % 512))
		}
		archive.write(ByteArray(1024))
		val bytes = archive.toByteArray()
		assertContentEquals("binary".encodeToByteArray(), tarEntry(bytes.inputStream(), "package/bin/esbuild"))
		assertFailsWith<IllegalStateException> { tarEntry(bytes.inputStream(), "package/none") }
	}
}

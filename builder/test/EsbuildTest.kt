package io.github.ayfri.lithe.builder

import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class EsbuildTest {
	private fun polyfills(vararg names: String) = names.joinToString("", "//region block: polyfills\n", "//endregion\n") {
		"if (typeof $it === 'undefined') {\n  $it = null;\n}\n"
	}

	@Test
	fun theKnownPolyfillsAreRemoved() {
		assertEquals("main();\n", stripPolyfills(polyfills("Math.imul", "Array.prototype.fill") + "main();\n"))
		assertEquals("main();\n", stripPolyfills("main();\n"))
	}

	@Test
	fun anUnknownPolyfillFailsTheBuild() {
		val failure = assertFailsWith<IllegalStateException> { stripPolyfills(polyfills("Math.imul", "Array.prototype.at")) }
		assertEquals("The linked module has polyfills the build doesn't know: Array.prototype.at", failure.message)
	}

	@Test
	fun onlyAnUnusedPropertyObjectIsRemoved() {
		val unused = "  getLocalDelegateReference('a', KMutableProperty0, true);\n"
		val kept = "function getLocalDelegateReference(name, superType, mutable) {}\n" +
			"  return a.get(null, getLocalDelegateReference('a', KProperty0, false));\n"
		assertEquals("function read(a) {\n}\n$kept", stripUnusedReferences("function read(a) {\n$unused}\n$kept"))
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

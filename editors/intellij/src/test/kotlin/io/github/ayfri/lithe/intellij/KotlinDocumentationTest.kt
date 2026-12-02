package io.github.ayfri.lithe.intellij

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class KotlinDocumentationTest {
	@Test
	fun theSignatureStopsAtTheBodyOrTheInitializer() {
		assertEquals("fun load(key: String): Int", signatureOf("fun load(key: String): Int { return 1 }"))
		assertEquals("val size: Int", signatureOf("val size: Int = 3"))
		assertEquals("fun <T : Comparable<T>> List<T>.top(): T", signatureOf("fun <T : Comparable<T>> List<T>.top(): T = max()"))
	}

	@Test
	fun aDefaultValueOrALambdaInTheParametersStaysInTheSignature() {
		assertEquals("fun f(a: Int = 1, b: String = \"x = y {\")", signatureOf("fun f(a: Int = 1, b: String = \"x = y {\") { }"))
		assertEquals("class Box(val size: Int = 1)", signatureOf("class Box(val size: Int = 1) { fun grow() = Unit }"))
		assertEquals("fun on(cb: () -> Unit = {})", signatureOf("fun on(cb: () -> Unit = {}) = cb()"))
	}

	@Test
	fun aDeclarationWithoutABodyIsItsFirstLine() {
		assertEquals("val name: String", signatureOf("val name: String\nval other: Int"))
	}
}

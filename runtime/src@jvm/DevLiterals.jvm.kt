package io.github.ayfri.lithe

import java.io.DataInputStream
import java.io.File

/** Reads the [devLiterals] the build wrote in [file]: a count of components, then for each its name and its values, every string with its byte length. */
fun loadDevLiterals(file: String) = DataInputStream(File(file).inputStream().buffered()).use { input ->
	fun string() = input.readNBytes(input.readInt()).decodeToString()
	repeat(input.readInt()) {
		val component = string()
		setDevLiterals(component, Array(input.readInt()) { string() })
	}
}

package io.github.ayfri.lithe.compiler

/**
 * Kotlin can't smart cast a delegated name, so an `@if` that checks one (`x != null`, `x is T`, joined with `&&`) redeclares it with the checked type in
 * the branch, and the `@else` branches do the same for `x == null` and `x !is T`. [value] is the expression the new declaration reads.
 */
internal data class Narrowing(val name: String, val value: String) {
	companion object {
		private val NOT_NULL = Regex("([A-Za-z_]\\w*)\\s*!=\\s*null")
		private val IS = Regex("([A-Za-z_]\\w*)\\s+is\\s+([\\w.]+(?:<[^&|]*>)?\\??)")
		private val IS_NULL = Regex("([A-Za-z_]\\w*)\\s*==\\s*null")
		private val IS_NOT = Regex("([A-Za-z_]\\w*)\\s*!is\\s+([\\w.]+(?:<[^&|]*>)?\\??)")

		/** What holds inside a branch whose [condition] is true. */
		fun whenTrue(condition: String, names: Set<String>): List<Narrowing> =
			if ("||" in condition) emptyList() else condition.split("&&").mapNotNull { checked(it.trim(), NOT_NULL, IS, names) }

		/** What holds once [condition] was false. */
		fun whenFalse(condition: String, names: Set<String>) = listOfNotNull(checked(condition.trim(), IS_NULL, IS_NOT, names))

		/** The narrowing of one [check] of a delegated name, written like [nullCheck] or [typeCheck]. */
		private fun checked(check: String, nullCheck: Regex, typeCheck: Regex, names: Set<String>): Narrowing? {
			val narrowing = nullCheck.matchEntire(check)?.let { Narrowing(it.groupValues[1], "${it.groupValues[1]}!!") }
				?: typeCheck.matchEntire(check)?.let { Narrowing(it.groupValues[1], "${it.groupValues[1]} as ${it.groupValues[2]}") }
			return narrowing?.takeIf { it.name in names }
		}
	}
}

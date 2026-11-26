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
		fun whenTrue(condition: String, names: Set<String>): List<Narrowing> {
			if ("||" in condition) return emptyList()
			return condition.split("&&").mapNotNull { part ->
				val check = part.trim()
				NOT_NULL.matchEntire(check)?.let { Narrowing(it.groupValues[1], "${it.groupValues[1]}!!") }
					?: IS.matchEntire(check)?.let { Narrowing(it.groupValues[1], "${it.groupValues[1]} as ${it.groupValues[2]}") }
			}.filter { it.name in names }
		}

		/** What holds once [condition] was false. */
		fun whenFalse(condition: String, names: Set<String>): List<Narrowing> {
			val check = condition.trim()
			val narrowing = IS_NULL.matchEntire(check)?.let { Narrowing(it.groupValues[1], "${it.groupValues[1]}!!") }
				?: IS_NOT.matchEntire(check)?.let { Narrowing(it.groupValues[1], "${it.groupValues[1]} as ${it.groupValues[2]}") }
			return listOfNotNull(narrowing?.takeIf { it.name in names })
		}
	}
}

/**
 * The rows of `benchmarks/table`, generated the same way from the same seed so every page renders the same ones. The module can't depend on that one,
 * because both hold an `App` component.
 */
package bench

data class Row(val id: Int, val label: String)

private val ADJECTIVES = "pretty large big small tall short long handsome plain quaint clean elegant easy angry crazy helpful mushy odd unsightly".split(' ')
private val COLOURS = "red yellow blue green pink brown purple brown white black orange".split(' ')
private val NOUNS = "table chair house bbq desk car pony cookie sandwich burger pizza mouse keyboard".split(' ')

private var nextId = 1
private var seed = 20261126.0

/** Computes with doubles, exact here, because Kotlin/JS makes an object per `Long`. */
private fun random(bound: Int): Int {
	seed = seed * 48271 % 2147483647
	return (seed % bound).toInt()
}

fun buildRows(count: Int) = List(count) {
	Row(nextId++, "${ADJECTIVES[random(ADJECTIVES.size)]} ${COLOURS[random(COLOURS.size)]} ${NOUNS[random(NOUNS.size)]}")
}

fun <T> List<T>.swapped(first: Int, second: Int): List<T> =
	if (size <= second) this else toMutableList().also {
		it[first] = this[second]
		it[second] = this[first]
	}

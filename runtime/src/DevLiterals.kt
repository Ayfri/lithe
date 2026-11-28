package io.github.ayfri.lithe

private val tables = HashMap<String, Array<String>>()

/**
 * The texts and attribute values of the markup of [component] in a development build, whose Kotlin reads them here: an edit of them alone then compiles
 * nothing. A production build writes them in its code and calls none of this.
 */
fun devLiterals(component: String): Array<String> = tables.getValue(component)

/** Gives [devLiterals] the table of a component, which both entry points of a development build do before they render. */
fun setDevLiterals(component: String, values: Array<String>) {
	tables[component] = values
}

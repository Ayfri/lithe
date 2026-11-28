package io.github.ayfri.lithe

import web.dom.document

/** Reads the [devLiterals] the build wrote in the page, a JSON object of the values of each component, in the script of id `lithe-literals`. */
fun loadDevLiterals() {
	val tables = JSON.parse<dynamic>(document.querySelector("#lithe-literals")!!.textContent!!)
	for (component in js("Object").keys(tables).unsafeCast<Array<String>>()) setDevLiterals(component, tables[component].unsafeCast<Array<String>>())
}

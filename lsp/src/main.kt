package io.github.ayfri.lithe.lsp

import kotlin.system.exitProcess

/** The language server of `.lithe` files, which speaks the language server protocol over stdio. Arguments such as `--stdio` change nothing. */
fun main() {
	val protocol = System.out
	/** Anything a library prints would corrupt the protocol, so it goes to the error stream. */
	System.setOut(System.err)
	exitProcess(LanguageServer(System.`in`, protocol).serve())
}

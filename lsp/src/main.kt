package io.github.ayfri.lithe.lsp

import io.github.ayfri.lithe.compiler.editor.WebDocumentation
import java.nio.file.Path
import kotlin.system.exitProcess

/** The language server of `.lithe` files, which speaks the language server protocol over stdio. Arguments such as `--stdio` change nothing. */
fun main() {
	val protocol = System.out
	/** Anything a library prints would corrupt the protocol, so it goes to the error stream. */
	System.setOut(System.err)
	val server = LanguageServer(System.`in`, protocol) { client ->
		client.ideHome?.let { IdeDocumentation.of(Path.of(it)) } ?: IdeDocumentation.ofParentProcess()
			?: StandardLibrary.downloaded()?.let(::LibraryDocumentation) ?: WebDocumentation.None
	}
	exitProcess(server.serve())
}

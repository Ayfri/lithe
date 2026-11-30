package website.components

import androidx.compose.runtime.Composable
import io.github.ayfri.lithe.compose.Lithe

/** A code block of a Markdown page, which the handler of `build.gradle.kts` writes: the Lithe component [Code] in a composition. */
@Composable
fun CodeBlock(language: String, code: String) {
	Lithe({ classes("code-host") }) { Code(code = { code }, language = { language }) }
}

package website.components

import androidx.compose.runtime.Composable
import io.github.ayfri.lithe.compose.Lithe

/**
 * A code block of a Markdown page, which the handler of `build.gradle.kts` writes: the Lithe component [Code] in a composition. [label] is what follows
 * the language in the info string of the fence, a file name such as `resources/vercel.json`, shown in place of the name of the language.
 */
@Composable
fun CodeBlock(language: String, code: String, label: String? = null) {
	Lithe({ classes("code-host") }) { Code(code = { code }, language = { language }, label = { label }) }
}

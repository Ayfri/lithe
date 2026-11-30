package io.github.ayfri.lithe.kobweb

import androidx.compose.runtime.Composable
import com.varabyte.kobweb.core.AppGlobals
import com.varabyte.kobweb.core.init.InitKobwebContext
import com.varabyte.kobweb.core.isExporting
import io.github.ayfri.lithe.Ui
import io.github.ayfri.lithe.compose.Lithe
import kotlinx.serialization.json.Json

/** The settings of the Lithe pages of a Kobweb site, which an `@InitKobweb` function changes with [lithe]. */
class LitheKobweb internal constructor() {
	/** Whether `kobweb export` writes the content of a page whose `<page />` doesn't say, see [LithePage]. */
	var prerender = true

	/** What [apiData] decodes with, the one the server encodes with when they need to agree on more than the defaults. */
	var json: Json = Json
}

internal val settings = LitheKobweb()

/** Changes the settings of the Lithe pages of the site: `@InitKobweb fun init(ctx: InitKobwebContext) = ctx.lithe { prerender = false }`. */
@Suppress("UnusedReceiverParameter")
fun InitKobwebContext.lithe(configure: LitheKobweb.() -> Unit) = settings.configure()

/**
 * A Lithe component as the content of a Kobweb page: `@Page @Composable fun DocsPage() = LithePage { Docs() }`, which a `.lithe` file of the package
 * `pages` gets written. When [prerender] is false, or null while [lithe] set `prerender = false`, `kobweb export` writes the page without its content,
 * which the browser builds: for content that differs per visitor, so the HTML holds none of it.
 */
@Composable
fun LithePage(prerender: Boolean? = null, content: context(Ui) () -> Unit) {
	if (AppGlobals.isExporting && !(prerender ?: settings.prerender)) return
	Lithe(content = content)
}

package website.api

import com.varabyte.kobweb.api.Api
import com.varabyte.kobweb.api.ApiContext
import website.model.Tip

private val sentence = Regex("""(?<=[.!?])\s+""")

/** `GET /api/tip?n=`: a section of the pages about components picked by `n`, the same one for the same `n`, so a page shows another by asking another `n`. */
@Api
fun tip(ctx: ApiContext) {
	val sections = Documentation.sections.filter { it.page.group == "Components" && it.anchor.isNotEmpty() && it.prose.length > 120 }
	val n = ctx.req.params["n"]?.toIntOrNull() ?: 0
	val section = sections[Math.floorMod(n * 7919 + 13, sections.size)]
	val text = sentence.split(section.prose).fold("") { text, next -> if (text.length > 200) text else "$text $next".trim() }
	ctx.respond(Tip(section.page.title, section.heading, section.href, text))
}

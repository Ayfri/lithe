package website.api

import com.varabyte.kobweb.api.Api
import com.varabyte.kobweb.api.ApiContext

/** `GET /api/tips`: the sections worth a quote, which a page picks from. `DocsIndex` also writes them as a file of the site, so a static site has them. */
@Api
fun tips(ctx: ApiContext) = ctx.respond(Documentation.tips)

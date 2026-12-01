package website.api

import com.varabyte.kobweb.api.Api
import com.varabyte.kobweb.api.ApiContext

/** `GET /api/figures`: every table of `docs/benchmarks.md`, which the build copies into the server. `DocsIndex` also writes it as a file of the site. */
@Api
fun figures(ctx: ApiContext) = ctx.respond(Documentation.figures)

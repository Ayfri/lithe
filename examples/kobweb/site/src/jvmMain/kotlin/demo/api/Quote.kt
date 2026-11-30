package demo.api

import com.varabyte.kobweb.api.Api
import com.varabyte.kobweb.api.ApiContext
import com.varabyte.kobweb.api.http.bodyOf

/** The route `/api/quote`, which the page `/quote` reads with `apiData`. */
@Api
fun quote(ctx: ApiContext) {
	ctx.res.body = bodyOf("""{"text":"Simplicity is prerequisite for reliability.","author":"Edsger W. Dijkstra"}""")
}

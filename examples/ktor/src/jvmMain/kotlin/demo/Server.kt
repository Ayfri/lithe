package demo

import demo.pages.Home
import demo.pages.NotFound
import demo.pages.PostPage
import io.github.ayfri.lithe.ktor.Lithe
import io.github.ayfri.lithe.ktor.respondLithe
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.path
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing

/** The port comes from `PORT`, which container hosts set. */
fun main() {
	embeddedServer(CIO, port = System.getenv("PORT")?.toInt() ?: 8080, module = Application::module).start(wait = true)
}

/**
 * `suspend`, the type of a Ktor module: Ktor reloads a module in development mode by the name of its function, and the reference to a function that
 * isn't `suspend` is a lambda that adapts it, without that name, which Ktor would run again from the classes of the start.
 */
suspend fun Application.module() {
	/** `index.html` of the resources is the page every route renders into. */
	install(Lithe) { preloadLinks = true }
	routing {
		get("/") {
			val likes = Posts.likes()
			call.respondLithe { Home(posts = { Posts.all }, likes = { likes }) }
		}
		get("/posts/{slug}") {
			val post = Posts.find(call.parameters["slug"]!!)
			if (post == null) call.respondLithe(HttpStatusCode.NotFound) { NotFound(path = { call.request.path() }) }
			else call.respondLithe { PostPage(post = { post }, likes = { Posts.likes(post.slug) }, related = { { Posts.related(post.slug) } }) }
		}
		post("/api/posts/{slug}/like") {
			val likes = Posts.like(call.parameters["slug"]!!) ?: return@post call.respond(HttpStatusCode.NotFound)
			call.respondText("$likes")
		}
	}
}

import io.github.ayfri.lithe.ktor.Lithe
import io.github.ayfri.lithe.ktor.respondLithe
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.routing.get
import io.ktor.server.routing.routing

fun main(args: Array<String>) {
	embeddedServer(CIO, port = args[0].toInt(), host = "127.0.0.1", module = Application::module).start(wait = true)
}

suspend fun Application.module() {
	install(Lithe)
	routing {
		get("/") { call.respondLithe { App() } }
	}
}

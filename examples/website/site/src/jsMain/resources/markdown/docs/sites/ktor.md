# Ktor

A [Ktor](https://ktor.io) server renders Lithe pages on each request: a route reads its data, gives it to a component as props, and answers with the HTML
of the page. The browser then hydrates only the components that need it, the [islands](/docs/sites/islands) of the page, so a page where nothing can change
ships no JavaScript. Ktor owns the routes, the API and everything else a server does, which makes it the way to a site with several pages, data that differs
per request and real server rendering.

`examples/ktor` is a small blog with the complete build files, a good starting point to copy: pages rendered per request, a like button that posts to an
API route of the same server, and a 404 page.

## Setup

A Ktor site is a Kotlin Multiplatform Gradle project with a `jvm` target, the server, and a `js` target, the client. The Gradle plugin
`io.github.ayfri.lithe` compiles the `.lithe` files of `src/commonMain/kotlin`, and of the other source folders of `commonMain`, for both, and bundles the
client into the resources of the server. The [editors](/docs/tooling/editors) read the components of `src/commonMain/kotlin` only.
`settings.gradle.kts` maps the id of the plugin to its module, as [Kobweb](/docs/sites/kobweb#settings) shows.

The `ktor` library and this mode of the plugin are on Maven Central from version **0.1.1**.

```kotlin build.gradle.kts
plugins {
	kotlin("multiplatform") version "2.5.0"
	id("io.github.ayfri.lithe") version "{{lithe.version}}"
}

kotlin {
	jvm {
		compilerOptions.jvmTarget = JvmTarget.JVM_17
	}
	js {
		browser()
		binaries.executable()
	}

	sourceSets {
		commonMain.dependencies {
			implementation("io.github.ayfri.lithe:runtime:{{lithe.version}}")
		}
		jvmMain.dependencies {
			implementation("io.github.ayfri.lithe:ktor:{{lithe.version}}")
			implementation("io.ktor:ktor-server-cio:3.6.2")
		}
	}
}

/** `./gradlew run` builds the server and its client, then serves the site. */
tasks.register<JavaExec>("run") {
	val main = kotlin.jvm().compilations.getByName("main")
	classpath(main.output.allOutputs, main.runtimeDependencyFiles)
	mainClass = "demo.ServerKt"
	/** Ktor's development mode, which reloads the site on a change: see Development. */
	systemProperty("io.ktor.development", providers.gradleProperty("io.ktor.development").map { it != "false" }.getOrElse(false))
}
```

The project compiles with the Kotlin version of Lithe, 2.5.0, and its JVM classes target Java 17 or newer, since the components inline functions of the
runtime, which is compiled for Java 17. A Kobweb site isn't a server project of this kind, even though it has a `jvm` target.

## Pages

`install(Lithe)` reads the page template, `index.html` among the resources of the server, and `call.respondLithe { }` answers a route with a component
rendered into it. The template has `{{lithe.app}}` where the page goes, and the end of its `<head>` gets the [`<head>` blocks](/docs/components/head) of
the components, which replace its own title and meta elements of the same names.

```kotlin
fun main() {
	embeddedServer(CIO, port = 8080, module = Application::module).start(wait = true)
}

suspend fun Application.module() {
	install(Lithe)
	routing {
		get("/") {
			call.respondLithe { Home(posts = Posts.all) }
		}
		get("/posts/{slug}") {
			val post = Posts.find(call.parameters["slug"]!!)
			if (post == null) call.respondLithe(HttpStatusCode.NotFound) { NotFound() }
			else call.respondLithe { PostPage(post = post) }
		}
	}
}
```

```html
<!doctype html>
<html lang="en">
<head>
	<meta charset="utf-8">
	<title>My site</title>
</head>
<body>{{lithe.app}}</body>
</html>
```

The data of a page is plain Kotlin in its route, the database, a session or the request itself, given to the component as props: there is no loader to
write and no API route to call while rendering. A component of the server calls another like in any `.lithe` file, so a layout is a component whose
[children](/docs/components/children) are the page.

- A prop left out, or given `null` when it can't hold it, takes its default: `Home(theme = call.request.cookies["theme"])`.
- A `@Markup` prop takes a block: `Layout(children = { PostPage(post = post) })`.
- Inside a Kotlin function of your own, declare it `context(_: Ui) fun ServerPage.feed() { }`, or the components take functions there,
  `PostPage(post = { post })`, as they do in the browser.

> **Warning:** a `state` declared at the top level of a `.kt` file lives as long as the server and is **shared by every visitor**, so nothing personal goes
> there: what one request writes in it shows in the pages of the others. Give the data of a request to the page as props from its route, and keep the state of
> a visitor inside a component, whose script runs again for each render.

| Setting                  | Effect                                                                                   |
|--------------------------|------------------------------------------------------------------------------------------|
| `template = "page.html"` | The resource the pages render into, `index.html` by default.                             |
| `path = "/assets"`       | Where the stylesheet and the client are served, `/lithe` by default.                     |
| `preloadLinks = true`    | Loads the page of a link [before the click](#links-loaded-before-the-click).             |

## Slow data

An [`@await`](/docs/components/async) in a page waits for its value on the server, and the browser doesn't run it again. Without a `@pending` the page
waits too. With one, the page is sent at once with the pending block in place, and the content follows **in the same answer** when it is ready:

```html
<script kotlin>
	prop val post: Post
	prop val related: suspend () -> List<Post>
</script>

<h1>{post.title}</h1>
@await (val posts = related()) {
	@for (next in posts, key = next.slug) {
		<a href="/posts/{next.slug}">{next.title}</a>
	}
} @pending {
	<p>Looking for related posts…</p>
}
```

```kotlin
call.respondLithe {
	PostPage(
		post = post,
		related = { Posts.related(post.slug) },
	)
}
```

With a list that takes 800 ms, the post of `examples/ktor` shows after **76 ms** instead of 805 ms (medians of 12 loads, Chrome 159, 2027-01-01).

- Several ones load at the same time and show in the order they end. The page first waits for 50 ms in all, so a quick value comes with it and its
  pending block never flashes.
- The status and the `<head>` leave with the page, so a `<head>` block in a late content is left out, and a failure can't change the status: the
  `@catch` shows, or nothing without one, and the error is in the log of the application.
- The islands hydrate once the whole page is there.
- A short inline script puts each content in place. A content security policy allows it with one hash, which the console of the browser gives.
- What has to be read without JavaScript, by a crawler for instance, goes without `@pending`.
- An `@await` inside a `@try`, an `<svg>`, or an island that is given markup always holds the page.
- Ktor's `Compression` leaves these pages alone, since it would hold them until their end.

## Islands

Every component that needs the browser, because it listens to an event, binds a value or waits for one, can be an island of any page, since any route can
render it. The page holds it between two comments with the props its parent gave, as for a [static site](/docs/sites/islands), and the client hydrates it
with them: plain types cost nothing, other types go through kotlinx.serialization. A page whose root component needs the browser is one island, the whole
page, so the props its route gives cross too.

A page links the stylesheet of the components that the server code names, and of what they render, and the client only when it holds an island. Both
are served with a name that changes with their content, so the browser keeps them for good.

```html
<script kotlin>
	prop val likes: Int

	var count by state(likes)
</script>

<button type="button" onclick { count++ }>Like {count}</button>
```

The client is linked with the flags of a [site build](/docs/reference/optimizations) and minified by the same esbuild, so it has the same size: the like
button of `examples/ktor` gives 25,111 bytes, 8,246 with Brotli, against 25,107 and 8,234 for the same island in a site build (2026-12-31).

## Kept values

`window.query` and `document.cookie` start from the values of the request, so the HTML already has the right theme or the results of `?q=kotlin`, with no
flash and no wait for the client:

```html
<script kotlin>
	import web.dom.document
	import web.window.window

	var theme by document.cookie("theme", "dark")
	val search by window.query("q", "")
</script>

<section class={theme}>Results for {search}</section>
```

Safari forgets a cookie written by the page after 7 days. One that has to last longer is written by a route of the server, with
`call.response.cookies.append`.

`localStorage` and `sessionStorage` stay in the browser, so the server renders their default. See
[all of them](/docs/components/state#kept-values).

## Routes

Ktor owns the routes, so every move loads its page: a link, back and forward, [`navigate(to)`](/docs/sites/routing#moving) and a write of
`window.route()` ask the server again, since nothing outside the islands renders after a move that stays in the page. An island reads the path of its page
from `window.route()`, which also follows a `history.pushState` of its own, without a load.

### Links loaded before the click

With `install(Lithe) { preloadLinks = true }`, the browser loads the page of a link once the pointer rests on it, without JavaScript, through
[speculation rules](https://developer.mozilla.org/docs/Web/API/Speculation_Rules_API). On a server that answers in 300 ms, the next page paints 116 ms after
the click instead of 328 ms (medians of 12 clicks, Chrome 159). Chrome and Edge do it, a browser
without these rules loads the page at the click.

It is off by default because a `GET` route that changes something, such as `/logout`, would run on a hover. `rel="nofollow"` leaves a link out, and so does
`download`. Such a request has the header `Sec-Purpose: prefetch`, which a count of visits should skip.

## Development

Ktor's development mode reloads the application when its classes or resources change, and Lithe reloads the open pages with it. Gradle builds again on
each change in a second terminal:

```shell
./gradlew -t jvmMainClasses "-Pio.ktor.development"
./gradlew run "-Pio.ktor.development"
```

With `io.ktor.development`, the Gradle plugin takes the client from the development link, which skips the minification of the production one, and the
pages ask the server twice a second which instance of the application answers, which is also what makes Ktor look for changes. A page reloads once a new
instance answers twice in a row, since a build writes its classes over a few seconds. The quotes keep PowerShell from splitting the property at its dots.

| Edit of `examples/ktor`                    | From the save to the page reloaded with it |
|--------------------------------------------|-------------------------------------------:|
| The markup of a component of the server    |                                     1.14 s |
| The markup of an island, with its client   |                                     2.63 s |
| A `<style>` block                          |                                     1.23 s |

Medians of 10 edits, 2026-12-04, on the machine of the [performance page](/docs/reference/performance). With the production link, the island takes
5.08 s.

- Make the module a `suspend fun`. Ktor reloads a module by its function name, and Kotlin wraps a reference to a function that isn't `suspend` in a lambda
  without that name, so Ktor would keep running the old module.
- A test of `testApplication` runs in development mode too, so its pages get the reload script: `serverConfig { developmentMode = false }` leaves it out.
- On Windows, a mapped network drive that doesn't answer stalls a Gradle build for about 20 s at times: disconnecting the drive avoids it.

## Deploying

The server goes in a container image, which every host of a JVM runs, Vercel and Cloudflare included ([the hosts](/docs/sites/deploy#ktor)). It reads its
port from `PORT`, which hosts set:

```kotlin Server.kt
embeddedServer(CIO, port = System.getenv("PORT")?.toInt() ?: 8080, module = Application::module).start(wait = true)
```

A task puts the jars of the server, its client included, and of its libraries in one folder:

```kotlin build.gradle.kts
tasks.register<Sync>("installServer") {
	from(tasks.named("jvmJar"), kotlin.jvm().compilations.getByName("main").runtimeDependencyFiles)
	into(layout.buildDirectory.dir("server"))
}
```

The image copies that folder and runs it on Java 17 or newer. `./gradlew installServer` runs before `docker build`, since the Lithe modules come from the
local Maven repository until their release:

```dockerfile Dockerfile
FROM eclipse-temurin:25-jre
COPY build/server /server
ENV PORT=8080
EXPOSE 8080
CMD ["java", "-cp", "/server/*", "demo.ServerKt"]
```

`examples/ktor` has the three.

## How it differs from Kobweb

| | Ktor | Kobweb |
|-|------|--------|
| Rendering | On the JVM for each request, then hydrated | In a headless browser at export, then built again by the client |
| Data | Props from the route | `apiData` of an `@Api` route, fetched by the page |
| JavaScript | Only for the islands of a page, none for a static one | The Kobweb and Compose bundle on every page |
| Routes | Ktor routes, with their parameters | The files of `pages` |

## Limits

- The props of an island are written in the page, so a route gives an island only what the visitor may see.
- A render that waits on an `@await` blocks a thread while it waits, so `respondLithe` renders on the `IO` dispatcher of kotlinx.coroutines, not on the
  threads that serve requests.
- The [dev server](/docs/sites/dev-server) doesn't serve a Ktor project, Ktor's [development mode](#development) reloads it. A reload builds the classes
  with Gradle, so it takes seconds where the dev server takes 193 ms for a text of the markup, and the page loses its state.
- The components of a Kotlin Multiplatform library are compiled for both platforms, but a server only hydrates the islands of its own components: the
  entry points, `LitheComponents` and the `main` of the client, are written for a project whose `js` target has `binaries.executable()`, or that has none.
- `<page />` is for Kobweb sites only, a Ktor server owns its routes.

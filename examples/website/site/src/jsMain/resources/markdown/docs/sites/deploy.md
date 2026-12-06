# Deploying

What a site needs depends on where its pages are rendered:

| Site | What to deploy | Where |
|------|----------------|-------|
| [Static site](/docs/sites/static-sites) | The files of `build/lithe/<module>/dist` | Any static host: Vercel, Cloudflare, Netlify, GitHub Pages, nginx |
| [Kobweb](/docs/sites/kobweb) | The files `kobweb export --layout static` writes in `.kobweb/site` | The same hosts |
| [Ktor](/docs/sites/ktor) | A JVM server | A host that runs a container: Dokploy, Fly.io, Render, Railway, Vercel, Cloudflare Containers |

## Static sites

Build the site, then upload the folder:

```shell
./kotlin run -m cli -- app
```

The files of `resources/` are copied into `dist`, so a configuration file a host reads from the site goes there. Two things every host needs:

- **Every route answers with `index.html`.** A route loaded on its own, `/blog/hello` reloaded, gets the page of the app, whose client shows the route. The
  files that exist, `app.mjs` included, are served as they are.
- **The site sits at the root of its domain.** The page loads `/app.css` and `/app.mjs`, so a site under a path, like a GitHub project page at
  `user.github.io/repo/`, isn't possible yet. A subdomain or a custom domain works.

The commands below use `npx`. `bunx` runs the same tools and usually starts faster, since Bun fetches and caches packages faster than npm, and
`pnpm dlx` does the same with the store of pnpm: `bunx vercel deploy ...`, `pnpm dlx wrangler deploy`.

`app.css` and `app.mjs` keep their names from one build to the next, so a host must not cache them for good: the hosts below make the browser check them
on each load by default, a request answered with `304` when nothing changed. Keep that default.

### Vercel

`resources/vercel.json`:

```json
{
	"rewrites": [{ "source": "/(.*)", "destination": "/index.html" }]
}
```

Vercel's build machines have no JDK, so the site is built first, then the folder is deployed with the [Vercel CLI](https://vercel.com/docs/cli/deploy):

```shell
npx vercel deploy build/lithe/app/dist --prod
```

In a CI job, the same two commands run with a `VERCEL_TOKEN`.

### Cloudflare Workers

A Worker serves the folder as [static assets](https://developers.cloudflare.com/workers/static-assets/routing/single-page-application/), without any
code. The configuration sits at the root of the project, not in `resources/`:

```json
// wrangler.jsonc
{
	"name": "my-site",
	"compatibility_date": "2026-12-01",
	"assets": {
		"directory": "./build/lithe/app/dist",
		"not_found_handling": "single-page-application"
	}
}
```

```shell
npx wrangler deploy
```

### Netlify

```text
# resources/_redirects
/*  /index.html  200
```

```shell
npx netlify deploy --dir build/lithe/app/dist --prod
```

A file that exists wins over the rule, so `app.mjs` is served as it is.

### GitHub Pages

GitHub Pages has no rewrite rule. A copy of the built `index.html` named `404.html`, made after the build with `cp dist/index.html dist/404.html`,
answers every other path with the page, with a `404` status: visitors see the route, but search engines don't index it. The site needs a custom domain or the `user.github.io` repository, since a project page sits under a
path. The `actions/upload-pages-artifact` and `actions/deploy-pages` actions publish the folder from a workflow.

### Your own server

nginx answers every route with the page with `try_files $uri /index.html;`. [Dokploy](https://dokploy.com) serves a static folder the same way.

## Kobweb

`kobweb export --layout static` writes every page as an HTML file in `.kobweb/site`, which the hosts above serve as they are, see the
[Kobweb documentation](https://kobweb.varabyte.com/docs). On Vercel, `"cleanUrls": true` in `vercel.json` serves `/about` from `about.html`.

## Ktor

A Ktor server renders each request on the JVM. Vercel Functions and Cloudflare Workers don't run a JVM, but both run a container image, like the other
hosts of this kind, so the server goes in an image.

The server reads its port from `PORT`, which hosts set:

```kotlin
embeddedServer(CIO, port = System.getenv("PORT")?.toInt() ?: 8080, module = Application::module).start(wait = true)
```

A task of `build.gradle.kts` puts the jars of the server, its client included, and of its libraries in one folder:

```kotlin
tasks.register<Sync>("installServer") {
	from(tasks.named("jvmJar"), kotlin.jvm().compilations.getByName("main").runtimeDependencyFiles)
	into(layout.buildDirectory.dir("server"))
}
```

The image copies that folder and runs it on Java 17 or newer. `./gradlew installServer` runs before `docker build`, since the Lithe modules come from the
local Maven repository until their release:

```dockerfile
FROM eclipse-temurin:25-jre
COPY build/server /server
ENV PORT=8080
EXPOSE 8080
CMD ["java", "-cp", "/server/*", "demo.ServerKt"]
```

`examples/ktor` has the three. Then each host takes the image:

| Host | How |
|------|-----|
| Dokploy, Fly.io, Render, Railway | They build the `Dockerfile` of the repository, or run an image pushed to a registry. |
| Vercel | The [Container runtime](https://vercel.com/docs/functions/runtimes/container), in beta, runs a `Dockerfile` at the root of the project and sends it every route. Set `PORT` to `8080` in the settings of the project, since Vercel sends traffic to port 80 by default. An instance without traffic for 5 minutes stops, so the next request waits for the JVM to start. |
| Cloudflare | [Containers](https://developers.cloudflare.com/containers/) run the image behind a Worker, which declares the container and forwards the requests to it. |

## Limits

- Only `/` of a static site is rendered at build time: another route loaded on its own shows once the client runs, so its content isn't in the HTML for
  search engines. A Kobweb or Ktor site renders every route.
- A site under a path of its domain isn't possible yet.

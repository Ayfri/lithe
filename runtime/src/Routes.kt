package io.github.ayfri.lithe

/**
 * The values of the `:name` segments of [pattern] in [path], or null when [path] isn't one of the URLs of [pattern]:
 * `matchRoute("/blog/:slug", "/blog/a")?.get("slug")` is `a`, and a pattern without segments to capture gives a result too when it matches. A `*` as the
 * last segment takes the rest of the path as `*`. Empty segments and trailing slashes count for nothing, and a captured value is decoded, so `%20` is a
 * space.
 *
 * ```html
 * <script kotlin>
 * 	import io.github.ayfri.lithe.matchRoute
 * 	import web.window.window
 *
 * 	var path by window.route()
 * </script>
 *
 * @if (val post = matchRoute("/blog/:slug", path)) {
 * 	<h1>Post {post["slug"]}</h1>
 * } @else if (matchRoute("/", path) != null) {
 * 	<h1>Home</h1>
 * } @else {
 * 	<h1>Not found</h1>
 * }
 * ```
 *
 * See [Matching](https://lithe.ayfri.com/docs/sites/routing#matching).
 *
 * @param pattern the route, with `:name` segments to capture and an optional last `*`.
 * @param path the path to test, usually the one of `window.route()`.
 * @return the captured values, read by name, or null when [path] doesn't match.
 */
fun matchRoute(pattern: String, path: String): RouteParams? {
	val wanted = segments(pattern)
	val given = segments(path)
	val values = RouteParams()
	for (index in wanted.indices) {
		val segment = wanted[index]
		if (segment == "*" && index == wanted.size - 1) {
			values["*"] = restOf(given, index)
			return values
		}
		if (index >= given.size) return null
		val actual = given[index]
		if (segment.startsWith(':')) values[segment.substring(1)] = percentDecode(actual)
		/** The browser gives an encoded path, so `/à-propos` arrives as `/%C3%A0-propos`, and a pattern may be written either way. */
		else if (segment != actual && segment != percentDecode(actual)) return null
	}
	return values.takeIf { given.size == wanted.size }
}

/**
 * What [matchRoute] captured from a path, read by name: `params["slug"]`, and `params["*"]` for the rest of the path. It isn't a `Map`, which would put the
 * hash maps of Kotlin in the client.
 */
class RouteParams internal constructor() {
	private var names = emptyArray<String>()
	private var values = emptyArray<String>()

	/** The value captured as [name], null when the pattern has no such name. */
	operator fun get(name: String): String? {
		/** From the end, so a name the pattern has twice gives its last value. */
		for (index in names.lastIndex downTo 0) if (names[index] == name) return values[index]
		return null
	}

	internal operator fun set(name: String, value: String) {
		names += name
		values += value
	}
}

/** The non-empty segments of [path]. */
internal expect fun segments(path: String): Array<String>

/** The segments from [from] on, decoded and joined with `/`. */
internal expect fun restOf(segments: Array<String>, from: Int): String

/** [text] with its runs of `%xx` read as UTF-8 bytes, a `%` that doesn't start one stays. */
internal expect fun percentDecode(text: String): String

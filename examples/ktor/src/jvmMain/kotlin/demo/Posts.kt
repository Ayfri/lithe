package demo

import demo.model.Post
import kotlinx.coroutines.delay
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.milliseconds

/** The posts of the blog and their likes, kept in memory where a real server would use a database. */
object Posts {
	val all = listOf(
		Post(
			"server-rendering", "Rendered on each request", "Ktor runs the components on the JVM for every request.",
			listOf(
				"Each route renders a component with the data it reads, so the page is complete HTML before any JavaScript runs.",
				"A component that never changes ships no JavaScript at all.",
			),
		),
		Post(
			"islands", "Islands of the page", "Only the components that need the browser are hydrated.",
			listOf(
				"The like button listens to clicks, so it is an island: the browser hydrates it with the props the server gave it.",
				"The layout, the titles and the text around it stay plain HTML.",
			),
		),
	)

	private val likes = ConcurrentHashMap(all.associate { it.slug to 0 })

	/** What to read after the post [slug], as slow as a search in a database can be. */
	suspend fun related(slug: String): List<Post> {
		delay(800.milliseconds)
		return all.filter { it.slug != slug }
	}

	fun find(slug: String) = all.find { it.slug == slug }

	fun likes(): Map<String, Int> = likes.toMap()

	fun likes(slug: String) = likes.getValue(slug)

	/** The likes of the post [slug] after one more, or null when there is no such post. */
	fun like(slug: String): Int? = likes.computeIfPresent(slug) { _, count -> count + 1 }
}

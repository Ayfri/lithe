package io.github.ayfri.lithe

/**
 * The components of a project that renders its pages on a server, which the Gradle plugin `io.github.ayfri.lithe` generates as the class
 * `LitheComponents` and lists for `java.util.ServiceLoader`. Every component that needs the browser is one of the [islands], with the function that writes
 * its props, since any route can render it, and [stylesheet] holds the scoped styles of every component.
 */
interface SiteComponents {
	val islands: Map<String, (IslandProps) -> Unit>
	val stylesheet: String
}

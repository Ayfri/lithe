package io.github.ayfri.lithe.builder

import java.nio.file.Files
import java.nio.file.Path

private val COORDINATE = Regex("""([\w.\-]+):([\w.\-]+):([\w.\-]+)(?: -> ([\w.\-]+))?""")
private const val TREE_DRAWING = "│├╰─ "

/**
 * The libraries of a module, from the output of `kotlin show dependencies`: every `group:artifact:version` it prints, at the version it resolved to
 * (`old -> resolved`), that has a file with the [extension] (`klib` or `jar`) in the Maven-layout [mavenCache] of the toolchain. Anything else in the tree
 * (artifacts of another platform, other lines that look like coordinates) has none there and is skipped.
 *
 * The compiler links every library it is given, and the klibs of JS do not list their own dependencies, so a library that is not needed can only be left
 * out here: the artifacts named in [excluded] and everything below them in the tree are skipped.
 */
internal fun librariesOf(dependencyTree: String, mavenCache: Path, extension: String, excluded: Set<String> = emptySet()): List<Path> {
	/** Depth of the excluded node whose subtree is being skipped, -1 outside of one. */
	var skipped = -1
	return dependencyTree.lineSequence().filter { it.isNotBlank() }.flatMap { line ->
		val depth = line.indexOfFirst { it !in TREE_DRAWING }
		if (depth > skipped && skipped >= 0) return@flatMap emptySequence()
		skipped = -1
		val found = COORDINATE.findAll(line).toList()
		if (found.any { it.groupValues[2] in excluded }) skipped = depth
		found.asSequence().filter { it.groupValues[2] !in excluded }
	}.map { match ->
		val (group, artifact, version, resolved) = match.destructured
		val actual = resolved.ifEmpty { version }
		mavenCache.resolve("${group.replace('.', '/')}/$artifact/$actual/$artifact-$actual.$extension")
	}.filter(Files::isRegularFile).distinct().toList()
}

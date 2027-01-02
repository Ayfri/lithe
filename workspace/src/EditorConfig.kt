package io.github.ayfri.lithe.workspace

import java.nio.file.FileSystems
import java.nio.file.Path
import java.nio.file.PathMatcher
import kotlin.io.path.isRegularFile
import kotlin.io.path.readLines

/**
 * The warnings that the `.editorconfig` files above a `.lithe` file leave out, the one place that a site build, Gradle and the editors all find from the file
 * alone:
 *
 * ```ini
 * [*.lithe]
 * lithe_suppress = unused-prop, click-without-keyboard
 * ```
 *
 * As for any property, the closest file that sets it wins, then its last section that matches, and `root = true` ends the search. Each folder is read once.
 */
class EditorConfigs {
	private class Section(val matcher: PathMatcher, val suppressed: Set<String>)

	private class Config(val root: Boolean, val sections: List<Section>)

	private val configs = HashMap<Path, Config?>()

	@Synchronized
	fun suppressed(file: Path): Set<String> {
		for (folder in generateSequence(file.toAbsolutePath().normalize().parent) { it.parent }) {
			val config = configs.getOrPut(folder) { read(folder) } ?: continue
			config.sections.lastOrNull { it.matcher.matches(folder.relativize(file.toAbsolutePath().normalize())) }?.let { return it.suppressed }
			if (config.root) break
		}
		return emptySet()
	}

	private fun read(folder: Path): Config? {
		val file = folder.resolve(".editorconfig").takeIf { it.isRegularFile() } ?: return null
		var root = false
		var glob: String? = null
		val sections = ArrayList<Section>()
		for (line in file.readLines().map { it.trim() }) {
			if (line.startsWith('[') && line.endsWith(']')) {
				glob = line.substring(1, line.length - 1)
				continue
			}
			val name = line.substringBefore('=').trim().lowercase()
			val value = line.substringAfter('=', "").trim()
			if (glob == null && name == "root") root = value.equals("true", ignoreCase = true)
			if (glob == null || name != "lithe_suppress") continue
			sections += Section(matcher(glob), value.split(',').map { it.trim() }.filterTo(HashSet()) { it.isNotEmpty() && it != "unset" })
		}
		return Config(root, sections)
	}

	/** A glob without a `/` is the one of a name, in any folder. Java wants one more folder for a leading `**`, which means none here too. */
	private fun matcher(glob: String): PathMatcher {
		val pattern = if ('/' in glob) glob.removePrefix("/") else "**/$glob"
		val patterns = listOf(pattern, pattern.removePrefix("**/")).distinct().map { FileSystems.getDefault().getPathMatcher("glob:$it") }
		return PathMatcher { path -> patterns.any { it.matches(path) } }
	}
}

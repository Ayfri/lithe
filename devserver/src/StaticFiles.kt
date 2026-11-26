package io.github.ayfri.lithe.devserver

import java.nio.file.FileSystemException
import java.nio.file.InvalidPathException
import java.nio.file.Path
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile

/** Maps URL paths to files under [roots], the first root that has the file wins. */
class StaticFiles(roots: List<Path>) {
	private val roots = roots.map { it.toAbsolutePath().normalize() }

	/** Null when no root has the file. [urlPath] is user input: `..`, absolute paths, backslashes, symlinks and NUL never escape a root. */
	fun resolve(urlPath: String) = roots.firstNotNullOfOrNull { resolveIn(it, urlPath) }

	private fun resolveIn(root: Path, urlPath: String): Path? = try {
		val file = root.resolve(urlPath.removePrefix("/")).normalize()
		if (!file.startsWith(root)) null
		else {
			val target = if (file.isDirectory()) file.resolve("index.html") else file
			/** The root is resolved per request because it does not exist before the first build. */
			target.toRealPath().takeIf { it.startsWith(root.toRealPath()) && it.isRegularFile() }
		}
	} catch (_: InvalidPathException) {
		null
	} catch (_: FileSystemException) {
		null
	}
}

/**
 * Browsers check the MIME type of module scripts strictly, so `.js` and `.mjs` are both `text/javascript` (RFC 9239). `Files.probeContentType` is not used
 * because on Windows it reads the registry and differs per machine.
 */
internal fun contentType(fileName: String): String {
	val type = when (fileName.substringAfterLast('.', "").lowercase()) {
		"html", "htm" -> "text/html"
		"css" -> "text/css"
		"js", "mjs" -> "text/javascript"
		"txt" -> "text/plain"
		"map", "json" -> "application/json"
		"webmanifest" -> "application/manifest+json"
		"xml" -> "application/xml"
		"svg" -> "image/svg+xml"
		"png" -> "image/png"
		"jpg", "jpeg" -> "image/jpeg"
		"gif" -> "image/gif"
		"webp" -> "image/webp"
		"avif" -> "image/avif"
		"ico" -> "image/x-icon"
		"woff" -> "font/woff"
		"woff2" -> "font/woff2"
		"ttf" -> "font/ttf"
		"otf" -> "font/otf"
		else -> return "application/octet-stream"
	}
	return if (type.startsWith("text/")) "$type; charset=utf-8" else type
}

package io.github.ayfri.lithe.workspace

import java.io.InputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.Base64
import java.util.zip.GZIPInputStream
import kotlin.concurrent.thread
import kotlin.io.path.outputStream
import kotlin.io.path.readText

/**
 * Minifies the linked client with esbuild. The native binary of the pinned [VERSION] is downloaded from the npm registry into [cache] and checked against
 * the checksum the registry publishes, so a site build needs neither Node nor Bun, and neither does the Gradle plugin, which minifies the client of a server
 * with it.
 */
class Esbuild(private val cache: BuildCache) {
	private val platform = platform()

	/** Changes with everything that changes the minified output. */
	val key = contentKey { add(VERSION, FLAGS, UNUSED_DELEGATE_REFERENCE.pattern, DELEGATE_ACCESSOR.pattern, ACCESSOR_CALL.pattern) }

	context(log: StringBuilder)
	fun minify(input: Path, output: Path): Boolean {
		val binary = binary() ?: return false
		val source = stripUnusedReferences(input.readText()).toByteArray()
		/** esbuild resolves the imports of what it reads on its input from its working directory, the folder of a link of one file per module. */
		val process = ProcessBuilder(listOf("$binary", "--outfile=$output") + FLAGS).directory(input.parent.toFile()).redirectErrorStream(true).start()
		/** Written from another thread: esbuild reporting an error before it read everything would block both sides. */
		val writer = thread { val _ = runCatching { process.outputStream.use { it.write(source) } } }
		val messages = process.inputReader(Charsets.UTF_8).readText()
		writer.join()
		log.append(messages)
		return process.waitFor() == 0
	}

	context(log: StringBuilder)
	private fun binary(): Path? {
		val name = if (platform.startsWith("win32")) "esbuild.exe" else "esbuild"
		val folder = cache.folder("esbuild", contentKey { add(VERSION, platform) }, valid = { Files.isExecutable(it.resolve(name)) }) { folder ->
			val url = "https://registry.npmjs.org/@esbuild/$platform/-/$platform-$VERSION.tgz"
			/** Not closed: a client is `AutoCloseable` from Java 21, and the Gradle plugin runs on 17. */
			val response = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build()
				.send(HttpRequest.newBuilder(URI(url)).build(), HttpResponse.BodyHandlers.ofByteArray())
			check(response.statusCode() == 200) { "Downloading $url failed with status ${response.statusCode()}" }
			val checksum = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-512").digest(response.body()))
			check(checksum == CHECKSUMS.getValue(platform)) { "$url doesn't match the checksum of esbuild $VERSION" }
			val binary = folder.resolve(name)
			val entry = if (name.endsWith(".exe")) "package/$name" else "package/bin/$name"
			binary.outputStream().use { out -> out.write(tarEntry(GZIPInputStream(response.body().inputStream()), entry)) }
			binary.toFile().setExecutable(true)
		}
		if (folder == null) log.appendLine("esbuild $VERSION could not be installed")
		return folder?.resolve(name)
	}

	companion object {
		const val VERSION = "0.28.2"

		/**
		 * `_k$` is the suffix Kotlin gives the members it renames. Its numbered fields (`_1`) keep their names, because the same pattern matches data
		 * keys like `address_line_1`, which a component reads from JSON. `--bundle` makes esbuild tree shake.
		 */
		private val FLAGS = listOf(
			"--bundle", "--format=esm", "--minify", "--target=es2022", "--mangle-props=_k\\$$", "--legal-comments=none", "--charset=utf8", "--log-level=warning",
		)

		/** The `integrity` of `@esbuild/<platform>` in the npm registry, without its `sha512-` prefix. */
		private val CHECKSUMS = mapOf(
			"darwin-arm64" to "n4KqkOQrraxHJcgjM1RvwbigfQKIKJVpM7xp+KsxiyUSrRdIXnt73VhrPAx0fV44hgfmIVKjxMN9J1t5jySVkw==",
			"darwin-x64" to "uq6suIWYP37qzGddBKPw5QEQPi6HiLGsO7UmkpfyaYNQ3D+rN6w6WfwH+nuqcGXWvawGwxOEroO4YGnFh95azw==",
			"linux-arm64" to "pW4AC0P3it8c7do9MVM4p51FzHzdM/TZrerurgRcHJ2WTa1VQ1CIq18xncfpBJw4ojkiZZrKW2yIBWBP92j6Ug==",
			"linux-x64" to "4xTZr1FUmSoQW4XIWmit3tzQrUTZM+N3P0XV8xROKYF50XfI7xeO90+1bZvNwxIufQ9hDQVRJH5YhgPVF8A/HQ==",
			"win32-arm64" to "PIhhEkE9uPBleRBrQEJpUn7MBnibZzbGzYWPmY3x+YoVg/95zbjB4CxPPOQ8l5tYYM4mMaCthF8/1DIfBQQyWQ==",
			"win32-x64" to "5ebpxr3nWMzrL/rnUI755Jkuee0bHL/Gq0WTF9lvcpv73wAp5eu8MfBUgWK9bhWvZjj7yX8etf/8tI8Ney695g==",
		)

		/** The npm name of this platform. */
		private fun platform(): String {
			val os = System.getProperty("os.name")
			val system = if (os.startsWith("Windows")) "win32" else if (os.startsWith("Mac")) "darwin" else "linux"
			return when (val arch = System.getProperty("os.arch")) {
				"amd64", "x86_64" -> "$system-x64"
				"aarch64", "arm64" -> "$system-arm64"
				else -> error("esbuild $VERSION isn't pinned for the architecture $arch")
			}
		}
	}
}

/** A statement that builds the property object of a delegated local variable and leaves it unused, as an inline `getValue` that ignores it does. */
private val UNUSED_DELEGATE_REFERENCE = Regex("(?m)^\\s*getLocalDelegateReference\\('[^'\\n]*', [\\w$]+, (?:true|false)\\);\n")

/**
 * The function Kotlin writes for each read and write of a local `by` variable of Lithe, `function App$lambda(count) { return count.n3(); }`, which
 * esbuild doesn't inline. Its groups are the name, the member it reads (none when the delegate is the function itself) and the member it writes.
 */
private val DELEGATE_ACCESSOR = Regex(
	"(?m)^function ([\\w$]*\\\$lambda[\\w$]*)\\(([\\w$]+)(?:, ([\\w$]+))?\\) \\{\n" +
		" {2}// Inline function 'io\\.github\\.ayfri\\.lithe\\.(?:\\w+\\.)?(?:getValue|setValue)' call\n" +
		"(?: {2}return \\2(?:\\.([\\w$]+))?\\(\\);| {2}\\2\\.([\\w$]+)\\(\\3\\);\n {2}return Unit\\\$instance;)\n\\}\n",
)

/** A call of an accessor whose delegate is a plain name: the whole of a read, the start of a write, whose value and `)` stay as they are. */
private val ACCESSOR_CALL = Regex("(?<![\\w$.]|function )([\\w$]*\\\$lambda[\\w$]*)\\(([\\w$]+)(\\)|, )")

private val LAMBDA_NAME = Regex("(?<![\\w$.]|function )[\\w$]*\\\$lambda[\\w$]*")

private fun inlineAccessors(code: String): String {
	val accessors = DELEGATE_ACCESSOR.findAll(code).associateBy { it.groupValues[1] }
	if (accessors.isEmpty()) return code
	val inlined = ACCESSOR_CALL.replace(code) { call ->
		val (_, name, delegate, end) = call.groupValues
		val accessor = accessors[name]
		val write = accessor?.groups?.get(5)?.value
		val read = accessor?.groups?.get(4)?.value
		when {
			accessor == null || (end == ")") != (write == null) -> call.value
			write != null -> "$delegate.$write("
			read != null -> "$delegate.$read()"
			else -> "$delegate()"
		}
	}
	val used = LAMBDA_NAME.findAll(inlined).mapTo(HashSet()) { it.value }
	return DELEGATE_ACCESSOR.replace(inlined) { if (it.groupValues[1] in used) it.value else "" }
}

/**
 * The linked module without the unused property objects: a read of a `by` variable then allocates nothing, and a client with no other property reference
 * ships no reflection support. Marking the calls as pure isn't enough, esbuild drops them but keeps the functions they call. The accessors of those
 * variables are inlined, which saves their declarations.
 */
fun stripUnusedReferences(code: String): String = inlineAccessors(UNUSED_DELEGATE_REFERENCE.replace(code, ""))

private const val TAR_BLOCK = 512

/** The content of the file [name] of a tar archive. */
internal fun tarEntry(archive: InputStream, name: String): ByteArray {
	while (true) {
		val header = archive.readNBytes(TAR_BLOCK)
		check(header.size == TAR_BLOCK && header[0] != 0.toByte()) { "No $name in the archive" }
		fun field(from: Int, length: Int) = String(header, from, length, Charsets.US_ASCII).substringBefore('\u0000').trim()
		val size = field(124, 12).toInt(8)
		val content = archive.readNBytes(size)
		if (field(0, 100) == name) return content
		archive.skipNBytes(((TAR_BLOCK - size % TAR_BLOCK) % TAR_BLOCK).toLong())
	}
}

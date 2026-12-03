package io.github.ayfri.lithe.workspace

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.attribute.FileTime
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.readBytes
import kotlin.io.path.setLastModifiedTime
import kotlin.time.Clock
import kotlin.time.toJavaInstant

/** Outputs kept per step, enough to switch between a few versions of the sources without rebuilding. */
private const val KEPT = 8

/**
 * Outputs of build steps in [root], addressed by a hash of their inputs: a step whose inputs were seen before reuses the folder written then, whichever
 * app or process wrote it. An output is written to a staging folder and moved into place, so a build never reads a partial one.
 */
class BuildCache(private val root: Path) {
	/**
	 * The output folder of [step] for the inputs [key], filled by [produce] when there is none or when [valid] rejects it. Null when [produce] fails.
	 */
	fun folder(step: String, key: String, valid: (Path) -> Boolean = { true }, produce: (Path) -> Boolean): Path? {
		val target = root.resolve(step).resolve(key)
		/** Builds running side by side in this process wait for the first one instead of all producing the same output. */
		return synchronized(running.computeIfAbsent(target) { Any() }) { reuseOrProduce(target, valid, produce) }
	}

	private fun reuseOrProduce(target: Path, valid: (Path) -> Boolean, produce: (Path) -> Boolean): Path? {
		if (target.isDirectory()) {
			if (valid(target)) return target.also { it.setLastModifiedTime(FileTime.from(Clock.System.now().toJavaInstant())) }
			target.toFile().deleteRecursively()
		}
		val staging = Files.createTempDirectory(Files.createDirectories(target.parent), STAGING)
		try {
			if (!produce(staging)) return null
			try {
				Files.move(staging, target, ATOMIC_MOVE)
			} catch (e: IOException) {
				/** A parallel build of the same inputs moved its output first. */
				if (!target.exists()) throw e
			}
		} finally {
			staging.toFile().deleteRecursively()
		}
		prune(target.parent)
		return target
	}

	/** A build running side by side prunes too, so an output can go at any moment: each time is read once, and a gone one is the oldest. */
	private fun prune(step: Path) = step.listDirectoryEntries()
		.filterNot { it.fileName.toString().startsWith(STAGING) }
		.map { it.toFile() }
		.map { it to it.lastModified() }
		.sortedByDescending { it.second }
		.drop(KEPT)
		.forEach { it.first.deleteRecursively() }

	private companion object {
		const val STAGING = ".staging-"

		/** One lock per output, shared by every cache of the process. */
		val running = ConcurrentHashMap<Path, Any>()
	}
}

/** Collects the inputs of a build step into the key of its output. */
class ContentHash {
	private val digest = MessageDigest.getInstance("SHA-256")

	fun add(vararg values: Any) {
		for (value in values) {
			digest.update(value.toString().encodeToByteArray())
			/** A separator, so `["ab", "c"]` and `["a", "bc"]` differ. */
			digest.update(0)
		}
	}

	/** The content of [file] under the [name] it counts as. */
	fun file(file: Path, name: Any = file.fileName) {
		val bytes = file.readBytes()
		add(name, bytes.size)
		digest.update(bytes)
	}

	fun hex() = digest.digest().toHexString().take(32)
}

fun contentKey(inputs: ContentHash.() -> Unit) = ContentHash().apply(inputs).hex()

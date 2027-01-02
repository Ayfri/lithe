package io.github.ayfri.lithe.gradle

import org.gradle.api.provider.SetProperty

/** The `lithe { }` block of a build script. */
abstract class LitheExtension {
	internal abstract val suppressed: SetProperty<String>

	/**
	 * Leaves the warnings called [names] out of every component of the project, `suppress("unused-prop")`. Each warning ends with its name. Editors read
	 * it from what the last build wrote.
	 */
	fun suppress(vararg names: String) = suppressed.addAll(*names)
}

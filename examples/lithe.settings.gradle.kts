/**
 * The `litheLibs` version catalog of the Gradle builds of the repository (`litheLibs.runtime`, `litheLibs.plugins.lithe`), at the version
 * `kotlin.module-template.yaml` publishes, so a release writes it in one place. Not `lithe`, which is the block of the plugin in a build script. A build two folders below the root applies it: `apply(from = "../lithe.settings.gradle.kts")`.
 */
dependencyResolutionManagement {
	versionCatalogs {
		create("litheLibs") {
			val template = rootDir.resolve("../../kotlin.module-template.yaml").readText()
			version("lithe", Regex("""publishing:(?:\n.*)*?\n\s+version: (\S+)""").find(template)!!.groupValues[1])
			plugin("lithe", "io.github.ayfri.lithe").versionRef("lithe")
			for ((alias, module) in listOf("runtime" to "runtime", "runtimeCompose" to "runtime-compose", "kobweb" to "kobweb", "compiler" to "compiler", "ktor" to "ktor")) {
				library(alias, "io.github.ayfri.lithe", module).versionRef("lithe")
			}
		}
	}
}

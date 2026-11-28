pluginManagement {
	repositories {
		gradlePluginPortal()
	}
}

dependencyResolutionManagement {
	repositories {
		/** The Lithe modules, which `kotlin publish mavenLocal` puts there. */
		mavenLocal {
			content { includeGroup("io.github.ayfri.lithe") }
		}
		mavenCentral()
		google()
	}
}

rootProject.name = "kobweb"

include(":site")

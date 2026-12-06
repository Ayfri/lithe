pluginManagement {
	repositories {
		/** The Lithe plugin: the code of the repository when `kotlin publish mavenLocal` has put it there, the release of Maven Central otherwise. */
		mavenLocal {
			content { includeGroup("io.github.ayfri.lithe") }
		}
		mavenCentral()
		gradlePluginPortal()
	}
	/** The plugin is published without the marker artifact that maps its id to its module. */
	resolutionStrategy {
		eachPlugin {
			if (requested.id.id == "io.github.ayfri.lithe") useModule("io.github.ayfri.lithe:gradle-plugin:${requested.version}")
		}
	}
}

dependencyResolutionManagement {
	repositories {
		/** The Lithe modules: the code of the repository when `kotlin publish mavenLocal` has put it there, the release of Maven Central otherwise. */
		mavenLocal {
			content { includeGroup("io.github.ayfri.lithe") }
		}
		mavenCentral()
		google()
	}
}

apply(from = "../lithe.settings.gradle.kts")

rootProject.name = "website"

include(":site")

pluginManagement {
	repositories {
		/** The Lithe plugin, which `kotlin publish mavenLocal` puts there. */
		mavenLocal {
			content { includeGroup("io.github.ayfri.lithe") }
		}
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
		/** The Lithe modules, which `kotlin publish mavenLocal` puts there. */
		mavenLocal {
			content { includeGroup("io.github.ayfri.lithe") }
		}
		mavenCentral()
		google()
	}
}

rootProject.name = "website"

include(":site")

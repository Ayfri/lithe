pluginManagement {
	repositories {
		/** The Lithe plugin of the repository, which `./kotlin publish mavenLocal` puts there. */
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
		mavenLocal {
			content { includeGroup("io.github.ayfri.lithe") }
		}
		mavenCentral()
	}
}

apply(from = "../../examples/lithe.settings.gradle.kts")

rootProject.name = "ktor-render"

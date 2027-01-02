import com.varabyte.kobweb.gradle.application.util.configAsKobwebApplication
import kotlinx.html.link

plugins {
	alias(libs.plugins.kotlin.multiplatform)
	alias(libs.plugins.compose.compiler)
	alias(libs.plugins.kobweb.application)
	alias(libs.plugins.kobwebx.markdown)
	/** Compiles the `.lithe` files of `jsMain`: a file of the package `<group>.pages` is a page, and a component without required props a composable. */
	alias(litheLibs.plugins.lithe)
}

/** Kobweb reads the pages of the package `<group>.pages`. */
group = "demo"
version = "1.0-SNAPSHOT"

kobweb {
	app {
		index {
			description = "A Kobweb site that mounts Lithe components."
			head.add { link(rel = "stylesheet", href = "/lithe.css") }
		}
	}
}

kotlin {
	/** The server holds the API routes the pages read with `apiData`. */
	configAsKobwebApplication("kobweb", includeServer = true)

	sourceSets {
		jsMain.dependencies {
			implementation(libs.compose.runtime)
			implementation(libs.compose.html.core)
			implementation(libs.kobweb.core)
			implementation(libs.kobwebx.markdown)
			implementation(litheLibs.kobweb)
			implementation(litheLibs.runtimeCompose)
		}
		jvmMain.dependencies {
			implementation(libs.kobweb.api)
		}
	}
}

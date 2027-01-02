import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
	alias(libs.plugins.kotlin.multiplatform)
	/** Compiles the `.lithe` files of `commonMain` for the server, which renders the pages, and for the browser, which hydrates their islands. */
	alias(litheLibs.plugins.lithe)
}

kotlin {
	jvm {
		/** The JVM classes of Lithe are compiled for Java 17, and the generated components inline their functions. */
		compilerOptions.jvmTarget = JvmTarget.JVM_17
	}
	/** The plugin bundles the production link of this binary into the resources of the server. */
	js {
		browser()
		binaries.executable()
	}

	sourceSets {
		commonMain.dependencies {
			implementation(litheLibs.runtime)
		}
		jvmMain.dependencies {
			implementation(litheLibs.ktor)
			implementation(libs.ktor.server.cio)
			implementation(libs.slf4j.simple)
		}
	}
}

/**
 * Serves the site on port 8080: `./gradlew run`. With `-Pio.ktor.development`, Ktor reloads the application when its classes or resources change and the
 * pages reload with it, while `./gradlew -t jvmMainClasses -Pio.ktor.development` builds them again on each change, the client from its faster
 * development link.
 */
tasks.register<JavaExec>("run") {
	val main = kotlin.jvm().compilations.getByName("main")
	classpath(main.output.allOutputs, main.runtimeDependencyFiles)
	mainClass = "demo.ServerKt"
	systemProperty("io.ktor.development", providers.gradleProperty("io.ktor.development").map { it != "false" }.getOrElse(false))
}

/** The jars of the server, its client included, and of its libraries in `build/server`, which a container image copies and runs with `java -cp`. */
tasks.register<Sync>("installServer") {
	from(tasks.named("jvmJar"), kotlin.jvm().compilations.getByName("main").runtimeDependencyFiles)
	into(layout.buildDirectory.dir("server"))
}

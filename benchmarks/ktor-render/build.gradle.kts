import org.jetbrains.kotlin.gradle.dsl.JvmTarget

/**
 * The table page of `benchmarks/table`, 1,000 rows, rendered by Ktor on each request, which `render.ts` of the harness measures against the server
 * builds of Svelte and Solid. The components and the rows are those of `benchmarks/table`, read from its folders.
 */
plugins {
	kotlin("multiplatform") version "2.5.0"
	id("io.github.ayfri.lithe") version "0.1.0"
}

kotlin {
	jvm {
		compilerOptions.jvmTarget = JvmTarget.JVM_17
	}
	js {
		browser()
		binaries.executable()
	}

	sourceSets {
		commonMain {
			kotlin.srcDir("../table/src")
			dependencies {
				implementation("io.github.ayfri.lithe:runtime:0.1.0")
			}
		}
		jsMain {
			kotlin.srcDir("../table/src@js")
		}
		jvmMain {
			resources.srcDir("../table/resources")
			dependencies {
				implementation("io.github.ayfri.lithe:ktor:0.1.0")
				implementation("io.ktor:ktor-server-cio:3.6.2")
				implementation("org.slf4j:slf4j-nop:2.0.20")
			}
		}
	}
}

/** `build/server.args`, the class path of the server for `java @build/server.args ServerKt <port>`, which the harness stops by its process. */
tasks.register("serverArgs") {
	val main = kotlin.jvm().compilations.getByName("main")
	val classpath = files(main.output.allOutputs, main.runtimeDependencyFiles)
	val file = layout.buildDirectory.file("server.args")
	inputs.files(classpath)
	outputs.file(file)
	doLast {
		file.get().asFile.writeText("-cp \"${classpath.joinToString(File.pathSeparator) { it.absolutePath.replace("\\", "/") }}\"\n")
	}
}

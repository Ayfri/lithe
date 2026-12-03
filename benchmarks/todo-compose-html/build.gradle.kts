import org.jetbrains.kotlin.gradle.dsl.JsModuleKind
import org.jetbrains.kotlin.gradle.targets.js.ir.KotlinJsIrLink

/**
 * The `todo` page of `examples/todo` written with Compose HTML alone, which `build-compose-html.ts` of the harness links with
 * `compileProductionExecutableKotlinJs` and minifies with the esbuild of site builds, so it compares with the client of Lithe on the same steps.
 */
plugins {
	kotlin("multiplatform") version "2.5.0"
	kotlin("plugin.compose") version "2.5.0"
}

kotlin {
	js {
		browser()
		binaries.executable()
		/** The compiler flags of a Lithe site build: ES2020 without polyfills, ES modules. */
		compilerOptions {
			target = "es2020"
			moduleKind = JsModuleKind.MODULE_ES
			freeCompilerArgs.add("-Xgenerate-polyfills=false")
		}
	}

	sourceSets {
		jsMain.dependencies {
			implementation("org.jetbrains.compose.html:html-core:1.13.0")
			implementation("org.jetbrains.compose.runtime:runtime:1.13.0")
		}
	}
}

/** The link flags of a Lithe site build: short member names, inlined lambdas and the advanced optimizations. */
tasks.named<KotlinJsIrLink>("compileProductionExecutableKotlinJs") {
	compilerOptions.freeCompilerArgs.addAll("-Xir-minimized-member-names", "-Xir-generate-inline-anonymous-functions", "-Xenable-advanced-optimizations")
}

import org.jetbrains.changelog.Changelog
import org.jetbrains.changelog.markdownToHTML
import org.jetbrains.intellij.platform.gradle.TestFrameworkType
import org.jetbrains.intellij.platform.gradle.tasks.PrepareSandboxTask
import org.jetbrains.kotlin.gradle.dsl.JvmDefaultMode
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

/**
 * The Kotlin toolchain of the repository can't build an IntelliJ plugin, so this is a Gradle project of its own, next to the VS Code extension. It packages
 * the language server (`lsp`) and the grammar of the extension into the plugin.
 */
plugins {
	kotlin("jvm") version "2.4.21"
	id("org.jetbrains.intellij.platform") version "2.20.1"
	id("org.jetbrains.changelog") version "2.5.0"
}

group = "io.github.ayfri.lithe"
version = providers.gradleProperty("pluginVersion").get()

repositories {
	mavenCentral()
	intellijPlatform { defaultRepositories() }
}

dependencies {
	intellijPlatform {
		intellijIdea(providers.gradleProperty("platformVersion"))
		bundledPlugin("org.jetbrains.plugins.textmate")
		/** Optional at run time, see `lithe-kotlin.xml`: the Kotlin analysis of a script is there where the IDE has the Kotlin plugin. */
		bundledPlugin("org.jetbrains.kotlin")
		testFramework(TestFrameworkType.Platform)
		testFramework(TestFrameworkType.JUnit5)
		/** The Starter launches an IDE with the plugin installed and the Driver drives it, for the tests of `src/testUi` (`./gradlew testUi`). */
		testFramework(TestFrameworkType.Starter, configurationName = "testUiImplementation")
	}
	testImplementation("org.junit.jupiter:junit-jupiter:6.1.3")
	testRuntimeOnly("org.junit.platform:junit-platform-launcher")
	"testUiImplementation"("org.junit.jupiter:junit-jupiter:6.1.3")
	"testUiRuntimeOnly"("org.junit.platform:junit-platform-launcher")
	/** The Starter brings JUnit Vintage along, which needs JUnit 4 on the class path to start. */
	"testUiRuntimeOnly"("junit:junit:4.13.2")
}

/** The IDE 2026.3 runs on Java 25 and bundles Kotlin 2.4, whose standard library is the one the plugin runs on. */
kotlin {
	compilerOptions {
		languageVersion = KotlinVersion.KOTLIN_2_4
		apiVersion = KotlinVersion.KOTLIN_2_4
		/** Without it, every class that implements a platform interface gets forwarding stubs, which the Plugin Verifier reads as uses of deprecated or experimental API. */
		jvmDefault = JvmDefaultMode.NO_COMPATIBILITY
		/**
		 * The Analysis API of the Kotlin plugin marks what a plugin may use, with no promise that it stays: the Plugin Verifier tells when it moves.
		 * `KaSpiExtensionPoint` is the resolve extension that declares the components of a module of the Kotlin toolchain.
		 */
		optIn.addAll(
			"org.jetbrains.kotlin.analysis.api.KaExperimentalApi",
			"org.jetbrains.kotlin.analysis.api.KaIdeApi",
			"org.jetbrains.kotlin.analysis.api.KaPlatformInterface",
			"org.jetbrains.kotlin.analysis.api.KaSpiExtensionPoint",
		)
	}
}

intellijPlatform {
	/** Indexing starts an IDE on every build for the two fields of the settings page, which the search of the settings finds by the title of the page. */
	buildSearchableOptions = false

	pluginConfiguration {
		ideaVersion.sinceBuild = providers.gradleProperty("sinceBuild")
		ideaVersion.untilBuild = provider { null }

		/** The description of the Marketplace is the part of the README between the two markers, and the change notes the section of the version in `CHANGELOG.md`. */
		description = providers.fileContents(layout.projectDirectory.file("README.md")).asText.map {
			val start = "<!-- Plugin description -->"
			val end = "<!-- Plugin description end -->"
			with(it.lines()) {
				if (!containsAll(listOf(start, end))) throw GradleException("Plugin description section not found in README.md:\n$start ... $end")
				subList(indexOf(start) + 1, indexOf(end)).joinToString("\n").let(::markdownToHTML)
			}
		}
		val changelog = project.changelog
		changeNotes = providers.gradleProperty("pluginVersion").map { version ->
			with(changelog) { renderItem((getOrNull(version) ?: getUnreleased()).withHeader(false).withEmptySections(false), Changelog.OutputType.HTML) }
		}
	}
	signing {
		certificateChain = providers.environmentVariable("CERTIFICATE_CHAIN")
		privateKey = providers.environmentVariable("PRIVATE_KEY")
		password = providers.environmentVariable("PRIVATE_KEY_PASSWORD")
	}
	publishing {
		token = providers.environmentVariable("PUBLISH_TOKEN")
	}
	pluginVerification {
		/** `-PverifierIde=<installation folder>` checks against an IDE that is installed, `verifyPlugin` downloads the recommended ones otherwise. */
		ides { providers.gradleProperty("verifierIde").orNull?.let { local(it) } ?: recommended() }
	}
}

changelog {
	groups.empty()
	repositoryUrl = "https://github.com/Ayfri/lithe"
}

val repository = layout.projectDirectory.dir("../..")
val serverJar = repository.file("build/tasks/_lsp_executableJarJvm/lsp-jvm-executable.jar")

val packageServer = tasks.register<Exec>("packageServer") {
	workingDir = repository.asFile
	val wrapper = if (System.getProperty("os.name").startsWith("Windows")) listOf("cmd", "/c", "kotlin.bat") else listOf("./kotlin")
	commandLine(wrapper + listOf("package", "-m", "lsp", "-f", "executable-jar"))
	/** Without its inputs the task only checks that the jar exists, so a change of the server wouldn't reach the plugin. */
	inputs.files(repository.asFileTree.matching { include("lsp/src/**", "compiler/src/**", "workspace/src/**", "*/module.yaml", "kotlin.module-template.yaml") })
	outputs.file(serverJar)
}

tasks.test {
	useJUnitPlatform()
}

/**
 * `-PideProject=<folder>` opens that project in the sandbox IDE, and `-PideFile=<file>` a file of it. The project is trusted and the first start asks
 * nothing (tips, data sharing consent), so a script can drive the window.
 */
tasks.runIde {
	providers.gradleProperty("ideProject").orNull?.let { args(it) }
	providers.gradleProperty("ideFile").orNull?.let { args(it) }
	jvmArgs(
		"-Didea.trust.all.projects=true",
		"-Dide.show.tips.on.startup.default.value=false",
		"-Djb.consents.confirmation.enabled=false",
		"-Djb.privacy.policy.text=<!--999.999-->",
		"-Didea.initially.ask.config=never",
	)
}

/** The Starter unpacks the IDE with 7-Zip, whose path `-Dide.starter.7z.path=<7z.exe>` gives: a property of the Gradle command line reaches the tests through this. */
tasks.named<Test>("testUi") {
	System.getProperties().stringPropertyNames().filter { it.startsWith("ide.starter.") }.forEach { systemProperty(it, System.getProperty(it)) }
}

/** The sandbox of the IDE that runs the plugin, and the one of its tests, get the same files. */
tasks.withType<PrepareSandboxTask>().configureEach {
	dependsOn(packageServer)
	/** Next to the jars of the plugin and not in them: the server jar holds its own libraries, which would clash with the ones of the IDE on its class path. */
	from(serverJar) {
		into(pluginName.map { "$it/server" })
		rename { "lithe-lsp.jar" }
	}
	/** The grammar of the VS Code extension, which the IDE reads from a folder as a TextMate bundle. */
	from("../vscode") {
		include("package.json", "language-configuration.json", "syntaxes/**")
		into(pluginName.map { "$it/textmate/lithe" })
	}
}

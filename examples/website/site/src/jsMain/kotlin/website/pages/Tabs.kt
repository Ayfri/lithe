package website.pages

/** The views of the output pane, by the key of their tab: what the build runs and renders, then what the Lithe compiler writes. */
val TABS = listOf(
	"preview" to "Preview",
	"html" to "HTML",
	"script" to "JavaScript",
	"js" to "Kotlin, browser",
	"jvm" to "Kotlin, static",
	"css" to "CSS",
)

/** The views that need a build, which only a server makes: the others are the output of the Lithe compiler, which the site holds for its examples. */
val BUILT_TABS = setOf("preview", "html", "script")

package io.github.ayfri.lithe.compiler

/**
 * The rest prop of a component, `*prop val attributes: Attributes<HTMLButtonElement>`: its [name], the [element] type it takes the attributes of,
 * qualified, and the [tags] of that type, empty for `HTMLElement`, which only takes the attributes every element has.
 */
class RestProp(val name: String, val element: String, val tags: Set<String>) {
	/** Whether the elements of the type take an attribute called [name]. SVG has hundreds, which no table here lists, so any name is taken. */
	fun takes(name: String): Boolean {
		if (element.startsWith("web.svg.")) return true
		val lower = name.lowercase()
		return lower in GLOBAL_ATTRIBUTES || lower.startsWith("data-") || lower.startsWith("aria-") || tags.any { lower in ATTRIBUTES[it].orEmpty() }
	}

	/** The elements as an error names them. */
	val described get() = if (tags.isEmpty()) if (element.startsWith("web.svg.")) "an SVG element" else "an HTML element" else tags.joinToString(" or ") { "`<$it>`" }
}

/**
 * What the parents of a component with props need to know about it: its prop [names] in the order they are declared, and its [rest] prop, which takes an
 * attribute named like none of them. The [functions] are the props of a function type, markup without parameters aside, which only a browser can be given,
 * and the [listeners] those that take one value.
 */
class ComponentProps(val names: Set<String>, val rest: RestProp?, val functions: Set<String>, val listeners: Set<String>)

private val LISTENER_TYPE = Regex("^\\(?\\([^(),]+\\)\\s*->")

/**
 * Every component of a build by qualified name, with its props and null when it has none, so that a parent resolves a name to the component Kotlin calls.
 */
fun componentIndex(sources: Iterable<LitheSource>): Map<String, ComponentProps?> = sources.associate { source ->
	/** Only a file that may declare a prop is parsed here, its errors are reported when it compiles. */
	val props = if (PROP.containsMatchIn(source.content)) source.tree.props else emptyList()
	val info = if (props.isEmpty()) null else ComponentProps(
		props.mapTo(LinkedHashSet()) { it.name },
		props.firstOrNull { it.rest }?.let { restProp(it) },
		props.filter { "->" in it.type.code && !isSlotProp(it) }.mapTo(HashSet()) { it.name },
		props.filter { LISTENER_TYPE.containsMatchIn(it.type.code) }.mapTo(HashSet()) { it.name },
	)
	qualified(source.packageName, source.componentName) to info
}

private val PROP = Regex("\\bprop\\s+va[lr]\\b")

internal fun qualified(packageName: String, name: String) = if (packageName.isEmpty()) name else "$packageName.$name"

/** The qualified name among [known] of the component a tag [name] calls in a file of [packageName] with [imports], in the order Kotlin resolves it. */
internal fun resolveComponent(name: String, imports: List<Import>, packageName: String, known: Set<String>): String? {
	imports.firstOrNull { it.simpleName == name }?.let { return it.path.takeIf(known::contains) }
	val own = qualified(packageName, name)
	if (own in known) return own
	return imports.filter { it.simpleName == "*" }.map { it.path.removeSuffix("*") + name }.firstOrNull(known::contains)
}

private val REST_TYPE = Regex("Attributes\\s*<\\s*(?:web\\.\\w+\\.)?((?:HTML|SVG)\\w*Element)\\s*>")

/** The rest prop [prop] declares, or null when its type isn't `Attributes` of an HTML or SVG element. */
internal fun restProp(prop: Prop): RestProp? {
	val type = REST_TYPE.matchEntire(prop.type.code.trim())?.groupValues?.get(1) ?: return null
	if (type == "HTMLElement") return RestProp(prop.name, "web.html.HTMLElement", emptySet())
	if (type == "SVGElement") return RestProp(prop.name, "web.svg.SVGElement", emptySet())
	val tags = DomTypes.tags(type)
	return if (tags.isEmpty()) null else RestProp(prop.name, DomTypes.element(tags.first()), tags)
}

/** The attribute index of the HTML specification (https://html.spec.whatwg.org/multipage/indices.html#attributes-3), read on 2026-11-27. */
internal val GLOBAL_ATTRIBUTES = (
	"accesskey autocapitalize autocorrect autofocus class contenteditable customelementregistry dir draggable enterkeyhint headingoffset headingreset " +
		"hidden id inert inputmode is itemid itemprop itemref itemscope itemtype lang nonce popover role slot spellcheck style tabindex title translate " +
		"writingsuggestions"
	).split(' ').toSet()

internal val ATTRIBUTES = listOf(
	"a:download href hreflang ping referrerpolicy rel target type",
	"area:alt coords download href ping referrerpolicy rel shape target",
	"audio:autoplay controls crossorigin loading loop muted preload src",
	"base:href target",
	"blockquote:cite",
	"button:command commandfor disabled form formaction formenctype formmethod formnovalidate formtarget name popovertarget popovertargetaction type value",
	"canvas:height width",
	"col:span",
	"colgroup:span",
	"data:value",
	"del:cite datetime",
	"details:name open",
	"dialog:closedby open",
	"embed:height src type width",
	"fieldset:disabled form name",
	"form:accept-charset action autocomplete enctype method name novalidate target",
	"iframe:allow allowfullscreen height loading name referrerpolicy sandbox src srcdoc width",
	"img:alt controls crossorigin decoding fetchpriority height ismap loading referrerpolicy sizes src srcset usemap width",
	"input:accept alpha alt autocomplete checked colorspace dirname disabled form formaction formenctype formmethod formnovalidate formtarget height " +
		"list max maxlength min minlength multiple name pattern placeholder popovertarget popovertargetaction readonly required size src step switch type " +
		"value width",
	"ins:cite datetime",
	"label:for",
	"li:value",
	"link:as blocking color crossorigin disabled fetchpriority href hreflang imagesizes imagesrcset integrity media referrerpolicy rel sizes type",
	"map:name",
	"meta:charset content http-equiv media name",
	"meter:high low max min optimum value",
	"object:data form height name type width",
	"ol:reversed start type",
	"optgroup:disabled label",
	"option:disabled label selected value",
	"output:for form name",
	"picture:height width",
	"progress:max value",
	"q:cite",
	"script:async blocking crossorigin defer fetchpriority integrity nomodule referrerpolicy src type",
	"select:autocomplete disabled form multiple name required size",
	"slot:name",
	"source:height media sizes src srcset type width",
	"style:blocking media",
	"td:colspan headers rowspan",
	"template:for shadowrootclonable shadowrootcustomelementregistry shadowrootdelegatesfocus shadowrootmode shadowrootserializable shadowrootslotassignment",
	"textarea:autocomplete cols dirname disabled form maxlength minlength name placeholder readonly required rows wrap",
	"th:abbr colspan headers rowspan scope",
	"time:datetime",
	"track:default kind label src srclang",
	"video:autoplay controls crossorigin height loading loop muted playsinline poster preload src width",
).associate { entry -> entry.substringBefore(':') to entry.substringAfter(':').split(' ').toSet() }

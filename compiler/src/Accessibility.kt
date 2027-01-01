package io.github.ayfri.lithe.compiler

/**
 * Warnings for what a screen reader or the keyboard can't use. No syntax silences them, so a rule only speaks when it can't be wrong: a spread, a computed
 * attribute, markup only the page knows or a dynamic tag keeps it quiet. SVG, MathML, `<template>` and `@raw` only get the checks of `aria-*` and `role`.
 */
internal class Accessibility(private val diagnostics: Diagnostics) {
	/** [outside] is true when more than [ancestors] may surround [element], and [unread] when one of them has `aria-hidden`. */
	fun element(element: ElementNode, ancestors: List<String>, outside: Boolean, unread: Boolean) {
		checkAria(element)
		checkRole(element)
		if (element.rawText || ancestors.any { it in UNCHECKED }) return
		checkTabindex(element)
		checkAriaHidden(element)
		/** What screen readers skip needs no name, and a click there only adds to another way in. */
		if (unread) return
		checkContent(element, ancestors)
		checkLabel(element, ancestors, outside)
		checkClick(element)
		if (element.tag == "iframe" && !element.spread && !element.named() && !element.mayBeHidden()) warn(
			element.span,
			"`<iframe>` without `title` is announced as a frame with no name, write `title=\"...\"` to say what it shows",
		)
	}

	/** A heading more than one level under the heading before it in [siblings], while nothing between them can hold the missing one. */
	fun headings(siblings: List<Node>, ancestors: List<String>, unread: Boolean) {
		if (unread || ancestors.any { it in UNCHECKED }) return
		/** The deepest level read since the last heading of the list, null while there is none or something may render headings. */
		var above: Int? = null
		for (node in siblings) {
			val level = (node as? ElementNode)?.takeIf { !it.rawText && it.plainHeading() }?.let { HEADINGS.indexOf(it.tag) + 1 }
			if (level == null) {
				val inside = deepestHeading(node)
				above = if (inside == null) null else above?.let { maxOf(it, inside) }
				continue
			}
			if (above != null && level > above + 1) {
				warn(node.span, "`<h$level>` after `<h$above>` skips a level, so screen reader users look for a section that isn't there, write `<h${above + 1}>`")
			}
			above = level
		}
	}

	private fun warn(span: Span, message: String, code: DiagnosticCode? = null) = diagnostics.warning(span, message, code)

	private fun checkAria(element: ElementNode) {
		for (attribute in element.attributes) {
			val name = attribute.name.lowercase()
			if (!name.startsWith("aria-") || name in ARIA) continue
			val write = meantAria(name)?.let { ", write `$it`" }.orEmpty()
			warn(attribute.span, "`${attribute.name}` isn't an ARIA attribute, so screen readers ignore it$write", DiagnosticCode.UnknownAriaAttribute)
		}
	}

	/** The words after the first known role are fallbacks, so one known word is enough. */
	private fun checkRole(element: ElementNode) {
		val role = element.attribute("role") as? StaticAttr ?: return
		val words = role.value.orEmpty().split(' ', '\t', '\n', '\r').filter { it.isNotBlank() }
		if (words.isEmpty() || words.any { it.lowercase() in ROLES || it.startsWith("doc-") || it.startsWith("graphics-") }) return
		warn(role.span, "`role=\"${role.value}\"` isn't a WAI-ARIA role, so screen readers ignore it, write one such as `button` or remove it")
	}

	private fun checkTabindex(element: ElementNode) {
		val tabindex = element.attribute("tabindex") ?: return
		val value = tabindex.number() ?: return
		if (value > 0) warn(
			tabindex.span,
			"`tabindex=\"$value\"` puts this before every element without one in the keyboard order, write `tabindex=\"0\"` to follow the order of the page",
			DiagnosticCode.PositiveTabindex,
		)
	}

	private fun checkAriaHidden(element: ElementNode) {
		val hidden = element.attribute("aria-hidden") as? StaticAttr ?: return
		if (hidden.value != "true" || element.spread || element.notRendered() || element.attribute("disabled") != null) return
		val tabindex = element.attribute("tabindex")
		val type = element.attribute("type")
		if (element.tag == "input" && type != null && (type as? StaticAttr)?.value?.lowercase().let { it == null || it == "hidden" }) return
		val reached = if (tabindex != null) (tabindex.number() ?: return) >= 0
		else element.tag in FIELDS || element.tag == "button" || element.tag == "a" && element.attribute("href") != null
		if (reached) warn(
			hidden.span,
			"`aria-hidden=\"true\"` hides this from screen readers while the keyboard still reaches it, so focus lands on nothing, remove `aria-hidden` or " +
				"write `tabindex=\"-1\"`",
		)
	}

	private fun checkContent(element: ElementNode, ancestors: List<String>) {
		val tag = element.tag
		val message = when {
			/** A `<label>` names its button, around it or through its `id`. */
			tag == "button" && element.attribute("id") == null && "label" !in ancestors ->
				"`<button>` has nothing to read, so screen readers only say \"button\", write text in it or `aria-label=\"...\"`"
			tag == "a" && element.attribute("href") != null ->
				"`<a>` has nothing to read, so screen readers only say \"link\" or spell its address, write text in it or `aria-label=\"...\"`"
			tag in HEADINGS -> "`<$tag>` has nothing to read, so screen readers announce an empty heading, write text in it or remove it"
			else -> return
		}
		if (!element.mayBeHidden() && !mayBeRead(element)) warn(element.span, message)
	}

	private fun checkLabel(element: ElementNode, ancestors: List<String>, outside: Boolean) {
		val tag = element.tag
		if (tag !in FIELDS) return
		val type = element.attribute("type")
		if (tag == "input" && type != null && (type as? StaticAttr)?.value?.lowercase().let { it == null || it in UNLABELLED_TYPES }) return
		/** A field at the root, or one in the content of a component or a `@fun`, may be rendered inside a `<label>`. */
		if (outside || ancestors.isEmpty() || ancestors.any { it == "label" || it.isEmpty() || '-' in it }) return
		/** A `<label for>` of another component may name any `id`. */
		if (element.spread || element.named() || element.attribute("id")?.filled() == true || element.mayBeHidden()) return
		val why = if (element.attribute("placeholder") == null) "so screen readers don't say what it is for"
		else "and a `placeholder` isn't one because it goes away once something is typed"
		warn(element.span, "`<$tag>` has no label, $why, wrap it in a `<label>` or write `aria-label=\"...\"`")
	}

	private fun checkClick(element: ElementNode) {
		val click = element.attributes.firstOrNull { if (it is EventAttr) it.name == "onclick" else it.name.equals("onclick", ignoreCase = true) } ?: return
		if (element.spread || element.mayBeHidden() || click.onlyStopsTheEvent()) return
		if (element.attribute("tabindex") != null || element.attribute("contenteditable") != null) return
		/** The keyboard reaches a control inside, whose click bubbles up to this handler. */
		if (element.children.any(::mayHoldControl)) return
		val tag = element.tag
		if (tag == "a" && element.attribute("href") == null) {
			warn(element.span, "`<a>` without `href` can't be reached with the keyboard, so its `onclick` needs a mouse, use a `<button>` or give it an `href`")
			return
		}
		if (tag !in CLICKED || element.attribute("role") != null || element.attributes.any { it.name.startsWith("onkey", ignoreCase = true) }) return
		/** An empty element is a backdrop. */
		if (tag != "img" && element.children.none { it !is CommentNode && it !is ValNode && it !is FunNode && !(it is TextNode && it.value.isBlank()) }) return
		warn(element.span, "`<$tag onclick>` can't be used with the keyboard, use a `<button>`, or add `role`, `tabindex=\"0\"` and `onkeydown`")
	}

	/** Whether a screen reader finds something to name [node] with, or may once the page runs. */
	private fun mayBeRead(node: Node): Boolean = when (node) {
		is TextNode -> node.value.isNotBlank()
		is CommentNode, is ValNode, is FunNode, is HeadNode -> false
		/** A custom element renders its own content, and `@ref` and `@mount` give code the element to fill. */
		is ElementNode -> node.isUnknown() || node.spread || node.named() || node.attributes.any { it is ThisAttr } ||
			node.tag == "img" && node.attribute("alt")?.filled() == true || node.tag !in UNREAD && node.children.any(::mayBeRead)
		else -> true
	}

	private fun mayHoldControl(node: Node): Boolean = when (node) {
		is TextNode, is ExprNode, is CommentNode, is ValNode, is FunNode, is HeadNode -> false
		is ElementNode -> node.isUnknown() || node.spread || node.tag in CONTROLS ||
			node.attributes.any { it is ThisAttr || it.name.lowercase() == "tabindex" || it.name.lowercase() == "contenteditable" } ||
			node.children.any(::mayHoldControl)
		is IfNode -> node.branches.any { it.children.any(::mayHoldControl) }
		is ForNode -> node.children.any(::mayHoldControl) || node.empty.any(::mayHoldControl)
		is KeyNode -> node.children.any(::mayHoldControl)
		is WhenNode -> node.branches.any { it.children.any(::mayHoldControl) }
		is AwaitNode -> listOfNotNull(node.children, node.pending, node.catch?.children).any { it.any(::mayHoldControl) }
		is TryNode -> node.children.any(::mayHoldControl) || node.catch?.children?.any(::mayHoldControl) == true
		is ComponentNode, is VariableNode, is RenderNode, is HtmlNode -> true
	}

	/** The deepest level of the headings in [node], 0 without one, or null when it may render headings the compiler doesn't see. */
	private fun deepestHeading(node: Node): Int? = when (node) {
		is TextNode, is ExprNode, is CommentNode, is ValNode, is FunNode, is HeadNode -> 0
		is ElementNode -> {
			val role = node.attribute("role")
			val unknown = node.isUnknown() || node.attributes.any { it is ThisAttr } || role != null && (role as? StaticAttr)?.value.let { it == null || it == "heading" } ||
				node.tag in HEADINGS && (node.spread || node.attribute("aria-level") != null)
			if (unknown) null
			else node.children.fold<Node, Int?>(HEADINGS.indexOf(node.tag) + 1) { deepest, child ->
				val inside = deepestHeading(child)
				if (deepest == null || inside == null) null else maxOf(deepest, inside)
			}
		}
		else -> null
	}

	/** A heading whose level is the one of its tag. */
	private fun ElementNode.plainHeading() = tag in HEADINGS && !spread && attribute("aria-level") == null && attribute("role") == null && !mayHide(this)

	private fun ElementNode.isUnknown() = dynamic != null || '-' in tag || tag == "slot"

	private val ElementNode.spread get() = attributes.any { it is SpreadAttr }

	private fun ElementNode.attribute(name: String) = attributes.firstOrNull { it.name.equals(name, ignoreCase = true) }

	private fun ElementNode.named() = attributes.any { it.name.lowercase() in NAMING && it.filled() }

	/** Written with some text, or computed. */
	private fun Attribute.filled() = this !is StaticAttr || !value.isNullOrBlank()

	/** The number written as the value, null when Kotlin computes it. */
	private fun Attribute.number() = when (this) {
		is StaticAttr -> value
		is ExprAttr -> expr.code
		else -> null
	}?.trim()?.toIntOrNull()

	private fun ElementNode.notRendered() =
		attribute("hidden") != null || attribute("inert") != null || (attribute("style") as? StaticAttr)?.value?.let(DISPLAY_NONE::containsMatchIn) == true

	private fun ElementNode.mayBeHidden() = notRendered() || mayHide(this)

	/** An empty handler, or one that only stops the event, gives the keyboard nothing to miss. */
	private fun Attribute.onlyStopsTheEvent(): Boolean {
		val code = when (this) {
			is EventAttr -> body.code
			is StaticAttr -> value.orEmpty()
			else -> return false
		}
		return PROPAGATION_ONLY.matches(COMMENTS.replace(code, ""))
	}

	companion object {
		/** Whether [element] has an `aria-hidden` that may be true, which hides its content too. */
		fun mayHide(element: ElementNode) =
			element.attributes.any { it.name.equals("aria-hidden", ignoreCase = true) && (it !is StaticAttr || it.value == "true") }

		/** The one ARIA attribute close enough to [name] to be what was meant. */
		fun meantAria(name: String): String? {
			val written = name.lowercase()
			val (first, second) = ARIA.map { it to distance(written, it) }.sortedBy { it.second }
			return first.first.takeIf { first.second <= 2 && second.second > first.second }
		}

		/** How many letters to add, remove, change or swap to turn [a] into [b]. */
		private fun distance(a: String, b: String): Int {
			val table = Array(a.length + 1) { i -> IntArray(b.length + 1) { j -> if (i == 0) j else if (j == 0) i else 0 } }
			for (i in 1..a.length) for (j in 1..b.length) {
				val changed = table[i - 1][j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1
				table[i][j] = minOf(table[i - 1][j] + 1, table[i][j - 1] + 1, changed)
				if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) table[i][j] = minOf(table[i][j], table[i - 2][j - 2] + 1)
			}
			return table[a.length][b.length]
		}

		/** The states and properties of WAI-ARIA 1.2, with those 1.3 adds that browsers already read. */
		private val ARIA = (
			"activedescendant atomic autocomplete braillelabel brailleroledescription busy checked colcount colindex colindextext colspan controls current " +
				"describedby description details disabled dropeffect errormessage expanded flowto grabbed haspopup hidden invalid keyshortcuts label " +
				"labelledby level live modal multiline multiselectable orientation owns placeholder posinset pressed readonly relevant required " +
				"roledescription rowcount rowindex rowindextext rowspan selected setsize sort valuemax valuemin valuenow valuetext"
			).split(' ').mapTo(LinkedHashSet()) { "aria-$it" }

		/** The roles of WAI-ARIA 1.2 and 1.3 that markup may use, without the abstract ones, and `text`, which VoiceOver reads. */
		private val ROLES = (
			"alert alertdialog application article banner blockquote button caption cell checkbox code columnheader combobox comment complementary " +
				"contentinfo definition deletion dialog directory document emphasis feed figure form generic grid gridcell group heading image img insertion " +
				"link list listbox listitem log main mark marquee math menu menubar menuitem menuitemcheckbox menuitemradio meter navigation none note option " +
				"paragraph presentation progressbar radio radiogroup region row rowgroup rowheader scrollbar search searchbox sectionfooter sectionheader " +
				"separator slider spinbutton status strong subscript suggestion superscript switch tab table tablist tabpanel term text textbox time timer toolbar " +
				"tooltip tree treegrid treeitem"
			).split(' ').toSet()

		private val HEADINGS = listOf("h1", "h2", "h3", "h4", "h5", "h6")
		private val UNCHECKED = setOf("svg", "math", "template")
		private val FIELDS = setOf("input", "select", "textarea")
		/** A file field is often hidden by its class, behind a button that opens it. */
		private val UNLABELLED_TYPES = setOf("hidden", "submit", "button", "reset", "image", "file")
		private val NAMING = setOf("aria-label", "aria-labelledby", "title")
		private val CLICKED = setOf("div", "span", "p", "li", "section", "article", "img")
		private val CONTROLS = setOf("a", "audio", "button", "details", "embed", "iframe", "input", "label", "object", "select", "summary", "textarea", "video")
		/** Elements whose text is never read. */
		private val UNREAD = setOf("script", "style", "template")
		private val DISPLAY_NONE = Regex("display\\s*:\\s*none")
		private val COMMENTS = Regex("//.*|/\\*[\\s\\S]*?\\*/")
		private val PROPAGATION_ONLY =
			Regex("(?:\\s|;|(?:[A-Za-z_]\\w*\\s*\\??\\.\\s*)?(?:stopPropagation|stopImmediatePropagation|preventDefault)\\s*\\(\\s*\\))*")
	}
}

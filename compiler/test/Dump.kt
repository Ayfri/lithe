package io.github.ayfri.lithe.compiler

/** Compact one-line text form of an AST, so tests compare strings instead of building trees. */
fun dump(nodes: List<Node>): String = nodes.joinToString("") { dump(it) }

fun dump(node: Node): String = when (node) {
	is TextNode -> "'${node.value}'"
	is ExprNode -> "{${node.expr.code}}"
	is CommentNode -> "<!--${node.text}-->"
	is ElementNode -> "<${node.tag}${node.attributes.joinToString("") { " " + dump(it) }}${if (node.rawText) " raw" else ""}>${dump(node.children)}</${node.tag}>"
	is ComponentNode -> "<${node.name}${node.attributes.joinToString("") { " " + dump(it) }}>${dump(node.children)}${node.fills.joinToString("") { dump(it) }}</${node.name}>"
	is IfNode -> node.branches.joinToString("") { "@${if (it.condition == null) "else" else "if(${it.condition.code})"}{${dump(it.children)}}" }
	is ForNode -> "@for(${node.header.code};${node.key?.code.orEmpty()}){${dump(node.children)}}" +
		if (node.empty.isEmpty()) "" else "@else{${dump(node.empty)}}"
	is KeyNode -> "@key(${node.value.code}){${dump(node.children)}}"
	is FunNode -> "@fun ${node.name}(${node.params.joinToString("|") { "${it.name};${it.type.code};${it.default?.code.orEmpty()}" }}){${dump(node.children)}}"
	is WhenNode -> "@when(${node.subject?.code.orEmpty()}){${node.branches.joinToString("") { "${it.condition.code}->{${dump(it.children)}}" }}}"
	is ValNode -> "@val(${node.name};${node.type?.code.orEmpty()};${node.value.code})"
	is VariableNode -> "<=${node.name}${node.attributes.joinToString("") { " " + dump(it) }}>"
	is AwaitNode -> "@await(${node.header.code}){${dump(node.children)}}" + node.pending?.let { "@pending{${dump(it)}}" }.orEmpty() +
		node.catch?.let { "@catch(${it.name}){${dump(it.children)}}" }.orEmpty()
	is TryNode -> "@try{${dump(node.children)}}" +
		node.catch?.let { "@catch(${it.error.orEmpty()},${it.retry.orEmpty()}){${dump(it.children)}}" }.orEmpty()
	is HtmlNode -> "@html(${node.expr.code})"
	is HeadNode -> "<head>{${dump(node.children)}}"
	is RenderNode -> "@${node.name}${node.args?.let { "(${it.code})" }.orEmpty()}"
}

fun dump(fill: Fill) = "@${fill.name}(${fill.params?.code.orEmpty()}){${dump(fill.children)}}"

fun dump(attribute: Attribute): String = when (attribute) {
	is StaticAttr -> attribute.name + (attribute.value?.let { "='$it'" } ?: "")
	is ExprAttr -> "${attribute.name}={${attribute.expr.code}}"
	is InterpolatedAttr -> "${attribute.name}=\"" + attribute.parts.joinToString("") {
		when (it) {
			is ValuePart.Literal -> it.text
			is ValuePart.Expr -> "{${it.expr.code}}"
		}
	} + "\""
	is ListAttr -> "${attribute.name}=" + attribute.items.joinToString("|", "{", "}") { it.code }
	is SpreadAttr -> "{*${attribute.expr.code}}"
	is EventAttr -> "@${attribute.event}(${attribute.params?.code.orEmpty()}){${attribute.body.code}}"
	is BindAttr -> "${attribute.property}<->${attribute.target.code}"
	is ThisAttr -> "${attribute.name}(${attribute.params?.code.orEmpty()}){${attribute.body.code}}"
	is StyleAttr -> "style[" + attribute.entries.joinToString("|") {
		when (it) {
			is StyleEntry.Shorthand -> "${it.ident}>${it.kebab}"
			is StyleEntry.Expr -> it.expr.code
		}
	} + "]"
	is RawAttr -> "@raw"
}

class Parsed(text: String, path: String = "src/A.lithe") {
	val source = LitheSource(path, text)
	val diagnostics = Diagnostics(source)
	val file = MarkupParser(source, diagnostics).parse()
	val errors get() = diagnostics.list.map { it.toString().removePrefix("src/A.lithe:") }
	val markup get() = dump(file.markup)
}

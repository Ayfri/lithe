package io.github.ayfri.lithe.devserver

/** The client script tag. The client compares [version] with the one in `hello`, so a page served before a build reloads as soon as it connects. */
fun clientTag(version: String) = """<script src="/__lithe/client.js?v=$version" type="module"></script>"""

/** Inserts the client tag before `</head>`, or at the end when there is no head. Never at the start: content before the doctype triggers quirks mode. */
fun injectClient(html: String, version: String): String {
	val head = html.indexOf("</head>", ignoreCase = true)
	val tag = clientTag(version)
	return if (head < 0) html + tag else html.take(head) + tag + html.substring(head)
}

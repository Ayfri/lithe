import web.dom.document

/** What only differs in the browser, so a content throws while the page hydrates and not while the server renders it. */
val inBrowser = true

/** A test sets `data-fail` on `<html>`, for an `@html` whose first run in the browser throws. */
fun htmlFails() = document.documentElement.getAttribute("data-fail") != null

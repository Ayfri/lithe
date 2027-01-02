package io.github.ayfri.lithe

/**
 * What the content of [renderPage] is called on. A page rendered for a request never changes afterwards, so there the Kotlin of a server gives the
 * components plain values, `PostPage(post = post)`, where the Kotlin of the browser gives functions, `PostPage(post = { post })`, which it runs again when
 * the state they read changes. The compiler writes the function that takes the values on this object.
 */
object ServerPage

package demo.model

/** A post of the blog. The pages render it on the server only, so it needs no serializer: only the props of an island cross to the browser. */
data class Post(val slug: String, val title: String, val summary: String, val paragraphs: List<String>)

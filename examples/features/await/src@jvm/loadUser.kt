suspend fun save() {}

/** What static rendering loads, which a real site would read from a file or a server. */
suspend fun loadUser(id: Int): String {
	check(id > 0) { "no user $id" }
	return "built $id"
}

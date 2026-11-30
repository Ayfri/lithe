package website.demos

/** A lap of [Stopwatch], [millis] after the start. */
class Lap(val number: Int, val millis: Int)

/** [millis] as `m:ss.cc`. */
fun clock(millis: Int): String {
	val centis = millis / 10
	return "${centis / 6000}:${(centis / 100 % 60).toString().padStart(2, '0')}.${(centis % 100).toString().padStart(2, '0')}"
}

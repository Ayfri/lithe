package io.github.ayfri.lithe.lsp

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.io.InputStream
import java.io.OutputStream

/** The messages of the protocol: a `Content-Length` header, an empty line and that many bytes of UTF-8 JSON. */
class JsonRpc(input: InputStream, private val output: OutputStream) {
	private val input = input.buffered()

	/** Whether more of the input has arrived already. */
	val pending get() = input.available() > 0

	/** The next message, null once the input ends. */
	fun read(): JsonObject? {
		var length = -1
		while (true) {
			val header = line() ?: return null
			if (header.isEmpty()) break
			if (header.startsWith("Content-Length:", ignoreCase = true)) length = header.substringAfter(':').trim().toInt()
		}
		check(length >= 0) { "a message has no Content-Length" }
		val body = input.readNBytes(length)
		return if (body.size < length) null else Json.parseToJsonElement(body.decodeToString()).jsonObject
	}

	fun write(message: JsonObject) {
		val body = message.toString().encodeToByteArray()
		output.write("Content-Length: ${body.size}\r\n\r\n".encodeToByteArray())
		output.write(body)
		output.flush()
	}

	private fun line(): String? {
		val line = StringBuilder()
		while (true) {
			val byte = input.read()
			if (byte < 0) return null
			if (byte == '\n'.code) return line.toString().removeSuffix("\r")
			line.append(byte.toChar())
		}
	}
}

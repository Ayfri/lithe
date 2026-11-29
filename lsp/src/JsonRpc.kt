package io.github.ayfri.lithe.lsp

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.InputStream
import java.io.OutputStream

/** The messages of the protocol: a `Content-Length` header, an empty line and that many bytes of UTF-8 JSON. */
class JsonRpc(input: InputStream, private val output: OutputStream) {
	private val input = input.buffered()

	/** Set once a message has no usable `Content-Length`: the next one can't be found in the bytes that follow. */
	private var lost = false

	/** Whether more of the input has arrived already. */
	val pending get() = input.available() > 0

	/**
	 * The next message, null once the input ends or can't be followed any more. A body that isn't a JSON object is answered with an error, which has no
	 * `id` since the body doesn't tell one, and skipped.
	 */
	fun read(): JsonObject? {
		while (!lost) {
			var length = -1
			while (true) {
				val header = line() ?: return null
				if (header.isEmpty()) break
				if (header.startsWith("Content-Length:", ignoreCase = true)) length = header.substringAfter(':').trim().toIntOrNull() ?: -1
			}
			if (length < 0) {
				lost = true
				System.err.println("A message has no valid Content-Length, the server stops since it can't find the next one.")
				return null
			}
			val body = input.readNBytes(length)
			if (body.size < length) return null
			val message = try {
				Json.parseToJsonElement(body.decodeToString())
			} catch (failure: SerializationException) {
				writeError(JsonNull, RequestFailed.PARSE_ERROR, failure.message.orEmpty())
				continue
			}
			if (message is JsonObject) return message
			writeError(JsonNull, RequestFailed.INVALID_REQUEST, "a message is a JSON object")
		}
		return null
	}

	fun write(message: JsonObject) {
		val body = message.toString().encodeToByteArray()
		output.write("Content-Length: ${body.size}\r\n\r\n".encodeToByteArray())
		output.write(body)
		output.flush()
	}

	/** The answer to the request [id] that failed with [code], which the editor shows or logs. */
	fun writeError(id: JsonElement, code: Int, message: String) = write(buildJsonObject {
		put("jsonrpc", "2.0")
		put("id", id)
		putJsonObject("error") {
			put("code", code)
			put("message", message)
		}
	})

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

@file:OptIn(ExperimentalSerializationApi::class)

package io.github.ayfri.lithe

import js.objects.Object
import js.objects.ReadonlyRecord
import js.objects.get
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PolymorphicKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.encoding.AbstractDecoder
import kotlinx.serialization.encoding.CompositeDecoder
import kotlinx.serialization.modules.EmptySerializersModule
import kotlinx.serialization.modules.SerializersModule

/**
 * Decodes the props of an island from the JavaScript value the page parsed, [root], with the serializers the serialization plugin writes. The JSON of
 * kotlinx.serialization isn't needed for that: its parser and its configuration are most of what it would add to the client, and the page already holds the
 * parsed value. It reads classes, lists, maps, enums, nullables and the primitives. A sealed or open class isn't read, since its serializer needs the
 * JSON class discriminator.
 */
internal class IslandDecoder(root: JsAny?) : AbstractDecoder() {
	override val serializersModule: SerializersModule = EmptySerializersModule()

	/** What the next value to decode is: the root, or the element [decodeElementIndex] chose. */
	private var current: JsAny? = root

	/** The container this decoder reads the elements of, null for the one that decodes the root. */
	private var container: JsAny? = null
	private var kind: StructureKind? = null
	private var index = 0
	private var keys: Array<String> = emptyArray()

	private fun record(value: JsAny?) = value.unsafeCast<ReadonlyRecord<JsString, JsAny?>>()

	override fun beginStructure(descriptor: SerialDescriptor): CompositeDecoder {
		val kind = descriptor.kind
		if (kind is PolymorphicKind) throw SerializationException("The props of an island can't be of a sealed or open class: ${descriptor.serialName}.")
		return IslandDecoder(null).also {
			it.container = current
			it.kind = kind as StructureKind
			if (kind == StructureKind.MAP) it.keys = Object.keys(current.known()).unsafeCast<Array<String>>()
		}
	}

	override fun decodeElementIndex(descriptor: SerialDescriptor): Int {
		val value = container.known()
		when (kind) {
			StructureKind.LIST -> {
				val items = value.unsafeCast<Array<JsAny?>>()
				if (index >= items.size) return CompositeDecoder.DECODE_DONE
				current = items[index]
				return index++
			}
			StructureKind.MAP -> {
				if (index >= keys.size * 2) return CompositeDecoder.DECODE_DONE
				val key = keys[index / 2]
				current = if (index % 2 == 0) key.unsafeCast<JsAny>() else record(value)[key]
				return index++
			}
			else -> {
				while (index < descriptor.elementsCount) {
					val position = index++
					val name = descriptor.getElementName(position)
					if (Object.hasOwn(value, name.toJsString().unsafeCast<js.objects.PropertyKey>())) {
						current = record(value)[name]
						return position
					}
				}
				return CompositeDecoder.DECODE_DONE
			}
		}
	}

	override fun decodeCollectionSize(descriptor: SerialDescriptor): Int =
		if (kind == StructureKind.MAP) keys.size else container.unsafeCast<Array<JsAny?>>().size

	override fun decodeNotNullMark() = current != null

	override fun decodeNull(): Nothing? = null

	override fun decodeValue(): Any = current ?: throw SerializationException("A prop of an island is null where it can't be.")

	override fun decodeEnum(enumDescriptor: SerialDescriptor): Int {
		val name = decodeString()
		return (0 until enumDescriptor.elementsCount).firstOrNull { enumDescriptor.getElementName(it) == name }
			?: throw SerializationException("`$name` isn't one of the values of ${enumDescriptor.serialName}.")
	}

	/**
	 * A JavaScript number is not a `Long`, which is a `bigint` in the client, nor a `Short` or a `Float`: they are converted. `BigInt` takes the text of a
	 * `Long` too big for a number as well, see `IslandProps`. The unsigned serializers read their bits through `decodeLong` and `decodeInt`, so both wrap
	 * a value above the signed range instead of keeping or capping it.
	 */
	override fun decodeLong(): Long {
		val read = decodeValue()
		return js("BigInt.asIntN(64, BigInt(read))").unsafeCast<Long>()
	}

	override fun decodeInt(): Int {
		val number = number()
		return js("number | 0").unsafeCast<Int>()
	}

	override fun decodeShort() = number().toInt().toShort()
	override fun decodeByte() = number().toInt().toByte()
	override fun decodeFloat() = number().toFloat()
	override fun decodeDouble() = number()
	override fun decodeBoolean() = "${decodeValue()}" == "true"
	override fun decodeChar() = decodeValue().unsafeCast<String>().single()

	/** The keys of a map are text in JSON whatever their type, so numbers and booleans are converted from either form. */
	private fun number() = js("Number")(decodeValue()).unsafeCast<Double>()

	/** Without `ignoreUnknownKeys` an element the class doesn't have would fail: the server wrote only the ones it has. */
	override fun <T> decodeSerializableValue(deserializer: DeserializationStrategy<T>, previousValue: T?): T = deserializer.deserialize(this)
}

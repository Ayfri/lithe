package io.github.ayfri.lithe

import kotlin.reflect.KProperty

/** A reactive variable: `var count by state(0)` in a component, or a top-level declaration for state shared between components. */
fun <T> state(initial: T): State<T> = State(initial)

/** An element reference, filled by `@ref={variable}` in the browser: `var canvas by ref<HTMLCanvasElement>()`. */
fun <T> ref(): State<T?> = State(null)

/** A value computed from state: `val doubled by derived { count * 2 }`. */
fun <T> derived(compute: () -> T): Derived<T> = Derived(compute)

/** A [Selector] of the value [source] gives, which compiled `@for` blocks create for the rows. */
fun keySelector(source: () -> Any?): Selector = Selector(source)

/** Marks a prop that receives markup: `prop val row: @Markup (User) -> Unit`. The compiler turns each parameter into an accessor. */
@Target(AnnotationTarget.TYPE)
@Retention(AnnotationRetention.SOURCE)
annotation class Markup

/** Props are accessors, delegating reads them like a variable: `val label by label`. */
@Suppress("NOTHING_TO_INLINE")
inline operator fun <T> (() -> T).getValue(thisRef: Any?, property: KProperty<*>): T = invoke()

/** The accessor of a prop with a default value, which is computed once unless it reads state. */
fun <T> prop(value: (() -> T)?, default: () -> T): () -> T = value ?: Derived(default).let { fallback -> { fallback.value } }

/** Static rendering passes the default as a `lazy`, because a derived value computes at each read there. */
fun <T> prop(value: (() -> T)?, default: Lazy<T>): () -> T = value ?: { default.value }

/**
 * The local variable of a `prop var`. A bound one reads the parent's value and writes through its callback. Without a binding a write stays local until
 * the value the parent passes changes.
 */
class Bindable<T> internal constructor(private val read: () -> T, private val change: (() -> (T) -> Unit)?) {
	/** The inner value only moves when what the parent passes does, not with everything the parent reads to compute it, so a write lasts until then. */
	private val local = if (change != null) null else Derived(Derived(read).let { passed -> { passed.value } })

	@PublishedApi
	internal var value: T
		get() = if (local != null) local.value else read()
		set(value) {
			if (local != null) local.value = value else change!!.invoke().invoke(value)
		}

	@Suppress("NOTHING_TO_INLINE")
	inline operator fun getValue(thisRef: Any?, property: KProperty<*>): T = value

	@Suppress("NOTHING_TO_INLINE")
	inline operator fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
		this.value = value
	}
}

fun <T> bindable(value: () -> T, onChange: (() -> (T) -> Unit)?) = Bindable(value, onChange)

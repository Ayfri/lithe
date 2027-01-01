package io.github.ayfri.lithe

import kotlin.reflect.KProperty

/**
 * Declares a reactive variable, `var count by state(0)`, which the markup, [derived] blocks and effects follow. It works in the script of a component, and
 * in any `.kt` file, at the top level or in a class or an `object`, for state shared between components.
 *
 * ```html
 * <script kotlin>
 * 	var name by state("")
 * 	var items by state(listOf("a", "b"))
 * </script>
 *
 * <input value={::name}>
 * <button onclick { items = items + name }>Add</button>
 * ```
 *
 * See [State](https://lithe.ayfri.com/docs/components/state#state) and [Shared state](https://lithe.ayfri.com/docs/components/state#shared-state).
 *
 * @param initial the first value.
 * @see State
 */
fun <T> state(initial: T): State<T> = State(initial)

/**
 * Declares the variable that `@ref={variable}` fills with a DOM element, `var canvas by ref<HTMLCanvasElement>()`. It is `null` until the element is in the
 * page, after it leaves, and during static rendering, so read it in `mount`, an `effect` or an event handler.
 *
 * ```html
 * <script kotlin>
 * 	var canvas by ref<HTMLCanvasElement>()
 *
 * 	mount { console.log(canvas!!.width) }
 * </script>
 *
 * <canvas @ref={canvas} width="300" height="150"></canvas>
 * ```
 *
 * See [Element references](https://lithe.ayfri.com/docs/components/events#element-references).
 */
fun <T> ref(): State<T?> = State(null)

/**
 * Declares a value computed from state, `val doubled by derived { count * 2 }`. The block follows what it reads, directly or through a function, so the
 * value updates with its sources, and what reads it only runs again when the result differs. A plain `val` is computed once, when the component is created.
 *
 * ```html
 * <script kotlin>
 * 	var items by state(listOf(1, 2, 3))
 * 	val total by derived { items.sum() }
 * </script>
 *
 * <p>Total: {total}</p>
 * ```
 *
 * See [Derived values](https://lithe.ayfri.com/docs/components/state#derived-values).
 *
 * @param compute the computation, which runs when something reads the value and one of its sources changed.
 * @see Derived
 */
fun <T> derived(compute: () -> T): Derived<T> = Derived(compute)

/** A [Selector] of the value [source] gives, which compiled `@for` blocks create for the rows. */
fun keySelector(source: () -> Any?): Selector = Selector(source)

/**
 * Marks the type of a prop that receives markup: `prop val row: @Markup (User) -> Unit`. The parent fills it with `@row { user -> }` between the tags of the
 * component, the content outside such blocks fills the one called `children`, and the component renders it with `@row(user)`. The compiler turns each
 * parameter into an accessor.
 *
 * ```html
 * <script kotlin>
 * 	prop val items: List<User>
 * 	prop val row: @Markup (User) -> Unit
 * </script>
 *
 * <ul>
 * 	@for (user in items, key = user.id) {
 * 		<li>@row(user)</li>
 * 	}
 * </ul>
 * ```
 *
 * See [Children and composition](https://lithe.ayfri.com/docs/components/children).
 */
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
			/** [change] isn't null without [local]: a safe call, since `!!` brings `NullPointerException` into the client. */
			if (local != null) local.value = value else change?.invoke()?.invoke(value)
		}

	@Suppress("NOTHING_TO_INLINE")
	inline operator fun getValue(thisRef: Any?, property: KProperty<*>): T = value

	@Suppress("NOTHING_TO_INLINE")
	inline operator fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
		this.value = value
	}
}

fun <T> bindable(value: () -> T, onChange: (() -> (T) -> Unit)?) = Bindable(value, onChange)

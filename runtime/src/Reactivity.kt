/**
 * The reactive core. A [State] holds a value, a [Derived] computes one from others, and an [Effect] runs again when what it read changes. A write marks
 * the dependents and queues the effects, which [flush] runs in creation order, so a block runs before the effects created inside it. A derived value is
 * computed again only when something reads it and one of its sources really changed.
 *
 * The graph is made of [Link]s, each in two linked lists, so a run that reads what the previous one read allocates nothing, and leaving a source takes the
 * same time whatever the number of its readers. Arrays would make every run search them: in a 10,000 row table whose rows all read the selection,
 * selecting a row would search 10,000 readers once per row.
 */
package io.github.ayfri.lithe

import kotlin.reflect.KProperty

private const val CLEAN = 0
private const val CHECK = 1
private const val DIRTY = 2

/** A flush that runs this many rounds is an effect writing state it reads, which would never end. */
private const val MAX_ROUNDS = 1000

/** What runs right now. The browser has one, the JVM one per thread. */
internal class ReactiveContext {
	var tracking: Reaction? = null
	var owner: Scope? = null

	/** Static rendering: derived values compute on every read and nothing subscribes to anything, so concurrent renders share no mutable state. */
	var detached = false
	var queue = Pile<Effect>()

	/** Set when an effect was queued after a newer one, so the queue needs sorting. */
	var unordered = false

	/** The `mount`, `effect` and `@mount` blocks that run once the queued effects ran. */
	var after = Pile<() -> Unit>()
	var scheduled = false

	/** Set once a flush went over [MAX_ROUNDS], whose blocks then run without [Scope.settleAround], which would go round without counting. */
	var runaway = false
	var nextId = 0

	/**
	 * True while a page is built or a pass runs: an effect that fails then lets what follows it be built, and waits in [failure] for the end. Anywhere
	 * else nothing would throw it later, so it throws at once.
	 */
	var building = false

	/** The first failure of the effects that ran while [building], which the end of the pass throws. */
	var failure: Throwable? = null
}

internal expect val reactive: ReactiveContext

/** Calls [flush] soon: in a microtask in the browser. */
internal expect fun scheduleFlush()

/** A failure with [message], a native `Error` in the browser: `IllegalStateException` brings the exception classes of Kotlin into a client. */
internal expect fun failure(message: String): Throwable

/** Sorts [effects] by creation order, in place. Each platform sorts its own way: the sort of the Kotlin library brings a merge sort and comparators into a client. */
internal expect fun sortByCreation(effects: Pile<Effect>)

/**
 * Values by key, compared with `==` like in a `HashMap`. The browser has its own, since a `HashMap` brings the hash map classes of Kotlin into a client
 * that has no other map: 2.5 KB with Brotli on `examples/features/lists`.
 */
internal interface KeyMap<V : Any> {
	operator fun get(key: Any?): V?

	/** [key] must not be in the map. */
	fun add(key: Any?, value: V)

	fun remove(key: Any?)
}

internal expect fun <V : Any> keyMap(): KeyMap<V>

/** One subscription of [target] to [source]. It sits in the list of what the target reads, in reading order, and in the list of what reads the source. */
internal class Link(val source: Signal<*>, val target: Reaction) {
	/** The generation of the target that read the source last. It is an older one while the target runs and hasn't read the source again yet. */
	var generation = target.generation
	var nextSource: Link? = null
	var previousObserver: Link? = null
	var nextObserver: Link? = null
}

/**
 * A reactive value that the markup, `effect` blocks and `derived` blocks follow by reading it: whatever read it runs again when it changes.
 *
 * [State] and [Derived] are the two kinds a component declares, and page values such as `window.innerWidth()` give one too. A signal is read through a
 * `by` delegate, `val width by window.innerWidth()`, or as [value]. A read outside of the markup and of every block follows nothing.
 *
 * See [State and effects](https://lithe.ayfri.com/docs/components/state).
 *
 * @param T the type of the value.
 */
sealed class Signal<T> {
	internal var firstObserver: Link? = null
		private set
	private var lastObserver: Link? = null

	/** The current value. Reading it inside the markup, an `effect` or a `derived` block follows it. */
	abstract val value: T

	/**
	 * Reads [value], which is what `val x by signal` calls.
	 *
	 * This operator and the other delegate operators of the runtime are inline: Kotlin/JS builds a property object for every access, which then stays
	 * apart from the call that reads or writes the value, where a site build removes it.
	 */
	@Suppress("NOTHING_TO_INLINE")
	inline operator fun getValue(thisRef: Any?, property: KProperty<*>): T = value

	internal fun subscribe() {
		val context = reactive
		val reaction = context.tracking ?: return
		if (context.detached) return
		val previous = reaction.lastRead
		if (previous != null && previous.source === this) return
		/** A run mostly reads what the previous one read, in the same order, and then only moves along its links. */
		val next = if (previous == null) reaction.firstSource else previous.nextSource
		if (next != null && next.source === this) {
			next.generation = reaction.generation
			reaction.lastRead = next
			return
		}
		val newest = lastObserver
		if (newest != null && newest.target === reaction && newest.generation == reaction.generation) return
		val link = Link(this, reaction)
		link.nextSource = next
		if (previous == null) reaction.firstSource = link else previous.nextSource = link
		reaction.lastRead = link
		link.previousObserver = newest
		if (newest == null) firstObserver = link else newest.nextObserver = link
		lastObserver = link
	}

	internal fun unlink(link: Link) {
		val previous = link.previousObserver
		val next = link.nextObserver
		if (previous == null) firstObserver = next else previous.nextObserver = next
		if (next == null) lastObserver = previous else next.previousObserver = previous
		if (firstObserver == null) unwatched()
	}

	/** Called when the last reader leaves. */
	internal open fun unwatched() = release()

	/** The readers a change concerns: a running one only counts once it has read this value again, what it read before the run no longer matters. */
	internal inline fun forEachReader(block: (Reaction) -> Unit) {
		var link = firstObserver
		while (link != null) {
			val target = link.target
			if (link.generation == target.generation) block(target)
			link = link.nextObserver
		}
	}

	/** Brings the value up to date. */
	internal open fun refresh() {}

	/** Called when nothing reads this value anymore. */
	internal open fun release() {}
}

/**
 * A reactive variable, `var count by state(0)`: the markup, [derived] blocks and effects that read it update when it changes. It is declared with [state].
 *
 * Writing a value equal (`==`) to the current one changes nothing, so a list changes by assigning a new one: `items = items + item`. Writes are batched,
 * all the writes of one handler update the page once.
 *
 * ```html
 * <script kotlin>
 * 	var count by state(0)
 * </script>
 *
 * <button onclick { count++ }>Clicked {count} times</button>
 * ```
 *
 * See [State](https://lithe.ayfri.com/docs/components/state#state) and [when things run](https://lithe.ayfri.com/docs/components/state#when-things-run).
 *
 * @param T the type of the value.
 */
class State<T> internal constructor(private var current: T) : Signal<T>() {
	/** The current value. Writing one that differs from it runs again what read it. */
	override var value: T
		get() {
			subscribe()
			return current
		}
		set(next) {
			if (next == current) return
			current = next
			forEachReader { it.invalidate(DIRTY) }
		}

	@Suppress("NOTHING_TO_INLINE")
	inline operator fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
		this.value = value
	}
}

/**
 * A value computed from others, `val doubled by derived { count * 2 }`. It follows whatever its block reads, directly or through a function, and its
 * readers only run again when the result differs. The block computes when something reads the value and one of its sources really changed.
 * It is declared with [derived].
 *
 * A plain `val` is computed once, when the component is created. Use a derived value for what reads state or a prop.
 *
 * A `var` by `derived` can be written and binds like state. A write replaces the value until one of the values the computation read changes:
 * `var selected by derived { items.first() }` goes back to the first item when the items change.
 *
 * A computation that throws throws to whatever reads the value, and runs again once one of its sources changes.
 *
 * ```html
 * <script kotlin>
 * 	var count by state(0)
 * 	val doubled by derived { count * 2 }
 * </script>
 *
 * <p>{count} doubled is {doubled}</p>
 * ```
 *
 * See [Derived values](https://lithe.ayfri.com/docs/components/state#derived-values).
 *
 * @param T the type of the value.
 */
class Derived<T> internal constructor(private val compute: () -> T) : Signal<T>() {
	/** What follows the sources, apart because the links of the graph are internal and a public class can't implement [Reaction] without showing them. */
	internal val computation: Reaction = object : Reaction {
		override var status = DIRTY
		override var firstSource: Link? = null
		override var lastRead: Link? = null
		override var generation = 0

		override fun invalidate(status: Int) {
			if (this.status >= status) return
			this.status = status
			forEachReader { it.invalidate(CHECK) }
		}
	}

	/** The result of the last computation, a [Failure] when it threw, or what a write put in its place. */
	private var current: Any? = Unset

	/** The result a write replaced, [Unset] when the value is the computed one. */
	private var replaced: Any? = Unset
	private var orphaned = false
	private val ownerless = reactive.owner == null

	init {
		reactive.owner?.adopt {
			orphaned = true
			release()
		}
	}

	@Suppress("UNCHECKED_CAST")
	override var value: T
		get() {
			if (reactive.detached) {
				val computed = compute()
				/** Nothing tells what changed here, so a write holds while the computation gives what it replaced. */
				return if (replaced !== Unset && computed == replaced) current as T else computed
			}
			refresh()
			subscribe()
			val result = current
			/** A read outside of every effect, after the scope left, would otherwise subscribe to the sources for good. */
			release()
			if (result is Failure) throw result.error
			return result as T
		}
		set(next) {
			if (reactive.detached) {
				replaced = compute()
				current = next
				return
			}
			/** Up to date first, so a change of a source made before this write doesn't undo it at the next read. */
			refresh()
			if (replaced === Unset) replaced = current
			if (next != current) {
				current = next
				forEachReader { it.invalidate(DIRTY) }
			}
			release()
		}

	@Suppress("NOTHING_TO_INLINE")
	inline operator fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
		this.value = value
	}

	/** A failing computation is a result like another: readers follow it, and run again once a source of it changes. */
	override fun refresh() {
		if (computation.sourcesChanged()) {
			/** Only a [release] leaves a computed value without the sources that tell whether it changed. */
			val released = computation.firstSource == null
			var next: Any? = try {
				computation.track(compute)
			} catch (error: Throwable) {
				Failure(error)
			}
			if (replaced !== Unset) {
				if (released && next == replaced) next = current else replaced = Unset
			}
			if (next != current) {
				current = next
				forEachReader { it.status = DIRTY }
			}
		}
		computation.status = CLEAN
	}

	/**
	 * Lets go of the sources once the scope that created the value left and nothing reads it. While something does, it keeps following them: a top-level
	 * `derived` of a `.kt` file is created by whatever reads it first, which may leave long before the others.
	 */
	override fun release() {
		if (!orphaned || firstObserver != null) return
		computation.unsubscribe()
		computation.status = DIRTY
	}

	/**
	 * No scope ever says that a value made outside of all of them left, such as one of an item of a list, so its last reader does, which a later read
	 * outside of effects doesn't undo. Until it has had one, it keeps its sources and its result for such reads.
	 */
	override fun unwatched() {
		if (ownerless) orphaned = true
		release()
	}

	private object Unset

	private class Failure(val error: Throwable)
}

/**
 * Whether a key is the value [source] gives, one signal per key that is read: a change only runs the readers of the old and the new key, so selecting a
 * row of a `@for` leaves the bindings of the other rows alone. The compiler writes `selected == row.id` in a keyed `@for` as a call of it.
 */
class Selector internal constructor(source: () -> Any?) {
	private val choices = keyMap<Choice>()
	private var current: Any? = null

	init {
		/** Created before the list, so a flush brings it up to date before the rows read it. */
		Effect {
			val next = source()
			if (next != current) {
				choices[current]?.choose(false)
				choices[next]?.choose(true)
				current = next
			}
		}
	}

	operator fun invoke(key: Any?): Boolean {
		/** A read nothing follows would keep its signal for good. */
		if (reactive.tracking == null) return key == current
		return (choices[key] ?: Choice(choices, key, key == current).also { choices.add(key, it) }).value
	}
}

/** The signal of one key of a [Selector], which leaves it once nothing reads it. */
private class Choice(private val choices: KeyMap<Choice>, private val key: Any?, private var chosen: Boolean) : Signal<Boolean>() {
	override val value: Boolean
		get() {
			subscribe()
			return chosen
		}

	fun choose(next: Boolean) {
		chosen = next
		forEachReader { it.invalidate(DIRTY) }
	}

	override fun release() {
		choices.remove(key)
	}
}

/** Something that reads signals and has to react when they change. */
internal interface Reaction {
	var status: Int

	/** The first of the links to what the last run read, in reading order. */
	var firstSource: Link?

	/** The link of the latest read of the current run, the ones after it are what the previous run read and this one hasn't yet. */
	var lastRead: Link?

	/** Counts the runs, to tell the links the current one confirmed. */
	var generation: Int
	fun invalidate(status: Int)
}

private fun Reaction.unsubscribe() {
	lastRead = null
	dropUnread()
}

/** Removes the links after [Reaction.lastRead]. */
private fun Reaction.dropUnread() {
	val last = lastRead
	var link = if (last == null) firstSource else last.nextSource
	if (last == null) firstSource = null else last.nextSource = null
	while (link != null) {
		link.source.unlink(link)
		link = link.nextSource
	}
}

/** Runs [block], subscribing to what it reads in place of what the last run read. */
private inline fun <T> Reaction.track(block: () -> T): T {
	val context = reactive
	val previous = context.tracking
	context.tracking = this
	lastRead = null
	generation++
	try {
		return block()
	} finally {
		context.tracking = previous
		dropUnread()
	}
}

/** True when a source really changed: refreshing a derived source marks this reaction dirty if its value moved. */
private fun Reaction.sourcesChanged(): Boolean {
	if (status == CHECK) {
		var link = firstSource
		while (link != null && status == CHECK) {
			link.source.refresh()
			link = link.nextSource
		}
	}
	return status == DIRTY
}

/** Owns what is created while it runs, effects, derived values and cleanups, and disposes it all together. */
internal open class Scope {
	/** Null while the scope owns nothing, which is the case of most effects. */
	private var owned: Pile<() -> Unit>? = null
	var disposed = false
		private set

	/** What owned this scope when it was created, which an error that nothing in the scope handles goes up to. */
	private val parent: Scope? = reactive.owner

	/** Set by a `@try` block: takes the error of an effect of its content that fails while the page updates. */
	var onError: ((Throwable) -> Unit)? = null

	/** Gives [error] to the closest handler this scope or what owns it has, false when there is none. */
	fun route(error: Throwable): Boolean {
		var scope: Scope? = this
		while (scope != null) {
			scope.onError?.let {
				it(error)
				return true
			}
			scope = scope.parent
		}
		return false
	}

	/**
	 * Settles the closest queued block around this scope, which first settles the ones around it. What already ran in the pass may have queued it, as a
	 * `@for` that gives a row its new item does: an `@if` that now shows nothing has to dispose what it holds before that reads the item. A deferred
	 * effect would only be put off once more, and run twice.
	 */
	fun settleAround() {
		val context = reactive
		var scope = if (context.queue.isNotEmpty() && !context.runaway) parent else null
		while (scope != null) {
			if (scope is Effect && scope.queued && !scope.deferred) return scope.settle()
			scope = scope.parent
		}
	}

	/** A disposed scope owns nothing anymore: what is created after that, by a block that disposed its own scope, goes at once. */
	fun adopt(dispose: () -> Unit) {
		if (disposed) untracked(dispose)
		else (owned ?: Pile<() -> Unit>().also { owned = it }).add(dispose)
	}

	/**
	 * Disposes what the scope owns, in the order it was adopted, the scope stays usable. A failing cleanup doesn't stop the others. The scope owns what a
	 * cleanup creates, which a disposed one disposes at once: an effect created there would otherwise have no owner and run for good.
	 */
	fun reset() {
		val disposing = owned ?: return
		owned = null
		pass { run { disposing.forEach { reactive.attempt(it) } } }
	}

	open fun dispose() {
		disposed = true
		reset()
	}

	/** Runs [block] with this scope owning what it creates, without subscribing the running reaction to what it reads. */
	fun <T> run(block: () -> T): T {
		val context = reactive
		val previous = context.owner
		context.owner = this
		try {
			return untracked(block)
		} finally {
			context.owner = previous
		}
	}
}

/** A factory and not a second constructor, which makes Kotlin/JS build the class and its base through static functions and `Object.create`. */
internal fun Effect(block: () -> Unit) = Effect(false, block)

/**
 * Runs [block] now and again whenever what it read changes. Each run first disposes what the previous one created. A [deferred] one runs, the first time
 * too, once the page is up to date, so its block sees the elements of the new state.
 */
internal class Effect(val deferred: Boolean, private val block: () -> Unit) : Scope(), Reaction {
	/** The creation order. */
	val id = reactive.nextId++
	override var status = DIRTY
	override var firstSource: Link? = null
	override var lastRead: Link? = null
	override var generation = 0
	var queued = false
		private set

	init {
		/** A lambda here and below: a function reference builds a reflection object, which brings reflection support into a client. */
		reactive.owner?.adopt { dispose() }
		if (!disposed) start()
	}

	private fun start() {
		val context = reactive
		if (deferred) {
			context.after.add {
				settleAround()
				if (!disposed) attemptUpdate()
			}
			requestFlush()
		} else if (context.building) attemptUpdate()
		else update()
	}

	/** Gives what the run throws to the `@try` around the effect: a pass runs the blocks waiting for it without knowing their scope. */
	private fun attemptUpdate() = reactive.attempt(this) { update() }

	override fun invalidate(status: Int) {
		if (this.status >= status) return
		this.status = status
		if (queued || disposed) return
		queued = true
		val context = reactive
		val queue = context.queue
		if (queue.isNotEmpty() && queue[queue.size - 1].id > id) context.unordered = true
		queue.add(this)
		requestFlush()
	}

	private fun update() {
		reset()
		/** Cleared before the run, so a write of the block to something it read queues it again. */
		status = CLEAN
		val context = reactive
		val previous = context.owner
		context.owner = this
		try {
			track(block)
		} finally {
			context.owner = previous
			/** A block that disposed its own scope went on reading. */
			if (disposed) unsubscribe()
		}
	}

	/** Runs the block again if what it read really changed. */
	fun settle() {
		queued = false
		settleAround()
		if (disposed) return
		if (sourcesChanged()) start() else status = CLEAN
	}

	override fun dispose() {
		super.dispose()
		unsubscribe()
	}

	/** Leaves the queue without running, its derived sources brought up to date so that their next change queues it again. */
	fun skip() {
		queued = false
		var link = firstSource
		while (link != null) {
			link.source.refresh()
			link = link.nextSource
		}
		status = CLEAN
	}

	companion object {
		/** Empties the queue, in creation order. */
		fun takeQueued(): Pile<Effect> {
			val context = reactive
			val batch = context.queue
			context.queue = Pile()
			if (context.unordered) {
				context.unordered = false
				sortByCreation(batch)
			}
			return batch
		}
	}
}

private fun requestFlush() {
	val context = reactive
	if (context.scheduled) return
	context.scheduled = true
	scheduleFlush()
}

/**
 * Runs the queued effects, then the blocks waiting for them, until nothing changes. A failing one doesn't stop the others, which would never run again,
 * and neither does an effect that fails while one of them builds a part of the page: the first failure is thrown once everything ran. A pass inside
 * another one, like the one of a page hydrated by a block, leaves it to the outer one. After [MAX_ROUNDS] rounds of effects the pass stops running them,
 * the ones still waiting run again at their next change, and it fails.
 */
internal fun flush() {
	val context = reactive
	context.scheduled = true
	pass {
		var rounds = 0
		while (context.queue.isNotEmpty() || context.after.isNotEmpty()) {
			if (context.queue.isNotEmpty()) {
				val effects = Effect.takeQueued()
				if (rounds++ < MAX_ROUNDS) effects.forEach { effect -> context.attempt(effect) { effect.settle() } }
				else {
					context.runaway = true
					if (context.failure == null) context.failure = failure("An effect keeps changing the state it reads.")
					effects.forEach { it.skip() }
				}
			} else {
				val blocks = context.after
				context.after = Pile()
				blocks.forEach { context.attempt(it) }
			}
		}
		context.scheduled = false
		context.runaway = false
	}
}

/** Runs [block] as a pass: what fails in it waits in [ReactiveContext.failure], and the outermost pass throws the first failure once it ran. */
private fun pass(block: () -> Unit) {
	val context = reactive
	val outer = context.building
	building(block)
	if (outer) return
	val failure = context.failure ?: return
	context.failure = null
	throw failure
}

/**
 * Runs [block], which builds a page: an effect that fails in it waits for the next [flush], so the rest of the page is built. When [block] itself
 * throws, as the script of a component does, that failure is the one thrown, and the outermost build forgets the ones that waited.
 */
internal fun building(block: () -> Unit) {
	val context = reactive
	val outer = context.building
	context.building = true
	try {
		block()
	} catch (error: Throwable) {
		if (!outer) context.failure = null
		throw error
	} finally {
		context.building = outer
	}
}

/** Runs [block], whose failure waits for the end of the pass when it is the first one. */
private inline fun ReactiveContext.attempt(block: () -> Unit) {
	try {
		block()
	} catch (error: Throwable) {
		if (failure == null) failure = error
	}
}

/** Like the one above, unless a `@try` around [scope] takes the failure. */
private inline fun ReactiveContext.attempt(scope: Scope, block: () -> Unit) {
	try {
		block()
	} catch (error: Throwable) {
		if (scope.route(error)) return
		if (failure == null) failure = error
	}
}

/** Runs [block] once the pending effects ran, in a scope of its own inside the current one. */
internal fun afterRender(block: () -> Unit) {
	val scope = Scope()
	val context = reactive
	context.owner?.adopt { scope.dispose() }
	context.after.add {
		scope.settleAround()
		if (!scope.disposed) scope.run(block)
	}
	requestFlush()
}

/**
 * Runs [block] and returns its result without following what it reads: in an `effect`, a change of those values doesn't run it again.
 *
 * ```kotlin
 * effect {
 * 	val text = query // the effect runs again when `query` changes
 * 	val limit = untracked { pageSize } // and not when `pageSize` does
 * 	results = search(text, limit)
 * }
 * ```
 *
 * See [Effects](https://lithe.ayfri.com/docs/components/state#effects).
 */
fun <T> untracked(block: () -> T): T {
	val context = reactive
	val previous = context.tracking
	context.tracking = null
	try {
		return block()
	} finally {
		context.tracking = previous
	}
}

/**
 * Registers [cleanup], which runs when what is running goes: a component or a `mount` block when it leaves the page, an `effect` also before its next run,
 * a `@mount` block with its element. Cleanups run in the order they were registered, and a failing one doesn't stop the others.
 *
 * ```kotlin
 * mount {
 * 	val observer = ResizeObserver { entries, _ -> width = entries[0].contentRect.width.toInt() }
 * 	observer.observe(document.body)
 * 	onDispose { observer.disconnect() }
 * }
 * ```
 *
 * See [Effects](https://lithe.ayfri.com/docs/components/state#effects).
 *
 * @throws Throwable outside of those, in an event handler for instance, where nothing would ever run [cleanup]: an `IllegalStateException` in static
 * rendering, a JavaScript `Error` in the browser.
 */
fun onDispose(cleanup: () -> Unit) {
	val owner = reactive.owner
		?: throw failure("`onDispose`, event listeners and page values only work in `mount`, `effect`, `@mount` or the body of a component.")
	owner.adopt(cleanup)
}

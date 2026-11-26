/**
 * The reactive core. A [State] holds a value, a [Derived] computes one from others, and an [Effect] runs again when what it read changes. A write marks
 * the dependents and queues the effects, which [flush] runs in creation order, so a block runs before the effects created inside it. A derived value is
 * computed again only when something reads it and one of its sources really changed.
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
	val queue = ArrayList<Effect>()

	/** The `mount`, `effect` and `@mount` blocks that run once the queued effects ran. */
	val after = ArrayList<() -> Unit>()
	var scheduled = false
	var nextId = 0
}

internal expect val reactive: ReactiveContext

/** Calls [flush] soon: in a microtask in the browser. */
internal expect fun scheduleFlush()

/** A value that effects and derived values subscribe to by reading it. */
sealed class Signal<T> {
	internal val observers = ArrayList<Reaction>()
	abstract val value: T

	operator fun getValue(thisRef: Any?, property: KProperty<*>): T = value

	internal fun subscribe() {
		val context = reactive
		if (context.detached) return
		val reaction = context.tracking ?: return
		if (this !in reaction.sources) {
			reaction.sources.add(this)
			observers.add(reaction)
		}
	}

	/** Brings the value up to date. */
	internal open fun refresh() {}

	/** Called when a reaction stops reading this value. */
	internal open fun release() {}
}

/** A reactive variable, `var count by state(0)`. Writing a value equal to the current one changes nothing. */
class State<T> internal constructor(private var current: T) : Signal<T>() {
	override var value: T
		get() {
			subscribe()
			return current
		}
		set(next) {
			if (next == current) return
			current = next
			for (observer in observers) observer.invalidate(DIRTY)
		}

	operator fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
		this.value = value
	}
}

/** A value computed from others, `val doubled by derived { count * 2 }`. Its readers only run again when the result differs. */
class Derived<T> internal constructor(private val compute: () -> T) : Signal<T>(), Reaction {
	override var status = DIRTY
	override val sources = ArrayList<Signal<*>>()
	/** The result of the last computation, a [Failure] when it threw. */
	private var current: Any? = Unset
	private var orphaned = false

	init {
		reactive.owner?.adopt {
			orphaned = true
			release()
		}
	}

	override val value: T
		get() {
			if (reactive.detached) return compute()
			refresh()
			subscribe()
			val result = current
			if (result is Failure) throw result.error
			@Suppress("UNCHECKED_CAST")
			return result as T
		}

	/** A failing computation is a result like another: readers follow it, and run again once a source of it changes. */
	override fun refresh() {
		if (sourcesChanged()) {
			val next: Any? = try {
				track(compute)
			} catch (error: Throwable) {
				Failure(error)
			}
			if (next != current) {
				current = next
				for (observer in observers) observer.status = DIRTY
			}
		}
		status = CLEAN
	}

	override fun invalidate(status: Int) {
		if (this.status >= status) return
		this.status = status
		for (observer in observers) observer.invalidate(CHECK)
	}

	/**
	 * Lets go of the sources once the scope that created the value left and nothing reads it. While something does, it keeps following them: a top-level
	 * `derived` of a `.kt` file is created by whatever reads it first, which may leave long before the others.
	 */
	override fun release() {
		if (!orphaned || observers.isNotEmpty()) return
		unsubscribe()
		status = DIRTY
	}

	private object Unset

	private class Failure(val error: Throwable)
}

/** Something that reads signals and has to react when they change. */
internal interface Reaction {
	var status: Int
	val sources: ArrayList<Signal<*>>
	fun invalidate(status: Int)
}

private fun Reaction.unsubscribe() {
	for (source in sources) {
		source.observers.remove(this)
		source.release()
	}
	sources.clear()
}

/** Runs [block], subscribing to what it reads in place of what the last run read. */
private inline fun <T> Reaction.track(block: () -> T): T {
	unsubscribe()
	val context = reactive
	val previous = context.tracking
	context.tracking = this
	try {
		return block()
	} finally {
		context.tracking = previous
	}
}

/** True when a source really changed: refreshing a derived source marks this reaction dirty if its value moved. */
private fun Reaction.sourcesChanged(): Boolean {
	if (status == CHECK) for (source in sources) {
		source.refresh()
		if (status == DIRTY) break
	}
	return status == DIRTY
}

/** Owns what is created while it runs, effects, derived values and cleanups, and disposes it all together. */
internal open class Scope {
	private val owned = ArrayList<() -> Unit>()
	var disposed = false
		private set

	fun adopt(dispose: () -> Unit) {
		owned.add(dispose)
	}

	/** Disposes what the scope owns, in the order it was adopted, the scope stays usable. */
	fun reset() {
		if (owned.isEmpty()) return
		val disposing = owned.toList()
		owned.clear()
		for (dispose in disposing) untracked(dispose)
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

/**
 * Runs [block] now and again whenever what it read changes. Each run first disposes what the previous one created. A [deferred] one runs, the first time
 * too, once the page is up to date, so its block sees the elements of the new state.
 */
internal class Effect(private val deferred: Boolean, private val block: () -> Unit) : Scope(), Reaction {
	constructor(block: () -> Unit) : this(false, block)

	private val id = reactive.nextId++
	override var status = DIRTY
	override val sources = ArrayList<Signal<*>>()
	private var queued = false

	init {
		reactive.owner?.adopt(::dispose)
		start()
	}

	private fun start() {
		if (!deferred) return update()
		reactive.after.add { if (!disposed) update() }
		requestFlush()
	}

	override fun invalidate(status: Int) {
		if (this.status >= status) return
		this.status = status
		if (queued || disposed) return
		queued = true
		reactive.queue.add(this)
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
		}
	}

	/** Runs the block again if what it read really changed. */
	fun settle() {
		queued = false
		if (disposed) return
		if (sourcesChanged()) start() else status = CLEAN
	}

	override fun dispose() {
		super.dispose()
		unsubscribe()
	}

	companion object {
		/** Empties the queue, in creation order. */
		fun takeQueued(): List<Effect> {
			val context = reactive
			context.queue.sortBy { it.id }
			val batch = context.queue.toList()
			context.queue.clear()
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
 * Runs the queued effects, then the blocks waiting for them, until nothing changes. A failing one doesn't stop the others, which would never run again:
 * the first failure is thrown once everything ran.
 */
internal fun flush() {
	val context = reactive
	context.scheduled = true
	var failure: Throwable? = null
	try {
		var rounds = 0
		while (context.queue.isNotEmpty() || context.after.isNotEmpty()) {
			check(rounds++ < MAX_ROUNDS) { "An effect keeps changing the state it reads." }
			if (context.queue.isNotEmpty()) {
				for (effect in Effect.takeQueued()) failure = attempt(failure) { effect.settle() }
			} else {
				val blocks = context.after.toList()
				context.after.clear()
				for (block in blocks) failure = attempt(failure, block)
			}
		}
	} finally {
		context.scheduled = false
	}
	failure?.let { throw it }
}

/** Runs [block] and returns the first failure so far, [failure] or the one of this run. */
private inline fun attempt(failure: Throwable?, block: () -> Unit): Throwable? = try {
	block()
	failure
} catch (error: Throwable) {
	failure ?: error
}

/** Runs [block] once the pending effects ran, in a scope of its own inside the current one. */
internal fun afterRender(block: () -> Unit) {
	val scope = Scope()
	val context = reactive
	context.owner?.adopt(scope::dispose)
	context.after.add { if (!scope.disposed) scope.run(block) }
	requestFlush()
}

/** Runs [block] without following what it reads: in an `effect`, a change of those values doesn't run it again. */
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
 * Runs [cleanup] when what is running goes: a component or a `mount` block when it leaves the page, an `effect` also before its next run, a `@mount`
 * block with its element.
 */
fun onDispose(cleanup: () -> Unit) {
	checkNotNull(reactive.owner) { "`onDispose` only works in `mount`, `effect`, `@mount` or the body of a component." }.adopt(cleanup)
}

package io.github.ayfri.lithe

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableDoubleState
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import kotlin.reflect.KProperty

/** Reactive state remembered across recompositions: `var count by state(0)`. Numbers use the unboxed state types. */
@Composable
fun <T> state(initial: T): MutableState<T> = remember { mutableStateOf(initial) }

@Composable
fun state(initial: Int): MutableIntState = remember { mutableIntStateOf(initial) }

@Composable
fun state(initial: Long): MutableLongState = remember { mutableLongStateOf(initial) }

@Composable
fun state(initial: Float): MutableFloatState = remember { mutableFloatStateOf(initial) }

@Composable
fun state(initial: Double): MutableDoubleState = remember { mutableDoubleStateOf(initial) }

/** An element reference, filled by `@this={variable}` in the browser: `var canvas by ref<HTMLCanvasElement>()`. */
@Composable
fun <T> ref(): MutableState<T?> = remember { mutableStateOf(null) }

/** The local variable of a `prop var`: reading gives the latest value, writing calls the change callback of the parent. */
class Bindable<T> internal constructor(internal var current: T, internal var onChange: (T) -> Unit) {
	operator fun getValue(owner: Any?, property: KProperty<*>): T = current

	/** Reads that follow in the same handler see the new value, the parent passes it back on the next recomposition. */
	operator fun setValue(owner: Any?, property: KProperty<*>, value: T) {
		current = value
		onChange(value)
	}
}

@Composable
fun <T> bindable(value: T, onChange: (T) -> Unit): Bindable<T> = remember { Bindable(value, onChange) }.also {
	it.current = value
	it.onChange = onChange
}

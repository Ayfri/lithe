package io.github.ayfri.lithe.compose

import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import io.github.ayfri.lithe.effect
import io.github.ayfri.lithe.untracked

/**
 * A Compose state holding what [read] returns, which follows the Lithe state [read] reads: a composition that reads it recomposes when that changes. It
 * follows until the Lithe block that calls it is disposed, like [composeInto].
 */
fun <T> composeState(read: () -> T): State<T> {
	val state = mutableStateOf(untracked(read))
	effect { state.value = read() }
	return state
}

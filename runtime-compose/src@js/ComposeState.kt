package io.github.ayfri.lithe.compose

import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import io.github.ayfri.lithe.effect
import io.github.ayfri.lithe.untracked

/**
 * A Compose state holding what [read] returns, which follows the Lithe state [read] reads: a composition that reads it recomposes when that changes. It
 * follows until the Lithe block that calls it is disposed, like [composeInto]. Reading a Lithe `state` directly inside a composable doesn't recompose it,
 * this is the bridge. The composable tags of a `.lithe` file pass their arguments this way.
 *
 * ```kotlin
 * val total = composeState { items.sum() } // `items` is a Lithe state, a composition that reads `total.value` recomposes when it changes
 * ```
 *
 * See [Two kinds of state](https://lithe.ayfri.com/docs/sites/compose#two-kinds-of-state).
 *
 * @param read gives the value, and reads the Lithe state to follow.
 * @return the Compose state a composition reads.
 */
fun <T> composeState(read: () -> T): State<T> {
	val state = mutableStateOf(untracked(read))
	effect { state.value = read() }
	return state
}

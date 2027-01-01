# Coming from Svelte

A `.lithe` file reads like a Svelte 4 component, with Kotlin in place of JavaScript: a script that runs once, markup with blocks, and a scoped style
block. What changes is that reactivity is explicit, `state` and `derived` instead of `$:`, and props are declared with `prop val` instead of `export let`.

```html
<script kotlin>
	prop val label: String

	var count by state(0)
	val doubled by derived { count * 2 }
</script>

<button type="button" onclick { count++ }>{label}: {count}, doubled {doubled}</button>

<style>
	button { font-weight: bold; }
</style>
```

## Script

| Svelte | Lithe |
|--------|-------|
| `let count = $state(0)` | `var count by state(0)` |
| `const doubled = $derived(count * 2)` | `val doubled by derived { count * 2 }` |
| `$effect(() => { ... })`, its cleanup returned | `effect { ... }`, its cleanup in `onDispose { }` |
| `onMount(() => { ... })` | `mount { ... }` |
| `let { label } = $props()` | `prop val label: String` |
| `let { value = $bindable() } = $props()` | `prop var value: Int = 0` |
| `let { ...rest } = $props()` and `{...rest}` | `*prop val attributes: Attributes<HTMLButtonElement>` and `{*attributes}` |
| A persisted store | `var theme by localStorage.item("theme", "dark")`, see [Kept values](/docs/components/state#kept-values) |
| A shared `.svelte.js` state or a store | `state` in a `.kt` file, at the top level or in an `object` |
| `untrack(() => x)` | `untracked { x }` |
| `const id = $props.id()` | `val id = uniqueId()` |

## Markup

| Svelte | Lithe |
|--------|-------|
| `{#if a}...{:else if b}...{:else}...{/if}` | `@if (a) { } @else if (b) { } @else { }` |
| `{#each items as item (item.id)}...{:else}...{/each}` | `@for (item in items, key = item.id) { } @else { }` |
| `{#key value}...{/key}` | `@key (value) { }` |
| `{#await promise}...{:then v}...{:catch e}...{/await}` | `@await (val v = load()) { } @pending { } @catch (e) { }` |
| `{@html text}` | `@html(text)` |
| `{@const total = a * b}` | `@val total = a * b` |
| `{#snippet row(user)}...{/snippet}` and `{@render row(user)}` | `@fun row(user: User) { }` and `@row(user)` |
| `{@render children()}` | `@children()`, with `prop val children: @Markup () -> Unit` |
| `onclick={save}` | `onclick { save() }`, or `onclick={::save}` to hand it the event |
| `bind:value={name}`, `bind:group`, `bind:checked` | `value={::name}`, `group={::plan}`, `checked={::done}` |
| `bind:this={canvas}` | `@ref={canvas}`, with `var canvas by ref<HTMLCanvasElement>()` |
| `use:action` or `{@attach}` | `@mount={ element -> }` |
| `class:active={active}` | `class={"btn", "active" on active}` |
| `style:color={c}` | `style={"color" to c}` |
| `<svelte:element this={tag}>` | `<{tag}>...</>` |
| `<svelte:head>` | `<head>` at the top level of the markup |
| `<svelte:window onkeydown={f}>` | `window.onkeydown { }` in the script |
| `<svelte:boundary>` with `{#snippet failed(e, reset)}` | `@try { } @catch { error, retry -> }` |

## Styles

Styles are scoped like in Svelte, `:global(...)` escapes the scope, and `<style global>` is a block that isn't scoped. A Kotlin value goes in CSS with
`${value}`, see [Styles](/docs/components/styles).

## Not in Lithe

- **Transitions and animations**: no `transition:`, `animate:` or motion, CSS does it, see [Animations](/docs/components/styles#animations).
- **Context**: no `setContext`, a value goes down through props.
- **`tick()`**: an `effect` runs once the DOM is up to date.
- **`$inspect`**: `effect { console.log(value) }` logs a value each time it changes.
- **Generic components** and **custom elements**: a component has no type parameters and doesn't compile to a custom element.

## SvelteKit

| SvelteKit | Lithe |
|-----------|-------|
| File routes | `window.route()` and `matchRoute` in one app, the `pages` of a [Kobweb](/docs/sites/kobweb) site, or the routes of [Ktor](/docs/sites/ktor) |
| `load` | Props from a Ktor route, `apiData` in Kobweb, or `@await` |
| Prerendering | A [static site](/docs/sites/static-sites) renders `/` at build time, Kobweb exports every page |
| Adapters | [Deploying](/docs/sites/deploy) |

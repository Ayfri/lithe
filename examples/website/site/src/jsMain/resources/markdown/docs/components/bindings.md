# Bindings

Give an attribute a property reference and it **binds both ways**: the element shows the variable, and what the user types writes back to it.

{{{ .demos.Temperature }}}

```html
<script kotlin>
	var celsius by state(21.0)
</script>

<label>Celsius <input type="number" step="0.5" valueAsNumber={::celsius}></label>
<input type="range" min="-20" max="45" step="0.5" aria-label="Celsius" valueAsNumber={::celsius}>
```

## What binds

These are bound on an element:

| Attribute | On | Type | The element shows |
|-----------|----|------|-------------------|
| `value` | a text input, `<textarea>` | `String` | The text. |
| `value` | `<select>` | `String` | The option whose value it is. |
| `value` | `<select multiple>` | `List<String>` | The options whose value is in the list. |
| `valueAsNumber` | an input of type `number` or `range` | `Double` | The number, `NaN` for an empty field. |
| `checked` | a checkbox | `Boolean` | The box. |
| `group` | a radio | `String` | Checked when the group is its `value`, and sets the group to it when it gets checked. |
| `group` | a checkbox | `List<String>` | Checked when its `value` is in the list, and adds or removes it when it changes. |
| `open` | `<details>` | `Boolean` | Open or closed. |

```html
<script kotlin>
	var accepted by state(false)
	var volume by state(30.0)
	var plan by state("pro")
	var tags by state(listOf("a"))
	var city by state("lyon")
</script>

<input type="checkbox" checked={::accepted}>
<input type="range" valueAsNumber={::volume}>
@for (option in listOf("free", "pro"), key = option) {
	<label><input type="radio" name="plan" value={option} group={::plan}> {option}</label>
}
<input type="checkbox" value="a" group={::tags}>
<select value={::city}>
	<option value="paris">Paris</option>
	<option value="lyon">Lyon</option>
</select>
```

- A radio or checkbox that binds a `group` needs a `value`, which is what the group holds for it.
- The server writes `checked` for the ones the state holds, and `selected` for the options of a `<select>` whose `value` the state holds, the text of an
  option without a `value` attribute.
- A select whose options change, or arrive later, shows the state again. While no option holds its value, none is picked and the state keeps it.
- What the user typed or checked in a server rendered control before the page hydrated is written to the state instead of being replaced.
- While an input method composes text, the control is left alone. It shows the state once the composition ends.
- A reset of their form writes what the controls go back to into the state: what the server wrote, or empty and unchecked for the ones the browser built.
  A state that an `@reset` handler changes keeps its new value, and a bound `<textarea>` keeps its text.
- A handler of the event that writes a binding back runs after it, so it reads the new value: `<input value={::name} oninput { save(name) }>`. The events are
  `input` for `value`, that of a `<select>` included, `change` for `checked` and a group, and `toggle` for `open`.

## What can be bound

Only what the markup can follow is bound:

- `::name` is a `prop var`, or a `var` by `state`, `derived` or a [scroll position](/docs/components/events#page-values), of the script or of the top level
  of a `.kt` file.
- `receiver::name` is such a `var` of a class or an `object`, whose type the compiler has to see from the receiver.

```html
<script kotlin>
	class Form {
		var name by state("")
	}

	val form = Form()
</script>

<input value={form::name}>
<p>Hello {form.name}</p>
```

The receiver is an `object`, or a prop, a loop variable, a `@val` or a script `val` declared with its type or built by calling the class, as `form` is.

An element that gets any other reference on one of those attributes is a compile error. A component receives it as the plain value it is, so
`sortBy={User::name}` passes the reference.

The build reads the `.kt` files of every module for their top-level `var` by `state` or `derived` and the ones of their classes and objects. In a Gradle
project, the [plugin](/docs/sites/kobweb) reads the `.kt` files of `jsMain` and `commonMain`.

## Components

On a component, `prop={::variable}` binds one of its [`prop var`](/docs/components/files#bindable-props):

```html
<Slider value={::volume} />
```

## Limits

- An element binds the properties of the table only: any other property, `indeterminate`, `files` or the state of a media element, isn't possible yet,
  because the runtime has no binding for it.
- A number is a `Double`, so an `Int` state isn't bound to `valueAsNumber`.

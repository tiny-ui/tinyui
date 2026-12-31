# Writing TinyUI pages

TinyUI pages are TSX, and they look like React or Solid. They are neither: a component runs once, children never change after they are built, and what reaches the screen is native UI drawn by the host App. Code written from React or Solid habits usually type-checks and then shows the wrong thing, or fails when the page opens. Read this before writing a page, and trust it over what you remember of other frameworks.

This file ships with `tinyui-core` and matches the version installed. Next to it:

- `components.md`: every built-in component, its props, events, commands and an example
- `node_modules/tinyui-native/dist/*.d.ts`: what the host provides (`http`, `navigation`, `i18n`, `ui`, `storage`…), documented in the types

Every example below that names a file is a real page: it is built and type-checked with this version of TinyUI before the package is published. An example marked ✗ is the wrong way, shown so you recognise it.

## Contents

1. [The project](#the-project)
2. [A page](#a-page)
3. [Components run once](#components-run-once)
4. [Props are live](#props-are-live)
5. [Children never change](#children-never-change)
6. [Exactly one node](#exactly-one-node)
7. [State](#state)
8. [Lists](#lists)
9. [Text fields](#text-fields)
10. [Loading data](#loading-data)
11. [Doing something: action](#doing-something-action)
12. [Timers](#timers)
13. [Navigation](#navigation)
14. [Strings in several languages](#strings-in-several-languages)
15. [Toasts and dialogs](#toasts-and-dialogs)
16. [Keeping data](#keeping-data)
17. [Coming from React or Solid](#coming-from-react-or-solid)

## The project

```
tinyui.config.json   name of the package, its signing key, defaultLocale, …
src/pages/           one file per page; src/pages/orders/detail.tsx is the page "<name>/orders/detail"
src/generated/       written by tinyui check; do not edit
i18n/en.json         the package's strings, one file per language (optional)
```

- **After every change, run `tinyui check`** (in `package.json` as `"check": "tinyui check"`). It updates `src/generated/`, builds the pages and type-checks them, and exits non-zero with what is wrong. A page that passes it can still be wrong at runtime, but one that fails it never works.
- `tinyui build` builds the package for a host; `tinyui dev` serves it to a debug build of the App, which reloads a page within a second of a save.
- There is no DOM, no `window`, no `fetch` and no npm UI library. A page imports from `tinyui-core` (components, state) and `tinyui-native` (what the host provides). Plain-JS npm packages work when they need none of those.

## A page

A page is the default export of a file under `src/pages/`: a function that builds the page once and returns its root.

```tsx src/pages/order.tsx
import { Column, Text } from "tinyui-core";

export type Result = { reordered: boolean };

export default function Order(props: { id: string; title: string }) {
    return (
        <Column width="fill" padding={16} gap={8}>
            <Text text={props.title} style="titleLarge" />
            <Text text={`Order ${props.id}`} color="onSurfaceVariant" />
        </Column>
    );
}
```

- Its name is the package name plus the path without extension: with `"name": "shop"`, this page is `shop/order`. Navigation always uses the full name.
- `props` are what the opener passed: plain JSON, fixed for the life of the page.
- `export type Result` is what the page hands back when it closes ([Navigation](#navigation)). Leave it out when it hands back nothing.
- `export const presentation = "sheet";` shows the page as a bottom sheet instead of a full screen.

## Components run once

A component function, the page included, runs once, when it is built. It is not re-run when state changes. What changes later is the parts of the JSX that read state: the build turns every prop that reads something into a binding, and only that binding re-runs.

So state has to be read **inside the JSX** (or in a function the JSX calls), never into a variable in the body:

```tsx wrong
// ✗ count() is read once, while the page is built: the text stays "Count: 0"
const label = `Count: ${count()}`;
return <Text text={label} />;
```

```tsx src/pages/counter.tsx
import { Button, Column, signal, Text } from "tinyui-core";

export default function Counter() {
    const [count, setCount] = signal(0);
    // a function, not a value: reading it in JSX reads count() then
    const doubled = () => count() * 2;
    return (
        <Column width="fill" padding={16} gap={12}>
            <Text text={`Count: ${count()}, doubled ${doubled()}`} style="titleLarge" />
            <Button text="Add" onClick={() => setCount(count() + 1)} />
            <Button text="Reset" variant="outlined" enabled={count() > 0} onClick={() => setCount(0)} />
        </Column>
    );
}
```

- There are no hooks and no rules of hooks: `signal`, `memo`, `resource` and the rest are called once in the body, which is exactly what runs once. Do not import anything from `react`.
- An event handler (`onClick`, `onChange`…) is a plain function; reading state in it reads the current value.
- A derived value is a function, as `doubled` above. Wrap it in `memo(fn)` only when it is expensive or read by many bindings: `memo` caches it and stops the bindings that read it from re-running when its result is unchanged.

## Props are live

A component's props are getters: `props.title` reads the current value each time. **Do not destructure them**, in the parameter list or in the body; that reads every prop once and the component never sees a change.

```tsx wrong
// ✗ price is read once: the tag keeps the first price forever
export function PriceTag({ price }: { price: number }) {
    return <Text text={`$${price}`} />;
}
```

```tsx src/components/price-tag.tsx
import { Row, Text } from "tinyui-core";

export function PriceTag(props: { price: number; currency?: string }) {
    return (
        <Row gap={4}>
            <Text text={props.currency ?? "$"} />
            <Text text={props.price.toFixed(2)} />
        </Row>
    );
}
```

- Spreading props into JSX (`<Text {...props} />`) is a build error for the same reason: list the props.
- A component can pass on the children it was given, to a built-in component: `<Column>{props.children}</Column>`, typed `children: Children`. The nodes are built once; place them in one spot only.

## Children never change

The children written in JSX are built once and stay. Nothing in a children position can be an expression that changes: no `{cond && <A />}`, no `{cond ? <A /> : <B />}`, no `{list.map(…)}`, no `{value}`. All of these are build errors. Change the structure with these instead:

| To | Use |
|---|---|
| show or hide a part | `<Show when={…}>{() => …}</Show>`, with `fallback={() => …}` for the other case |
| repeat a part per item | `<For each={…} key={…}>{(item) => …}</For>` ([Lists](#lists)) |
| rebuild a part from scratch when a value changes (a new form per tab) | `<Keyed by={…}>{(value) => …}</Keyed>` |
| show text | a `text` prop: `<Text text={…} />`, `<Button text={…} />`; `<Text>hi</Text>` is a build error |

```tsx src/pages/profile.tsx
import { Button, Column, Show, signal, Text } from "tinyui-core";

interface User {
    name: string;
    email: string | null;
}

export default function Profile(props: { user: User }) {
    const [expanded, setExpanded] = signal(false);
    return (
        <Column width="fill" padding={16} gap={8}>
            <Text text={props.user.name} style="titleMedium" />
            <Show when={props.user.email} fallback={() => <Text text="No email" color="onSurfaceVariant" />}>
                {(email) => <Text text={email()} />}
            </Show>
            <Show when={expanded()}>
                {() => <Text text="More about this account" />}
            </Show>
            <Button text={expanded() ? "Less" : "More"} variant="text" onClick={() => setExpanded(!expanded())} />
        </Column>
    );
}
```

- `Show` passes its children function the value of `when` as an accessor, already without `null` / `false`: call it, `email()`.
- `Show` switches only when `when` goes from truthy to falsy or back; a different truthy value updates the bindings that read it.
- A prop is a different matter: `text={expanded() ? "Less" : "More"}` is fine, it is a value, not a child.

## Exactly one node

A page, a component, and the function given to `Show`, `For`, `Keyed`, `BottomSheet` or `Dialog` must each return **exactly one node**. `Show`, `For`, `Keyed` and a fragment `<>…</>` are not nodes: they place their content among the children of the node around them. Returning one of them, an array, `null`, or `cond && <A />` is a build error, or fails when the page opens.

```tsx wrong
// ✗ the page root is a Show; the branch of the outer Show is another Show
export default function Orders() {
    return (
        <Show when={orders()}>
            {(list) => <Show when={list().length > 0}>{() => <OrderList />}</Show>}
        </Show>
    );
}
```

Wrap it in a container, usually a `Column`:

```tsx src/pages/orders.tsx
import { Column, For, Show, signal, Text } from "tinyui-core";

export default function Orders() {
    const [orders] = signal([{ id: "a1", title: "Green tea" }]);
    return (
        <Column width="fill" padding={16} gap={8}>
            <Show when={orders().length > 0} fallback={() => <Text text="No orders yet" />}>
                {() => (
                    <Column width="fill" gap={8}>
                        <For each={orders()} key={(order) => order.id}>
                            {(order) => <Text text={order().title} />}
                        </For>
                    </Column>
                )}
            </Show>
        </Column>
    );
}
```

## State

| Need | Use |
|---|---|
| a value that changes | `const [value, setValue] = signal(initial)`; read `value()`, write `setValue(next)` or `setValue((prev) => …)` |
| a value computed from others | a function, `() => …`; `memo(() => …)` when it is expensive ([Components run once](#components-run-once)) |
| an object or list edited in place | `observable({ … })`: read and assign its properties directly |
| something to run when values change | `effect(() => …)`, cleaned up with `onCleanup` |
| state shared by the components of one page | a `signal` or `observable` at the top level of a module: each page runs on its own, so module scope is page scope |

- A signal compares with `===` and is replaced whole: `setItems([...items(), item])` updates, `items().push(item)` does not. A signal cannot hold a function.
- An `observable` tracks each property: `state.items.push(item)`, `state.user.name = "Ann"` and `splice` all update what read them. Use `unwrap(state)` to get the plain data back, for a request body.
- `effect` runs once at once, then again after anything it read changes. Create effects, `resource`, `action` and `onCleanup` while the page is being built (the component body, or the functions given to `Show` / `For`), never in a handler or after an `await`.
- `onCleanup(fn)` in a component body runs when that part goes away: the page closes, the `Show` branch is hidden, the `For` row is removed.

```tsx src/pages/basket.tsx
import { Button, Column, For, observable, Row, Text } from "tinyui-core";

interface Line {
    id: string;
    name: string;
    quantity: number;
}

export default function Basket() {
    const basket = observable({ lines: [{ id: "tea", name: "Green tea", quantity: 1 }] as Line[] });
    const total = () => basket.lines.reduce((sum, line) => sum + line.quantity, 0);
    return (
        <Column width="fill" padding={16} gap={8}>
            <Text text={`${total()} items`} style="titleMedium" />
            <For each={basket.lines} key={(line) => line.id}>
                {(line) => (
                    <Row width="fill" align="center" gap={8}>
                        <Text text={`${line().name} × ${line().quantity}`} weight={1} />
                        <Button text="+" variant="text" onClick={() => line().quantity++} />
                    </Row>
                )}
            </For>
        </Column>
    );
}
```

## Lists

```tsx src/pages/tasks.tsx
import { Button, Column, For, Row, signal, Text } from "tinyui-core";

interface Task {
    id: number;
    title: string;
    done: boolean;
}

export default function Tasks() {
    const [tasks, setTasks] = signal<Task[]>([
        { id: 1, title: "Write the page", done: false },
        { id: 2, title: "Run tinyui check", done: false },
    ]);
    const finish = (id: number) => setTasks(tasks().map((t) => (t.id === id ? { ...t, done: true } : t)));
    return (
        <Column width="fill" padding={16} gap={8}>
            <For each={tasks()} key={(task) => task.id}>
                {(task) => (
                    <Row width="fill" align="center" gap={8}>
                        <Text text={task().title} weight={1} color={task().done ? "onSurfaceVariant" : "onSurface"} />
                        <Button text="Done" variant="text" enabled={!task().done} onClick={() => finish(task().id)} />
                    </Row>
                )}
            </For>
        </Column>
    );
}
```

- `key` is required and must be unique: rows are matched by it, so a row whose item changed is updated, not rebuilt.
- The row function gets `item` and `index` as **accessors**: call `task()` in each binding. A row is built once per key, so `const { title } = task()` in the row body freezes the row at its first value, just like destructuring props.
- A long or scrolling list goes in a `LazyColumn`, the virtualised list, with a `For` inside; `onReachEnd` fires near its end, to load more.

## Text fields

A `TextField` keeps its own text, on the native side. It has no `value` prop: give it `initialText`, hear the text in `onChange`, and change it with a command through a `ref`.

```tsx src/pages/new-task.tsx
import { Button, Column, ref, signal, TextField, type TextFieldCommands } from "tinyui-core";

export default function NewTask() {
    const [draft, setDraft] = signal("");
    const field = ref<TextFieldCommands>();
    function add() {
        // …use draft()
        field.cmd("setText", { text: "" });
        setDraft("");
    }
    return (
        <Column width="fill" padding={16} gap={8}>
            <TextField ref={field} width="fill" placeholder="New task" onChange={(e) => setDraft(e.text)} onCommit={add} />
            <Button text="Add" enabled={draft().trim() !== ""} onClick={add} />
        </Column>
    );
}
```

- `onCommit` fires on the keyboard's action key or when the field loses focus; `imeAction="next"` moves to the next field instead.
- `keyboard` picks `"email"`, `"number"` (digits only), `"decimal"`, `"phone"` or `"password"`; `error` and `supportingText` show a message under the field.
- For an amount, `keyboard="decimal"` always reports the separator as a dot, and `grouping` shows `20,000` while `onChange` still says `20000`. `variant="plain"` drops the outline and the padding, and `style` sets the text style, for a large amount in a card the page draws.

## Loading data

There is no `fetch`. Requests go through the host with `http` from `tinyui-native`, and data a page shows is loaded with `resource`. **A component cannot be `async`**: it must return its node at once, so an `async` page is a build error.

```tsx src/pages/products.tsx
import { Button, Column, For, Loading, resource, Show, Text } from "tinyui-core";
import { http } from "tinyui-native";

interface Product {
    id: string;
    name: string;
}

export default function Products() {
    const [products, { loading, error, refetch }] = resource(async () => (await http.get<{ items: Product[] }>("/products")).body.items);
    return (
        <Column width="fill" height="fill" padding={16} gap={8}>
            <Show when={loading()}>{() => <Loading />}</Show>
            <Show when={!loading() && error() !== undefined}>
                {() => (
                    <Column width="fill" gap={8}>
                        <Text text="Could not load products" />
                        <Button text="Retry" onClick={() => void refetch().catch(() => {})} />
                    </Column>
                )}
            </Show>
            <For each={products() ?? []} key={(product) => product.id}>
                {(product) => <Text text={product().name} />}
            </For>
        </Column>
    );
}
```

- `resource(fetcher)` calls `fetcher` right away. `data()` is `undefined` until the first result; `loading()`, `error()` follow the request; `refetch()` asks again and returns a Promise of the result; only the newest request's result is kept.
- `resource(source, fetcher)` refetches whenever `source()` changes, and passes it to `fetcher`: `resource(() => props.id, (id) => …)`. `{ lazy: true }` waits for the first `load()` or `refetch()`.
- `http.get(url, options)`, `http.post(url, body, options)`: a 2xx answer resolves `{ status, headers, body }`, with JSON already parsed; anything else rejects with a `HostError` that carries `status` and `body`.
- Requests that need the signed-in user go through a channel the host registers: `const api = http.client("app")`, then `api.get(…)`. The name must be a string literal; which channels exist is up to the host.

## Doing something: action

What a button does, when it takes time (submit, send a code), is an `action`: it runs one at a time, and a second tap while it runs does nothing.

```tsx src/pages/signup.tsx
import { action, Button, Column, signal, TextField } from "tinyui-core";
import { http, navigation, ui } from "tinyui-native";

export default function Signup() {
    const [email, setEmail] = signal("");
    const [submit, submitting] = action(async () => {
        // read once: after an await, email() is whatever the field holds by then
        const address = email();
        if (!address.includes("@")) return void ui.toast("Enter a valid email");
        try {
            await http.post("/signup", { email: address });
        } catch {
            return void ui.toast("Sign up failed");
        }
        navigation.replace("shop/welcome", { name: address });
    });
    return (
        <Column width="fill" padding={16} gap={12}>
            <TextField width="fill" placeholder="Email" keyboard="email" onChange={(e) => setEmail(e.text)} />
            <Button text="Sign up" width="fill" enabled={!submitting()} onClick={() => void submit()} />
        </Column>
    );
}
```

- `running()` (here `submitting()`) is true while it runs: use it to disable the button or show progress.
- A signal read after an `await` gives its value at that moment. Read what the request is about once, before the first `await`, as `address` above.
- When the page closes, its code stops with it: nothing after a pending `await` runs, so there is no stale navigation to guard against.
- **Handle failures inside the action.** Handlers call it as `void submit()`, so an error it lets out reaches no one and is reported as an unhandled rejection.
- `actionLock()` shares one lock between several actions that must not overlap: `action(fn, { lock })`.

## Timers

`setTimeout`, `setInterval` and their `clear…` are globals. A timer outlives the part of the page that started it unless you clear it, so clear it in `onCleanup`:

```tsx src/pages/resend.tsx
import { Button, Column, onCleanup, signal } from "tinyui-core";

export default function Resend() {
    const [left, setLeft] = signal(0);
    let timer: ReturnType<typeof setInterval> | undefined;
    const stop = () => {
        clearInterval(timer);
        timer = undefined;
    };
    onCleanup(stop);
    function send() {
        stop(); // a second tap before the button turns off must not start a second interval
        setLeft(30);
        timer = setInterval(() => {
            setLeft(left() - 1);
            if (left() === 0) stop();
        }, 1000);
    }
    return (
        <Column width="fill" padding={16}>
            <Button text={left() > 0 ? `Resend in ${left()}s` : "Send code"} enabled={left() === 0} onClick={send} />
        </Column>
    );
}
```

An interval is not a clock: each tick comes a little late. To measure time, compare `Date.now()`.

## Navigation

```tsx src/pages/catalog.tsx
import { Column, For, Row, signal, Text } from "tinyui-core";
import { navigation } from "tinyui-native";

const PRODUCTS = [
    { id: "p1", name: "Green tea" },
    { id: "p2", name: "Honey" },
];

export default function Catalog() {
    const [added, setAdded] = signal(0);
    // every close of shop/detail arrives here; null when it closed without a result
    navigation.onResult("shop/detail", (result) => {
        if (result?.added) setAdded(added() + 1);
    });
    return (
        <Column width="fill" padding={16} gap={8}>
            <Text text={`Added: ${added()}`} style="titleMedium" />
            <For each={PRODUCTS} key={(product) => product.id}>
                {(product) => (
                    <Row width="fill" paddingVertical={12} onClick={() => navigation.push("shop/detail", { id: product().id })}>
                        <Text text={product().name} />
                    </Row>
                )}
            </For>
        </Column>
    );
}
```

```tsx src/pages/detail.tsx
import { Button, Column } from "tinyui-core";
import { navigation } from "tinyui-native";

export type Result = { added: boolean };

export default function Detail(props: { id: string }) {
    const close = (result: Result) => navigation.pop(result);
    return (
        <Column width="fill" padding={16} gap={8}>
            <Button text={`Add ${props.id}`} onClick={() => close({ added: true })} />
        </Column>
    );
}
```

- Page names are full: `"shop/detail"`, never `"detail"` or a path. After `tinyui check`, a wrong name or wrong params is a type error.
- `navigation.push(page, params)` opens a page; `navigation.replace(page, params)` closes this one and opens another in its place; `navigation.pop(result)` closes this one.
- `navigation.onResult(page, fn)` is called once for every close of that page, with its `Result`, or `null` when it closed without one (the user went back). Register it while the page is built.
- A flow of several pages closes as a whole with `{ since: "<its first page>" }`: `navigation.pop(result, { since: "shop/signup" })`.
- `BackHandler` intercepts the back gesture while `enabled`, for "discard your changes?".

## Strings in several languages

Strings live in `i18n/<locale>.json` (`{ "welcome.title": "Welcome, {name}" }`), with `defaultLocale` in `tinyui.config.json`. `i18n.t` is read like state: **call it in the JSX**, so the text follows when the user switches language.

```json i18n/en.json
{
    "welcome.title": "Welcome, {name}",
    "welcome.continue": "Continue"
}
```

```tsx src/pages/welcome.tsx
import { Button, Column, Text } from "tinyui-core";
import { i18n, navigation } from "tinyui-native";

export default function Welcome(props: { name: string }) {
    return (
        <Column width="fill" padding={16} gap={12}>
            <Text text={i18n.t("welcome.title", { name: props.name })} style="headlineSmall" />
            <Button text={i18n.t("welcome.continue")} onClick={() => navigation.pop()} />
        </Column>
    );
}
```

- Every language file has the same keys and the same `{placeholders}`; the build checks it. After `tinyui check`, a wrong key or a missing placeholder is a type error.
- There is no `Intl`. Dates: `i18n.formatDate(ms, "yyyy-MM-dd HH:mm")` in the user's time zone, `i18n.parseDate(text, pattern)` back. No plural rules and no number formatting.

## Toasts and dialogs

```ts
void ui.toast("Saved");                                            // Promise<"action" | "dismissed">
const ok = await ui.confirm({ message: "Discard your changes?" }); // Promise<boolean>
await ui.alert({ title: "Offline", message: "Try again later" });
const day = await ui.pickDate({ min: "2026-01-01" });              // "2026-12-07" | null
```

They come from `tinyui-native`, are drawn by the host, and need no component on the page.

## Keeping data

| Keep | Use |
|---|---|
| for this page only | a `signal` |
| across the pages of the App, until it quits | `store.get` / `store.set` / `store.watch` (`tinyui-native`) |
| on the device, for this package | `storage.get` / `storage.set`; about 1 MB per package, not encrypted |
| a response to show at once next time, refreshed in the background | `cached(key, fetcher)`, which is `resource` backed by `storage` |

Never keep tokens or passwords in `storage`; requests that need the user go through the host's channel ([Loading data](#loading-data)).

## Coming from React or Solid

| You would write | In TinyUI |
|---|---|
| `useState`, `useEffect`, `useMemo` | `signal`, `effect`, `memo`, called once in the body |
| `{count}` in JSX, `count` in a variable | `count()`, read in the JSX ([Components run once](#components-run-once)) |
| `function C({ title })`, `{...props}` | `props.title`, props listed ([Props are live](#props-are-live)) |
| `{cond && <A />}`, `{a ? <A /> : <B />}`, `{list.map(…)}` | `<Show>`, `<For>` ([Children never change](#children-never-change)) |
| `<Text>Hello</Text>` | `<Text text="Hello" />` |
| return `<>…</>`, an array, `null` | one node, usually a `Column` ([Exactly one node](#exactly-one-node)) |
| `async function Page()`, `fetch` | `resource`, `http` ([Loading data](#loading-data)) |
| `<input value={v} onChange={…}>` | `<TextField onChange={…}>` plus `setText` through a ref ([Text fields](#text-fields)) |
| `<div>`, `<span>`, CSS, `className`, `style={{…}}` | `Column`, `Row`, `Box`, `Text` and their props (`components.md`) |
| `key` on each element | `key` on `For`, a function of the item |
| `router.push("/detail?id=1")` | `navigation.push("shop/detail", { id: "1" })` |
| a context provider | a `signal` at module level, or `store` across pages |
| `thunk(…)`, from reading the types | never written by hand: the build adds it |

What is the same: TSX, TypeScript, components as functions, `onClick={() => …}` handlers, plain-JS npm packages and modules of your own.

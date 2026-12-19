import { Column, For, onCleanup, Show, signal, Text, TextField } from "tinyui-core";
import { http } from "tinyui-native";

interface Product {
    id: string;
    name: string;
}

type State =
    | { kind: "idle" }
    | { kind: "found"; query: string; results: Product[] }
    | { kind: "failed" };

export default function Search() {
    const [state, setState] = signal<State>({ kind: "idle" });
    let timer: ReturnType<typeof setTimeout> | undefined;
    // counts searches, so an answer that arrives after a newer search began is dropped
    let latest = 0;
    onCleanup(() => clearTimeout(timer));

    async function search(query: string) {
        const mine = ++latest;
        try {
            const { body } = await http.get<{ results: Product[] }>(`/search?q=${encodeURIComponent(query)}`);
            if (mine === latest) setState({ kind: "found", query, results: body.results });
        } catch {
            if (mine === latest) setState({ kind: "failed" });
        }
    }

    function typed(text: string) {
        clearTimeout(timer);
        const query = text.trim();
        if (query === "") {
            latest++;
            setState({ kind: "idle" });
            return;
        }
        timer = setTimeout(() => void search(text), 300);
    }

    const results = () => {
        const s = state();
        return s.kind === "found" ? s.results : [];
    };
    const message = () => {
        const s = state();
        return s.kind === "failed" ? "Search failed" : s.kind === "found" && s.results.length === 0 ? `No results for "${s.query}"` : "";
    };

    return (
        <Column width="fill" height="fill" padding={16} gap={12}>
            <TextField width="fill" placeholder="Search products" onChange={(e) => typed(e.text)} />
            <Show when={message() !== ""}>{() => <Text text={message()} color="onSurfaceVariant" />}</Show>
            <For each={results()} key={(product) => product.id}>
                {(product) => <Text text={product().name} width="fill" paddingVertical={8} />}
            </For>
        </Column>
    );
}

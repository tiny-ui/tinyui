import { For, Option, Select, signal } from "tinyui-core";

const COUNTRIES = [
    { code: "FR", name: "France" },
    { code: "JP", name: "Japan" },
    { code: "BR", name: "Brazil" },
];

export default function Example() {
    const [country, setCountry] = signal("");
    return (
        <Select width="fill" label="Country" value={country()} onSelect={(e) => setCountry(e.value)}>
            {/* the choices of a Select, Menu, Tabs or IndexBar; a list of them comes from <For> */}
            <For each={COUNTRIES} key={(c) => c.code}>
                {(c) => <Option value={c().code} text={c().name} />}
            </For>
        </Select>
    );
}

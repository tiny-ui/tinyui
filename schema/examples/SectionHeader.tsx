import { For, LazyColumn, SectionHeader, Text } from "tinyui-core";

type Row = { key: string; title: string } | { key: string; name: string };

const ROWS: Row[] = [
    { key: "h:A", title: "A" },
    { key: "ada", name: "Ada" },
    { key: "alan", name: "Alan" },
    { key: "h:G", title: "G" },
    { key: "grace", name: "Grace" },
];

export default function Example() {
    return (
        <LazyColumn width="fill" height="fill">
            {/* headers are rows of the same list as what they head */}
            <For each={ROWS} key={(row) => row.key}>
                {(row) => {
                    const r = row();
                    return "title" in r
                        ? (
                            <SectionHeader width="fill" height={36} paddingHorizontal={16} background="surfaceVariant" align="centerStart">
                                <Text text={r.title} style="bodySmall" />
                            </SectionHeader>
                        )
                        : <Text text={r.name} width="fill" padding={16} />;
                }}
            </For>
        </LazyColumn>
    );
}

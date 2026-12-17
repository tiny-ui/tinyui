import { Button, Column, ref, signal, Tab, TabPager, Text, type TabPagerCommands } from "tinyui-core";

export default function Example() {
    // the pager owns which tab shows; this is only what the page last heard
    const [tab, setTab] = signal("open");
    const pager = ref<TabPagerCommands>();
    return (
        <Column width="fill" height="fill">
            <Button text={`Showing ${tab()}: go to closed`} variant="text" onClick={() => pager.cmd("select", { value: "closed" })} />
            <TabPager ref={pager} width="fill" weight={1} initialValue="open" onChange={(e) => setTab(e.value)}>
                <Tab value="open" text="Open">
                    <Text text="Open orders" padding={16} />
                </Tab>
                <Tab value="closed" text="Closed">
                    <Text text="Closed orders" padding={16} />
                </Tab>
            </TabPager>
        </Column>
    );
}

import { For, LazyColumn, PullToRefresh, signal, Text } from "tinyui-core";
import { http, ui } from "tinyui-native";

interface Post {
    id: string;
    title: string;
}

interface FeedPage {
    items: Post[];
    nextPage: number | null;
}

export default function Feed() {
    const [posts, setPosts] = signal<Post[]>([]);
    // the page to ask for at the end of the list; null after the last one
    let next: number | null = 1;
    let loading = false;

    async function load(pageNumber: number, replace: boolean) {
        loading = true;
        try {
            const { body } = await http.get<FeedPage>(`/feed?page=${pageNumber}`);
            setPosts(replace ? body.items : [...posts(), ...body.items]);
            next = body.nextPage;
        } catch {
            void ui.toast("Could not load the feed");
        } finally {
            loading = false;
        }
    }

    function more() {
        if (!loading && next !== null) void load(next, false);
    }

    void load(1, true);

    return (
        <PullToRefresh width="fill" height="fill" onRefresh={() => { void load(1, true); }}>
            <LazyColumn width="fill" height="fill" onReachEnd={more}>
                <For each={posts()} key={(post) => post.id}>
                    {(post) => <Text text={post().title} width="fill" padding={16} />}
                </For>
            </LazyColumn>
        </PullToRefresh>
    );
}

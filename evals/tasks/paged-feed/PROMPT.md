Add a feed page to this project, in `src/pages/feed.tsx`.

The feed comes in pages from the host's HTTP capability: `GET /feed?page=1` answers with JSON like

```json
{ "items": [{ "id": "a1", "title": "First post" }], "nextPage": 2 }
```

`nextPage` is the number of the page to ask for next, or `null` when there is none.

- When the page opens it loads page 1 and lists the posts in a scrolling list, each showing its title.
- When the user scrolls to the end of the list, the next page is loaded and its posts are added after the ones already listed. While a page is being loaded, reaching the end again does not ask for it a second time. After the last page, reaching the end asks for nothing.
- Pulling the list down refreshes it: page 1 is loaded again and, once it arrives, replaces everything listed. The refresh indicator shows until then.
- When loading a page fails, the page shows the toast `Could not load the feed` and keeps what it was listing.

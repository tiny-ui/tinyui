Add a search page to this project, in `src/pages/search.tsx`.

- It has a text field with the placeholder `Search products`.
- The page searches as the user types, but not on every keystroke: it waits until the user has stopped typing for 300 milliseconds, then sends `GET /search?q=<what the field holds>` through the host's HTTP capability, with the text URL-encoded. The answer is JSON like `{ "results": [{ "id": "p1", "name": "Green tea" }] }`.
- The results are listed under the field, each showing its name. When a search finds nothing, the page shows the text `No results for "<the text searched>"`.
- Text that is empty or only spaces searches nothing: no request is sent, and the page lists nothing and shows no message.
- When a search fails, the page shows the text `Search failed`, which goes away with the next search.

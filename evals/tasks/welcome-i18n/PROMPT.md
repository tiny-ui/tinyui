Add a welcome page to this project, in `src/pages/welcome.tsx`. Its texts come in English and Spanish, with English as the language the project falls back to.

The page is opened with the props `name: string` and `unread: number`.

| | English | Spanish |
| --- | --- | --- |
| Greeting | `Welcome, Ana!` | `¡Hola, Ana!` |
| Unread line | `You have 3 new messages` | `Tienes 3 mensajes nuevos` |
| Button | `Continue` | `Continuar` |

- `Ana` and `3` stand for the page's `name` and `unread`.
- The texts follow the App's language: Spanish when it is `es`, English when it is `en` or any language the project has no texts for. They change with it while the page is open.
- Tapping the button closes the page.

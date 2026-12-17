Add a note editor page to this project, in `src/pages/note.tsx`.

The page is opened with the prop `text: string`, the note as it was saved.

- It has a text field holding the note, starting with `text`, and a button labelled `Save`.
- `Save` is disabled while the field holds exactly what was saved. Tapping it closes the page and hands `{ "text": "<what the field holds>" }` back to the page that opened it.
- While the field holds something other than what was saved, pressing system back does not close the page straight away: the page asks for confirmation with the message `Discard your changes?`. If the user confirms, the page closes handing nothing back. If not, the page stays as it is.
- While the field holds exactly what was saved, system back is left alone and closes the page as usual.

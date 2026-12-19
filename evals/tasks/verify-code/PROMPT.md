Add a code entry page to this project, in `src/pages/code.tsx`.

- It shows the text `Enter the 6-digit code` and a field of six digit cells.
- As soon as the sixth digit is entered, the page sends `POST /verify` through the host's HTTP capability with the JSON body `{ "code": "<the six digits>" }`. The field is disabled while the request is on its way.
- When the request succeeds, the page replaces itself with the page `shop/home`.
- When the server answers with status 400, the code was wrong: the page shows the text `Wrong code, try again`, empties the field, and the user can enter another code. The text goes away when the user starts typing again.
- Any other failure shows the toast `Something went wrong` and leaves what the user typed in the field.

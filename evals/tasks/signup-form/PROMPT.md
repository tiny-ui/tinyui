Add a sign-up page to this project, in `src/pages/signup.tsx`.

- It has a text field with the placeholder `Email`, a text field with the placeholder `Password`, and a button labelled `Sign up`.
- Tapping `Sign up` checks both fields. An email without an `@` gets the message `Enter a valid email` shown with the email field; a password shorter than 8 characters gets `At least 8 characters` shown with the password field. Both can show at once. While either check fails, nothing is sent.
- A field's message goes away as soon as the user edits that field.
- When both pass, the page sends `POST /signup` through the host's HTTP capability with the JSON body `{ "email": …, "password": … }`. `Sign up` is disabled while the request is on its way.
- When the request succeeds, the page shows the toast `Account created` and replaces itself with the page `shop/home`.
- When it fails, the page shows the toast `Sign up failed` and `Sign up` can be tapped again.

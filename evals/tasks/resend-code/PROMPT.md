Add a verification page to this project, in `src/pages/verify.tsx`.

- It has one button, labelled `Send code`.
- Tapping it shows the toast `Code sent` and starts a 30 second wait. During the wait the button is disabled and its label counts down once a second: `Resend in 30s`, `Resend in 29s`, and so on down to `Resend in 1s`.
- When the wait is over the button is enabled again and labelled `Send code`, and tapping it starts over.
- Closing the page during the wait leaves no timer running.

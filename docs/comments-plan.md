# Comments and activity

Step 6 of docs/full-parity-plan.md. Reading only: nothing here posts, likes or reports.

- **Comments:** `next` for a video names a Comments tab with a token; `next` with that token gives the orders (Top, Newest), 20 comments and the token of the next 20. The words are `commentEntityPayload` entities, matched by id to the list. Each thread has a token for its replies, asked only when opened. A sheet from the player's menu and from a song's menu.
- **Activity:** `browse FEmusic_activity_feed`, answers a message signed out and HTTP 500 for the one signed-in account it was tried with. There is no button for it: it would only show an error. `LikeProbe.shape` (debug builds) logs the names of the parts of a page, never their contents.
- Not included: writing comments, comments under an album, notifications.

Tests: the token, a page with header, order and next, replies, a video without comments, a page with only a message.

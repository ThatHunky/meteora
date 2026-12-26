# Podcasts, uploads and accounts

Step 4 of docs/full-parity-plan.md. API facts: docs/api-notes.md, "Player extras, pages and podcasts".

## Podcasts

- A show is a `MusicItem.Playlist` whose browse id starts with `MPSP`; the rest of that id is the playlist of its episodes. Its page is the playlist page with episodes as rows. An episode is a `Song` with an `Episode` (show, date, length, description, percentage heard).
- Search gets Podcasts and Episodes; Library gets Podcasts (YouTube puts New episodes and Episodes for later there as playlists).
- Phone playback goes on where an episode was left (`ResumeStore`, on this phone only) and can trim silence. Speed is in the player's menu.
- Not included: downloading new episodes by itself, sending the position back to YouTube.

## Uploads

- Library → Uploads lists and plays the account's own tracks. The anonymous stream call cannot see private tracks, so a failed one is tried signed in at every quality.
- Uploading: `MusicUploader`, the web player's two requests, only after the owner picks a file. The cookies go to `upload.youtube.com` only.

## Accounts

- Settings → Account lists the account's channels (`account/accounts_list`). The chosen one is sent as `X-Goog-PageId`, stored encrypted, and everything of the account is read again.
- Another Google account still means signing out and in.

## Tests

Episode rows, a show's page and next page, search rows, accounts, which files and addresses the uploader takes, what is worth resuming.

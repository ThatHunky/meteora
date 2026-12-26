# pear-desktop ("YouTube Music" by th-ch) as a second PC player

Meteora pairs with one PC. That PC may now run YTMDesktop or pear-desktop (its `api-server` plugin). The rest of the app sees the same `PlaybackState` and `Command`s either way.

## What was measured (3.12.1, a throwaway profile, 2026-12-26)

- `GET /doc` answers without a token, so it is how a player is recognised.
- The socket refuses a missing token with close code 1008. It sends `PLAYER_INFO` on connect, then the position once a second, and says nothing about the queue or likes.
- **Playing something new:** clear the queue, add the song, wait until the queue has it, jump to index 0. First sound order: 0.4 s. What was playing goes on until the jump. An unknown id is dropped without an error, so the queue stays empty.
- **Songs added quickly land out of order**, because each one is a request of its own inside the player. They are added with a pause between, read back once and moved into place.
- **Volume:** the value set is the slider, the value reported is `(16^(x/100) - 1) / 15` of it. Meteora undoes that.
- **Repeat** goes NONE, ALL, ONE, NONE with each press.
- **Shuffle** only turns its flag on: neither the queue nor what plays next changed in three tries. Meteora moves the coming songs itself.

## Shape

- `companion/pear/PearClient.kt`: HTTP and the socket. `PearState.kt`: what the player said, and how it maps onto `PlaybackState`. `PearSession.kt`: one connection, commands, filling the queue.
- `data/PairedPcStore.kt`: `PcKind`, YTMDesktop for pairings that have none. `data/PlayerRepository.kt`: picks the session by kind.
- `ui/pairing/*`, `companion/discovery/LanScanner.kt`: a sweep of port 26538, a typed address tried as both, a page saying "press Allow on the PC".
- The id sent at pairing is random and thrown away: whoever knows it gets a token without a question.

## Limits

The queue changed on the PC shows here only at the next track. Lists are cut at 100 songs. No albums' or playlists' own page on the PC. HTTPS mode is not supported.

## Tests

The volume curve, socket messages, the queue's indexes with a song in it twice, commands and queue filling against a fake server that adds out of order; on the phone against the real player over `adb reverse`.

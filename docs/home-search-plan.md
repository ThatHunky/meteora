# Home, Explore and Search

Step 3 of docs/full-parity-plan.md. API facts: docs/api-notes.md, "Player extras, pages and podcasts".

## What

| Feature | How |
|---|---|
| Home goes on when scrolled | `PageLoader` (written for `BrowsePageScreen`) reads `BrowsePage.next` when the end shows |
| Home's mood chips | `ChipRow` from the page's own chips; the chosen one again takes it off |
| "More" on a Home shelf | the shelf's own link, as on artist pages |
| Explore: new releases, charts, moods and genres | shown on the Search tab while nothing is typed; its buttons open `PageRoute` |
| Search filters: videos, community and featured playlists, profiles | the answer's own chips, recognised by the start of their `params`, so it works in every language |
| Search results go on when scrolled | `musicShelfContinuation`, filtered results only: unfiltered ones have no more |
| Recent searches | kept on the phone (`SearchHistory`, 20), removable one by one or all |
| Voice search | the system's speech recogniser |

Podcast and episode filters come with podcasts (step 4). Not included: choosing the country of the charts.

## Files

- `ytm/`: `SearchFilter` gets a `code`; `SearchResults` gets `filters` and `next`; `YtmClient.search(query, params)`, `moreResults(token)`.
- `data/SearchHistory.kt`; `ui/browse/BrowseViewModels.kt` (`SearchViewModel`); `SearchScreen.kt`; `HomeLibrary.kt`.

## Rules

- A changed filter uses the params the answer gave for this query, and the fixed ones only before any answer.
- Rows already shown are not repeated by a later page.
- Recent searches never leave the phone and are not logged.

## Tests

Filter recognition by params, next page and rows of a continuation, history order, limit and removal.

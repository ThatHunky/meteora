# Now Playing: layout review and redesign

2026-12-26. Asked for by the owner: the volume slider at the bottom fights the system gestures, and the queue at the top is hard to reach.

## Review

| Found | Now |
|---|---|
| The volume slider was the last row, 16 dp above the home gesture; a drag there could switch apps | Under the "Playing on" chip at the top, next to the device it belongs to. The hardware keys already set the PC's volume, so it need not be in reach |
| Queue, Lyrics and ⋮ were in the top corner | A bottom row in thumb reach: Download, Lyrics, Queue, ⋮. Only taps there, no drags |
| Nothing kept the last row off the gesture area beyond the navigation bar | The bottom padding also covers the system's gesture inset |
| Swiping up did nothing | Swiping up on the player opens the queue; down still closes the player |
| Download, Dislike and Like had a line of their own | Like and Dislike sit beside the title; that line's height goes to the cover |
| Near the edges a seek or volume drag could be taken as Back | Both bars are excluded from the system's edge gesture |
| Landscape used the portrait column: the controls alone are taller than the screen | Two halves: device, volume and cover on the left, title and controls on the right |

Order, top to bottom: collapse and device; volume (PC only); cover or video; title with Dislike and Like; seek bar; transport; Download, Lyrics, Queue, ⋮.

Not changed: the mini player, the queue sheet, the lyrics page, full-screen video.

## Check on a phone

Portrait and landscape, gesture and three-button navigation, all five looks (Terminal's words are the widest), Ukrainian, large font, PC and phone target, a long title, video mode.

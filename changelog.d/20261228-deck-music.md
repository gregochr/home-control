### Added — the deck follows the music list

With `deck.music-url` and `deck.variables.music-entries` set, the deck adapter keeps each entry's label, item and
play body in Companion variables, so a button plays whatever the list says now. Nothing is emptied when the music
service is away. A key's play body is emptied while its label and item change, so the two never disagree. Both keys are optional; without them the adapter behaves as before.

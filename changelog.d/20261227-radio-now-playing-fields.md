### Fixed — a station's list of fields is read, not shown raw

Some stations send their now-playing text as a list of fields (`…|TYPE=SNG|TITLE …|ARTIST …|ALBUM …`), and `track.title` showed it whole. It now gives `title`, `artist` and `album`. Any other text is as before.

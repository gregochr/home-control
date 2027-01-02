### Fixed — a speaker that keeps failing one request is not read in full without end

A Sonos speaker that reset or refused one request, and answered the others, was marked offline and online again over and
over, and was read in full on every return. It could be sent thousands of requests a minute. The reads a return asks for
are now at least 10 seconds apart for each speaker.

One case is not bounded: a home with one speaker that refuses (401) its grouping or its favourites, and answers the
other after the refusal, is still asked for both without pause. A second speaker stops it. See the backlog.

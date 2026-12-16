### Added — outside art follows one checked redirect

An art host that answers `301`, `302`, `303`, `307` or `308` with one `Location` (the Sonos image service does, for
talkSPORT and talkSPORT 2, sending the service to a public CDN) no longer leaves the favourite with a lettered tile.
sonos-service follows that one redirect, but only after the target passes every outside-art rule again (https only, no
IP literal or port, a public pinned address from a fresh lookup, the `listed` setting, the path rules), under the same
deadline and with its own rate token, lookup and slots; a second redirect, a speaker's redirect and anything else is
still refused as `no-art`. Under `sonos.art.outside: listed` the redirect target's host must be listed too. The art
fetch's DEBUG line now says whether a redirect was followed, and never names its target (ADR-0034, step 8g).

### Fixed — art from hosts that send image/jpg

Favourite art on CloudFront (Classic FM) was refused and answered 404 `no-art`, because the host labels its JPEGs
`Content-Type: image/jpg`, which is not a standard name. `image/jpg` is now accepted as an alias of JPEG for art fetched
from an outside host or a speaker; the bytes must still be a JPEG, and the service still answers `image/jpeg`. Each art
fetch's DEBUG log line now also says whether the source was a speaker or an outside host.

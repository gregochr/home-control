### Added — the admin app has a Music page (step 12.3e)

`/music` shows the list music-service holds, how it stands and what is wrong with `music.yaml`, and searches Apple Music
for albums and tracks (or takes a share link), giving the lines to copy into the file. It changes nothing. A search runs
only for a request from the page itself, so another website cannot spend Apple's limit. music-service also gets a
health dot and card. New, optional `admin.music-url` in `config.yaml` (default `http://127.0.0.1:8785`; blank turns it
off). The admin app's `Content-Security-Policy` is now `form-action 'self'`.

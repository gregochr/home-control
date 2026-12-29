### Added — Global Player stations play by their number

`POST /v1/rooms/{room}/item` takes `{"provider":"global-player","type":"station","id":"global_svc_<n>"}`: the station
plays with no Sonos favourite, through the radio relay where it can, and the room's state names it. It is called by your `title`,
else by a favourite of the station, else by its id. The catalogue says
the item each favourite's address names (`favourites[].item`) and what can be played (`items`), and the admin app's Music page
lists the stations with the lines to copy into `music.yaml`. Favourites play as before.
The deck's play buttons now send the entry's name as the title, when it is made of letters, digits, spaces and plain
punctuation.

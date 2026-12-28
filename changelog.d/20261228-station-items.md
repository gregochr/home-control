### Added — Global Player stations play by their number

`POST /v1/rooms/{room}/item` takes `{"provider":"global-player","type":"station","id":"global_svc_<n>"}`: the station
plays with no Sonos favourite, through the radio relay where it can, and the room's state names it. The catalogue says
which station a favourite is (`favourites[].item`) and what can be played (`items`), and the admin app's Music page
lists the stations with the lines to copy into `music.yaml`. Favourites play as before.

### Changed — the relay knows a Global Player station by its number

What the radio relay learns of a Global Player station is now kept by the station (service 279 and number), not by the
favourite. Two favourites of one station, under different accounts too, share one learned address and one verdict: a
station that falls silent or cannot be relayed does so for both, and one learned from either is ready for the other.
Each room is still given back the favourite it was played with. Other stations behave as before.
A Global Player favourite edited to another station leaves a room already on the relay playing the old one. A room that
was paused, or whose play crossed the moment the station was learned, is now moved to the relay too, and one room's
failed play or read no longer takes the station from, or holds it back for, another.
Nothing is moved to the relay within 10 s of a command for the room's group, and a room whose speaker will not take a
station is no longer moved to it again and again.
Whatever goes wrong, a room is moved at most twice an hour and then left alone until it is played again, and a station
that is slow to give audio is never dropped from under a room that is being given its address.

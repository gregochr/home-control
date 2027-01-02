### Fixed — a failed read of the grouping is tried again after seconds, not minutes

After some minutes with no Sonos speaker to ask, the grouping or favourites could stay unknown for up to 5 minutes after one failed read. A retry that has no address to call no longer lengthens the wait, and any answered read of the grouping (a command's and a search's included) starts the grouping's wait again from one second.

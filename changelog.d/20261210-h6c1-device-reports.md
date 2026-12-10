### Changed — the platform owns the device sink (H6c.1, D3 first half)

`DeviceReports` (`register`, `report`, `occurrence`) is now in `platform-core`, and the starter provides one bean for any
service with a `ServiceDescriptor`. Sonos's `RoomStates` and Hue's `CatalogueService` report through it, and both
services' `QueueSink` and `DeviceSink` are deleted. A report goes through the resource's queue, so settling applies, and
an occurrence goes through the queues' own store. The reports take no lock of their own: each service still makes every
call under its one publication lock, and the lock order is documented on the interface and in AGENTS.md. ArchUnit in
each service keeps `DeviceReports` to the assembler and `CommandQueues` to `config`, `api` and `command`. No behaviour
or API change. ADR-0003 is amended; the ledger half of D3 is H6c.2.

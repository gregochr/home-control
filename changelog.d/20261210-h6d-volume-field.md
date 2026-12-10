### Changed — BREAKING API change: Sonos volume body field is now `volume` (H6d)

`PUT /v1/rooms/{room}/volume` and `PUT /v1/rooms/{room}/group-volume` now take `{"volume": 0-100}` instead of
`{"value": 0-100}`, matching the reported state field and the `volume` of a play request. A body that still sends
`value` is refused with a 400 problem (`volume must be an integer from 0 to 100`); unknown fields are still ignored.
There is no compatibility shim.

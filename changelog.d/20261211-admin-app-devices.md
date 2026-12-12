### Added — admin-app and its Devices page (8a)

A fourth app, `admin-app`, binds 127.0.0.1:8784 with no login and shows the Sonos rooms and the Hue rooms, zones and
scenes read-only, with a banner for a service that is down. Shared JSON and base-URL helpers moved from deck-adapter
into platform-core, the starter logs successful reads at DEBUG and runs its filters in a fixed order, and deploy,
release, compose and CI know the fourth image. Pacts `admin-app-sonos-service` and `admin-app-hue-service` are verified
by the services.

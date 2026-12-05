### Docs — What liminal and CineLight need

- **CineLight** only recalls a start or stop scene with a 10 s transition, and reads scenes, rooms, zones and the bridge's status. The plan already covers the recall; `GET /v1/catalogue` covers the reads.
- **liminal:** a Sonos play can now name its member rooms and a volume to set before audio starts, as one command. Group volume moves into v1. Hue transitions are no longer capped at 60 s.
- **Curved ramps** (cubic Hue fades, logarithmic volume) belong in the services. They are planned as step 9, after v1, along with the liminal bugs found on the way.
- **Admin screens** are mocked up and planned as step 8, after v1. `GET /v1/commands` lists recent outcomes with the calling client.

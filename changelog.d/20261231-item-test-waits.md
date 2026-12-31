### Tests — sonos-service endpoint tests wait for the commands they start

A command a test left running could regroup the rooms under the next test of its class, whose play then failed. Each such test now waits for its command to succeed.

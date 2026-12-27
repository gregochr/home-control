### Fixed — a speaker that times out is checked, and one stall no longer takes it offline

A command's timeout never counted towards a speaker being offline, and two SUBSCRIBEs that stalled together could mark it offline at once. Now only a check of the speaker counts silence: any other timeout asks for one, and two silent checks 10 s apart mark it offline. A speaker that goes offline or returns is checked every 10 s for 2 minutes, and a NOTIFY or a discovery reply from one in doubt has it checked at once, so `online` changes sooner both ways.

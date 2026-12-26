### Fixed — a finished command no longer reads as still running

`GET /v1/commands/{id}` (and the `status` of a 202) could say `queued` or `running` just after a wait had already been
given the command's final outcome. A recorded outcome now wins. A command also no longer reads as unknown for the
moment in which a shutdown is dropping a stuck queue.

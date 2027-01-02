### Tests — a history store test no longer spins without an end

`RecoveryTest`'s stop-with-a-write-waiting case spun until a thread's state was `WAITING`, and waited on latches and
threads with no limit. It now waits, within the usual test patience, until each thread is queued for a lock, and
every other wait in it is bounded too.

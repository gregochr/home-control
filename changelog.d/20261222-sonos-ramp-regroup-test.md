### Tests — the Sonos ramp regroup tests no longer race the ramp's start write

Since a Sonos ramp writes its start level at once, `VolumeRampRegroupWaitTest` could move its manual clock before or
after that write was made, so one test failed now and then in the mutation-testing runs on main. Each test now waits
for the start write to finish before it holds a lock or moves the clock, so the point it parks is the ramp's next one.
Only tests changed.

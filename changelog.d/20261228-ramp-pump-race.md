### Tests — the ramp tests no longer let the clock pass over a step

A ramp test moves its clock by hand, and could move it on before a slow worker had finished the step before. The step
that fell due meanwhile was then, rightly, never written, and the test failed. The test helpers of both services now
move the clock only once every step due has settled, and a test that means a step to stay in flight says so. No
production code changes.

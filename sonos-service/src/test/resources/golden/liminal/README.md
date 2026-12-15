# Golden fixtures from liminal: sleep and wake volume ramps

- `sleep-ramp.json`: `SleepService.buildRampSchedule` for `LOGARITHMIC` from 40, 60 and 100 and `LINEAR` from 40 and 41,
  25 minutes each. Each step has the volume, liminal's delay before it, and its offset (the running sum of the delays).
- `wake-ramp.json`: liminal's alarm ramp (`AlarmJob.rampVolume`'s step count and interval, and `volumeAtStep`) for 10 to
  60 over 30 minutes and 0 to 5 over 2 minutes. Each step has the volume and its offset.

`LiminalSleepWakeComparisonTest` compares the service's `Schedule` with them (docs/STEP-9.md section 5).

- liminal commit: `61805b5f9f16995b9295fbc83cf3daef4dfa9660` (also in each fixture's `source.liminalCommit`).
- Generator: `LiminalSleepWakeGenerator.java.txt` beside this file. It is a plain text copy and is not built by this
  repository.

## How it was generated, and what is copied

`FadeCurve` (liminal's own class, `progressForVolume` included) was compiled from liminal's source at the commit above
(`git archive 61805b5 src/main`, read-only; nothing was changed or committed in liminal) and called by the generator.

**`SleepService` and `AlarmJob` could not be built stand-alone.** liminal's checked-out build output is older than the
commit, and the classes need most of the application's dependencies. So the generator holds **verbatim copies** of the
three pieces of liminal code it needs, each marked in the generator with its file and line numbers at the commit:
`SleepService.buildRampSchedule` (lines 536-574), `AlarmJob.volumeAtStep` (144-146) and the step count and interval of
`AlarmJob.rampVolume` (224-226). They were compared with the commit's source by script and are character for
character the same. The wake loop (`AlarmJob.java:232-246`) sleeps one interval and sets `volumeAtStep(...)` at each
step, so step `i` is at `i * intervalMs`, which the generator writes out.

```text
javac -proc:none -d classes LiminalSleepWakeGenerator.java FadeCurve.java
java -cp classes LiminalSleepWakeGenerator sleep 61805b5f9f16995b9295fbc83cf3daef4dfa9660 > sleep-ramp.json
java -cp classes LiminalSleepWakeGenerator wake  61805b5f9f16995b9295fbc83cf3daef4dfa9660 > wake-ramp.json
```

Do not edit the fixtures by hand; a deliberate change is a new fixture and a new commit hash here.

# Golden fixtures from liminal: the dusk fade

`dusk-fade.json` is what liminal's own `DuskLightFadeStepCalculator.calculateSteps` returned, as JSON, for a 35 minute
fade from brightness 254, 152, 100 and 1 on both curves (`ADVANCED` is the cubic, `SIMPLE` the linear). Each step has
the brightness level, the colour temperature (mirek), the offset from the fade's start and the transition to the next
step. `LiminalDuskComparisonTest` compares the service's `Schedule` with it (docs/STEP-9.md section 5).

- liminal commit: `61805b5f9f16995b9295fbc83cf3daef4dfa9660` (also in the fixture's `source.liminalCommit`).
- Generator: `LiminalDuskGenerator.java.txt` beside this file. It is a plain text copy and is not built by this
  repository. It calls liminal's classes and copies none of their logic.

## How it was generated

liminal's `DuskLightFadeStepCalculator`, `DuskLightFadeCalculator` and `FadeStep` were compiled from liminal's source at
the commit above (`git archive 61805b5 src/main`, read-only; nothing was changed or committed in liminal), against the
Spring jars liminal's own build produced, and the generator was run:

```text
javac -proc:none -d classes -cp spring-context.jar:spring-beans.jar:spring-core.jar \
    LiminalDuskGenerator.java DuskLightFadeStepCalculator.java DuskLightFadeCalculator.java FadeStep.java
java -cp classes LiminalDuskGenerator 61805b5f9f16995b9295fbc83cf3daef4dfa9660 > dusk-fade.json
```

Regenerating needs the same commit, so do not edit the fixture by hand. If liminal's calculator is ever changed, this
file keeps the curve the service was matched to, and a deliberate change is a new fixture and a new commit hash here.

### Changed — CI downloads Maven dependencies once, not once per job

On 2026-12-09 three CI jobs failed on HTTP 429 from Maven Central (the sonos-service image build and two PIT shards),
because every job with a cold cache downloaded at the same time. A new `deps` job (in `ci.yml` and in `image.yml`) now
fills one shared cache of `~/.m2/repository` and the Maven wrapper distribution, keyed on the poms and the wrapper
properties. The build and PIT jobs `needs:` it and restore the cache read-only, with no `cache: maven` of their own.
The image builds get the same cache as a `--build-context m2=...` (the Dockerfile's `m2` stage is empty without it, and
no `settings.xml` or credentials are copied). `.mvn/maven.config` adds Maven's own HTTP retries, including for 429 and
503, as defence in depth. No gate, threshold or test selection changed.

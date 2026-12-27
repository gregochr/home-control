### CI — every built image must start

The image workflow now starts each image it builds and requires it to become healthy, on a PR and again before a publish
pushes it, with `scripts/image-healthy.sh`. A library missing from a jar passed every test and only showed when the app
was started.

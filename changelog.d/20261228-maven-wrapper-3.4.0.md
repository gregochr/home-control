### CI — Maven wrapper 3.4.0

The wrapper jar left over from 3.3.2 is removed: 3.4.0 runs such a jar if it finds one, which broke the image build. `mvnw` now builds its own installer, so a first download of Maven needs a JDK. A download of Maven is now checked against its SHA-256 in `maven-wrapper.properties`.

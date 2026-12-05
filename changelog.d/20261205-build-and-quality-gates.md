### Added — Build skeleton and quality gates

A Maven multi-module build on Java 25 and Spring Boot 4.1 with every gate failing from the first commit:
Checkstyle (style plus size and complexity limits), ArchUnit, JaCoCo at 95% lines and 90% branches per class,
SpotBugs with FindSecBugs, and PIT at an 85% mutation score. CI adds changed-lines coverage, SonarCloud,
CodeQL, OWASP Dependency-Check, linting for workflows, the Dockerfile, YAML and shell scripts, and Dependabot with
auto-merge for minor and patch updates. The first module, `platform-common`, holds `ResourceKey`, the validated
key used for rooms and scenes in API paths and Companion variable names.

### Changed — Build and test dependencies updated

PIT moves to 1.31.1, OWASP Dependency-Check to 13.1.0 and springdoc to 3.3.1 (with its security fix GHSA-x95v-pjqx-w86x; the services use springdoc only in tests, so no running service was exposed). The committed OpenAPI documents are unchanged. Replaces Dependabot #160, #162 and #163.

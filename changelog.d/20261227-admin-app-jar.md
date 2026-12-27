### Fixed — the admin app starts again

The packaged admin app failed at start-up with a missing class: its pom declared `spring-boot-tomcat` and
`spring-boot-web-server` at test scope, which left both out of the jar. They are at run time scope now.

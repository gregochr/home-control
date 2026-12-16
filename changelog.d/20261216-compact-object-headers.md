### Changed — compact object headers in every JVM

Every service image now starts its JVM with `-XX:+UseCompactObjectHeaders` (JEP 519, a product option in JDK 25), which
shrinks each object's header and so the heap. The unit tests, the Pact tests and PIT's mutation runs use the same flag,
and the image workflow checks that each built image carries it. There is no AppCDS or AOT cache in the images, so nothing
else needed the flag.

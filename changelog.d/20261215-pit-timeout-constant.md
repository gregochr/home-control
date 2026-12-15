### Changed — PIT's timeoutConstant is 12 s

The shared `pit` profile sets `timeoutConstant` to 12000 ms (default 4000), so mutants that only "died" by timing
out on a loaded machine are no longer counted as kills by accident. Thresholds and exclusions are unchanged.

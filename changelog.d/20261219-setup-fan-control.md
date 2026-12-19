### Changed — docs: SETUP §11, fan control on a Mac mini host

`docs/SETUP.md` gains a section for running the stack on a Mac mini under Ubuntu, which does not raise the fan on
its own: install and enable `mbpfan`, check that it is active and read the CPU temperature and fan speed, and undo
it. Skip it on any other host.

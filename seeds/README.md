# Seeds: VU programs that were not compiled into the build

`seeds/<game>/vu0/` and `seeds/<game>/vu1/` hold recorded VU programs (`<hash>_<entry>.bin`, the
format `PS2_VU_RECORD` / `PS2_VU0_RECORD` write) that a real run met without a compiled version.
The phone recorded them into its `game/vu0` and `game/vu1` folders; they are copied here.

The recompile workflow copies them into `games/<game>/vu0` and `games/<game>/vu1` after the
continuation state is restored and before `port.sh` runs `vurecomp` on those folders. A file that
is already there is kept. Adding a program means copying its `.bin` here; nothing else changes.

# Seeds: VU programs that were not compiled into the build

`seeds/<game>/vu0/` and `seeds/<game>/vu1/` hold recorded VU programs (`<hash>_<entry>.bin`, the
format `PS2_VU_RECORD` / `PS2_VU0_RECORD` write) that a real run met without a compiled version.
The phone recorded them into its `game/vu0` and `game/vu1` folders; they are copied here.

The recompile workflow copies them into `games/<game>/vu0` and `games/<game>/vu1` after the
continuation state is restored and before `port.sh` runs `vurecomp` on those folders. A file that
is already there is kept. Adding a program means copying its `.bin` here; nothing else changes.

## Where the phone puts them

The Android app records into its own external folder, so a person can take the files out with a file manager or
`adb pull`, without root:

    Android/data/org.ps2recomp.upandroid/files/vu-record/vu1/*.bin

(`setVectorProgramFolder` in `GameActivity.kt` opens the folder and `/files/vu-record/vu0` for VU0 before the game
starts.) Copy them here into `seeds/up/vu1/` and `seeds/up/vu0/`, and the next recompile compiles them into the build.
The `[fps]` line of the app's log says how many vector programs a run still had to interpret: `0` on a build with all
of them, a growing number on a build that is missing some.

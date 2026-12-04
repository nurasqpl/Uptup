// Link probe: a shared library with nothing in it but pcsx2_gs. Linking it with --no-undefined lists every symbol the
// GS needs from its host (the port's glue), so the glue can be written from that list (see the CI step that prints it).
extern "C" int up_pcsx2gs_probe() { return 0; }

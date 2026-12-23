package dev.cpchobby.emulator

/** [model] is the core's name for the machine. */
enum class Machine(val model: String, val title: String, val detail: String) {
    CPC464("464", "Amstrad CPC 464", "BASIC 1.0, the one with the tape deck"),
    CPC664("664", "Amstrad CPC 664", "BASIC 1.1, with a disk drive"),
    CPC6128("6128", "Amstrad CPC 6128", "BASIC 1.1, 128K, runs most games"),
    PLUS("6128+", "Amstrad 6128 Plus", "Also for GX4000 cartridges");
}

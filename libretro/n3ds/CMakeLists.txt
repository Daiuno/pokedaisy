# The desktop 3DS core: Azahar's own libretro core (third_party/azahar/src/citra_libretro, upstream 2126.2 + our patch),
# built as pokedaisy_3ds_libretro for the Linux / Windows / Mac hosts. docs/plans/macos-port.md's phase 2.
#   cmake -S libretro/n3ds -B build/n3ds [-DAZAHAR_DIR=<an Azahar checkout with its externals>]
# Like n3ds/ (the Android core): our patch applied once, the console's key blob forced off, and the configure refused if
# it comes back on. Only decrypted carts play.
cmake_minimum_required(VERSION 3.25)
project(pokedaisy_3ds_libretro C CXX)

if(NOT AZAHAR_DIR)
    get_filename_component(AZAHAR_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../third_party/azahar" ABSOLUTE)
endif()
if(NOT EXISTS "${AZAHAR_DIR}/CMakeLists.txt" OR NOT EXISTS "${AZAHAR_DIR}/externals/dynarmic/CMakeLists.txt")
    message(FATAL_ERROR "Azahar missing at ${AZAHAR_DIR} - run: git submodule update --init --recursive third_party/azahar")
endif()
include("${CMAKE_CURRENT_SOURCE_DIR}/../../third_party/patches/apply_azahar_patch.cmake")
execute_process(COMMAND git rev-parse HEAD WORKING_DIRECTORY "${AZAHAR_DIR}" OUTPUT_VARIABLE PK_AZAHAR_REV
    OUTPUT_STRIP_TRAILING_WHITESPACE RESULT_VARIABLE PK_AZAHAR_REV_RESULT)
if(NOT PK_AZAHAR_REV_RESULT EQUAL 0 OR NOT PK_AZAHAR_REV MATCHES "^[0-9a-f]+$")
    message(FATAL_ERROR "Can't read the Azahar submodule's commit (${AZAHAR_DIR})")
endif()

# Never the console's keys (as n3ds/src/main/cpp/CMakeLists.txt; scripts/check_azahar_patch.py checks both lines).
set(ENABLE_BUILTIN_KEYBLOB OFF CACHE BOOL "" FORCE)

set(ENABLE_LIBRETRO ON CACHE BOOL "" FORCE)
foreach(off ENABLE_TESTS ENABLE_DISCORD_RPC CITRA_WARNINGS_AS_ERRORS)
    set(${off} OFF CACHE BOOL "" FORCE)
endforeach()
# Software everywhere; Vulkan where the host can give the core a Vulkan context (MoltenVK on the Mac); OpenGL off on the
# Mac (Azahar's own CMake forbids it there).
set(ENABLE_SOFTWARE_RENDERER ON CACHE BOOL "" FORCE)

# Cross-building for Windows on Linux, Azahar calls its archiver by MXE's name, x86_64-w64-mingw32.<libtype>-gcc-ar (its
# CMakeLists.txt from a LIBTYPE it never sets; its src/ then uses it for thin archives). Another MinGW (Fedora's, the
# windows CI job's) has x86_64-w64-mingw32-gcc-ar instead: scripts/ci/windows.sh puts a link by MXE's name on PATH.
if(MINGW AND CMAKE_HOST_SYSTEM_NAME STREQUAL "Linux")
    if(NOT LIBTYPE)
        set(LIBTYPE STATIC CACHE STRING "")
    endif()
    string(TOLOWER "${LIBTYPE}" PD_LIBTYPE_LOWER)
    find_program(PD_MXE_GCC_AR x86_64-w64-mingw32.${PD_LIBTYPE_LOWER}-gcc-ar)
    if(NOT PD_MXE_GCC_AR)
        message(FATAL_ERROR "Azahar wants x86_64-w64-mingw32.${PD_LIBTYPE_LOWER}-gcc-ar on PATH: link it to your "
            "MinGW's gcc-ar (scripts/ci/windows.sh does)")
    endif()
    # MinGW's GCC with LTO left Crypto++'s vtable thunks in discarded sections ("defined in discarded section") and the
    # DLL wouldn't link.
    set(ENABLE_LTO OFF CACHE BOOL "" FORCE)
endif()

# GCC before 13 defines __FLT16_MANT_DIG__ in C++ without the _Float16 type it describes (it came to C++ in GCC 13), and
# Azahar's video_core/pica_types.h tests that macro: there the core takes its plain path instead. This keeps the Linux
# build on Ubuntu 22.04's GCC 12 and its libstdc++ (SteamOS's baseline).
if(CMAKE_CXX_COMPILER_ID STREQUAL "GNU" AND CMAKE_CXX_COMPILER_VERSION VERSION_LESS 13)
    add_compile_options($<$<COMPILE_LANGUAGE:CXX>:-U__FLT16_MANT_DIG__>)
endif()

add_subdirectory("${AZAHAR_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/azahar" EXCLUDE_FROM_ALL)

if(ENABLE_BUILTIN_KEYBLOB)
    message(FATAL_ERROR "ENABLE_BUILTIN_KEYBLOB is on: PokeDaisy never ships console keys")
endif()

# Our name for it: the hosts load pokedaisy_3ds_libretro.<so|dll|dylib> from beside themselves.
set_target_properties(citra_libretro PROPERTIES OUTPUT_NAME "pokedaisy_3ds_libretro"
    LIBRARY_OUTPUT_DIRECTORY "${CMAKE_BINARY_DIR}" RUNTIME_OUTPUT_DIRECTORY "${CMAKE_BINARY_DIR}")
add_custom_target(pokedaisy_3ds_libretro ALL DEPENDS citra_libretro)
# Only the libretro entry points (libretro/test/check_exports.sh): on ELF by a version script, as the DS core does.
if(NOT APPLE AND NOT WIN32)
    target_link_options(citra_libretro PRIVATE -Wl,--version-script=${CMAKE_CURRENT_SOURCE_DIR}/link.T)
endif()

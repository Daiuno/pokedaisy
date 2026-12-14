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

add_subdirectory("${AZAHAR_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/azahar" EXCLUDE_FROM_ALL)

if(ENABLE_BUILTIN_KEYBLOB)
    message(FATAL_ERROR "ENABLE_BUILTIN_KEYBLOB is on: PokeDaisy never ships console keys")
endif()

# Our name for it: the hosts load pokedaisy_3ds_libretro.<so|dll|dylib> from beside themselves.
set_target_properties(citra_libretro PROPERTIES OUTPUT_NAME "pokedaisy_3ds_libretro"
    LIBRARY_OUTPUT_DIRECTORY "${CMAKE_BINARY_DIR}" RUNTIME_OUTPUT_DIRECTORY "${CMAKE_BINARY_DIR}")
add_custom_target(pokedaisy_3ds_libretro ALL DEPENDS citra_libretro)

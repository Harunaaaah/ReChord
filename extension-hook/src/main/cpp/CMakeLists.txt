cmake_minimum_required(VERSION 3.28)
project(rechord_hook LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 23)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
add_compile_options(-fvisibility=hidden)

include(FetchContent)

# Every source is pinned by commit and checksum. Archives rather than Git: a
# clone with its nested submodules runs past the path length Windows allows,
# which is also why the names here are short.
macro(source name url hash)
    FetchContent_Declare(${name} URL ${url} URL_HASH SHA256=${hash} SOURCE_SUBDIR none ${ARGN})
    FetchContent_MakeAvailable(${name})
endmacro()

# LSPlant (LGPL-3.0), from the fork ReChord keeps its fixes on, with the two
# libraries it expects in place of its submodules: DexBuilder and phmap.
source(lsp https://github.com/jomzxc/LSPlant/archive/c3dc9bf91d4087f1de26a256ae137eafbe106ca0.tar.gz
    ee34ec49a71f3c21f884332374e806847be08019f1a94139f45088e1d59c1a7d)
set(LSPLANT_DIR ${lsp_SOURCE_DIR}/lsplant/src/main/jni)
source(dxb https://github.com/LSPosed/DexBuilder/archive/ac7fb2230954ee311808bad469b0db501f31bfb8.tar.gz
    23fdcd5e92acb74b4d0b1b77554c93077ec7255538d852124c9b794d88284efc
    SOURCE_DIR ${LSPLANT_DIR}/external/dex_builder)
source(phm https://github.com/greg7mdp/parallel-hashmap/archive/0cd57d29a959256ed66b2afdd1009928fc625d09.tar.gz
    88f37e8c06b034e972b65abcd55ebc753d49374be801006d98faec3f16512684
    SOURCE_DIR ${LSPLANT_DIR}/external/dex_builder/external/parallel_hashmap)
set(LSPLANT_BUILD_SHARED OFF CACHE BOOL "" FORCE)
add_subdirectory(${LSPLANT_DIR} lsplant)

# xDL (MIT), to find ART's functions by name in the loaded libart.so. Only its
# sources are wanted: its own CMake builds a separate shared library.
source(xdl https://github.com/hexhacking/xDL/archive/1e0b6254165a2ddcbd32f77a371700c69155acf8.tar.gz
    2f607de45e0dfd7b27dd3d291a9b82926d916d43f8b7682b00d3148ef3fcbca2)
set(XDL_DIR ${xdl_SOURCE_DIR}/xdl/src/main/cpp)

find_package(dobby REQUIRED CONFIG)

add_library(rechord_hook SHARED
    hook.cpp
    call_index.cpp
    xdl_prefix.c
    ${XDL_DIR}/xdl_iterate.c
    ${XDL_DIR}/xdl_linker.c
    ${XDL_DIR}/xdl_lzma.c
    ${XDL_DIR}/xdl_util.c)
set_target_properties(rechord_hook PROPERTIES CXX_SCAN_FOR_MODULES OFF)
target_include_directories(rechord_hook PRIVATE ${XDL_DIR} ${XDL_DIR}/include)
target_link_libraries(rechord_hook PRIVATE lsplant_static dobby::dobby log)
target_link_options(rechord_hook PRIVATE
    -Wl,-z,max-page-size=16384 -Wl,--gc-sections -Wl,--exclude-libs,ALL)

# See near_slots.cpp. Dobby has no setting for this, so its call is redirected.
if(ANDROID_ABI STREQUAL "x86_64")
    target_sources(rechord_hook PRIVATE near_slots.cpp)
    target_link_options(rechord_hook PRIVATE
        -Wl,--wrap=_ZN15NearMemoryArena17AllocateDataChunkEmmi)
endif()

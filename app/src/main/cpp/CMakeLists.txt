cmake_minimum_required(VERSION 3.22.1)
project(asrinput CXX)

get_filename_component(ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../../../.." ABSOLUTE)
set(TINYASR "${ROOT}/third_party/tinyasr")

# tinyasr is written in Rust and becomes a static library.
if(ANDROID_ABI STREQUAL "arm64-v8a")
    set(TRIPLE aarch64-linux-android)
elseif(ANDROID_ABI STREQUAL "x86_64")
    set(TRIPLE x86_64-linux-android)
else()
    message(FATAL_ERROR "unsupported ABI ${ANDROID_ABI}")
endif()
find_program(CARGO cargo REQUIRED)
set(RUST_OUT "${CMAKE_BINARY_DIR}/rust")
set(TINYASR_LIB "${RUST_OUT}/${TRIPLE}/release/libtinyasr.a")
file(GLOB_RECURSE TINYASR_SOURCES CONFIGURE_DEPENDS "${TINYASR}/src/*.rs")
add_custom_command(
    OUTPUT "${TINYASR_LIB}"
    # No absolute build paths in the library: builds are reproducible.
    COMMAND "${CMAKE_COMMAND}" -E env "RUSTFLAGS=--remap-path-prefix=${ROOT}=." "${CARGO}" build --release --locked
        --features c-api --target ${TRIPLE} --target-dir "${RUST_OUT}" --manifest-path "${TINYASR}/Cargo.toml"
    DEPENDS ${TINYASR_SOURCES} "${TINYASR}/Cargo.toml" "${TINYASR}/Cargo.lock"
    VERBATIM)
add_custom_target(tinyasr_build DEPENDS "${TINYASR_LIB}")

add_compile_options("-ffile-prefix-map=${CMAKE_BINARY_DIR}=." "-ffile-prefix-map=${ROOT}=.")
add_link_options(-Wl,--build-id=none -Wl,--gc-sections)

add_library(asrinput SHARED native.cpp)
add_dependencies(asrinput tinyasr_build)
set_property(SOURCE native.cpp APPEND PROPERTY OBJECT_DEPENDS "${TINYASR_LIB}")
target_compile_features(asrinput PRIVATE cxx_std_17)
target_compile_options(asrinput PRIVATE -Wall -Wextra -fvisibility=hidden)
target_include_directories(asrinput PRIVATE "${TINYASR}/include")
target_link_libraries(asrinput PRIVATE "${TINYASR_LIB}" log dl m)

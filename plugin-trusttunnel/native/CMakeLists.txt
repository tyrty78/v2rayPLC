cmake_minimum_required(VERSION 3.24)

# Build the pristine TrustTunnelClient submodule as a subdirectory and link a
# minimal SOCKS-only executable against vpnlibs_trusttunnel. The submodule is
# never modified; the upstream CLI target stays EXCLUDE_FROM_ALL (its Rust
# client-ffi is not available on Android).
set(TT_ROOT ${CMAKE_CURRENT_SOURCE_DIR}/../../TrustTunnelClient)

if(NOT CMAKE_INSTALL_PREFIX MATCHES "conan2")
    set(CMAKE_PROJECT_TOP_LEVEL_INCLUDES ${TT_ROOT}/cmake/conan_bootstrap.cmake)
endif()

project(tt_socks C CXX)

set(CMAKE_C_STANDARD 11)
set(CMAKE_CXX_STANDARD 20)

add_subdirectory(${TT_ROOT} ${CMAKE_BINARY_DIR}/trusttunnel)

add_executable(tt_socks tt_socks_main.cpp)
target_link_libraries(tt_socks vpnlibs_trusttunnel)
target_compile_options(tt_socks PRIVATE -fno-exceptions -fno-omit-frame-pointer)
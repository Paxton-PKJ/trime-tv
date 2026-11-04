# SPDX-License-Identifier: GPL-3.0-or-later
#
# Host-only build of librime's rime_deployer from the exact submodule sources that
# the APK links. It compiles Rime TV dictionary artifacts at build time so the TV
# never compiles dictionaries. Plugins, tests and JNI are intentionally excluded.

cmake_minimum_required(VERSION 3.18.0)
project(trime_tv_host_deployer CXX C)

set(JNI_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../app/src/main/jni")
get_filename_component(JNI_DIR "${JNI_DIR}" ABSOLUTE)
# Same pinned archive and hash as app/src/main/jni/cmake/Boost.cmake.
set(BOOST_VERSION 1.89.0)
set(BOOST_DIR "${JNI_DIR}/boost")
if(NOT EXISTS "${BOOST_DIR}/CMakeLists.txt")
  set(BOOST_DIR "${CMAKE_BINARY_DIR}/boost-src")
  set(BOOST_ARCHIVE "${CMAKE_BINARY_DIR}/boost-${BOOST_VERSION}.tar.xz")
  if(NOT EXISTS "${BOOST_DIR}/CMakeLists.txt")
    file(DOWNLOAD
      "https://github.com/boostorg/boost/releases/download/boost-${BOOST_VERSION}/boost-${BOOST_VERSION}-cmake.tar.xz"
      "${BOOST_ARCHIVE}"
      EXPECTED_HASH SHA256=67acec02d0d118b5de9eb441f5fb707b3a1cdd884be00ca24b9a73c995511f74)
    file(ARCHIVE_EXTRACT INPUT "${BOOST_ARCHIVE}" DESTINATION "${CMAKE_BINARY_DIR}")
    file(RENAME "${CMAKE_BINARY_DIR}/boost-${BOOST_VERSION}" "${BOOST_DIR}")
  endif()
endif()

set(CMAKE_MODULE_PATH "${JNI_DIR}/cmake" ${CMAKE_MODULE_PATH})
set(CMAKE_BUILD_TYPE Release CACHE STRING "" FORCE)

option(BUILD_SHARED_LIBS "" OFF)
option(BUILD_TESTING "" OFF)

set(BOOST_INCLUDE_LIBRARIES algorithm crc dll interprocess range regex scope_exit signals2 utility uuid)
add_subdirectory("${BOOST_DIR}" boost EXCLUDE_FROM_ALL)

option(WITH_GFLAGS "Use gflags" OFF)
option(WITH_GTEST "Use googletest" OFF)
option(WITH_UNWIND "Enable libunwind support" OFF)
add_subdirectory("${JNI_DIR}/librime/deps/glog" glog EXCLUDE_FROM_ALL)

option(YAML_CPP_BUILD_TOOLS "" OFF)
option(YAML_CPP_BUILD_TESTS "" OFF)
option(YAML_CPP_INSTALL "" OFF)
add_subdirectory("${JNI_DIR}/librime/deps/yaml-cpp" yaml-cpp EXCLUDE_FROM_ALL)

# Deployment never opens user databases; leveldb compression is irrelevant here.
set(HAVE_SNAPPY FALSE)
option(LEVELDB_BUILD_TESTS "" OFF)
option(LEVELDB_BUILD_BENCHMARKS "" OFF)
option(LEVELDB_INSTALL "" OFF)
add_subdirectory("${JNI_DIR}/librime/deps/leveldb" leveldb EXCLUDE_FROM_ALL)

add_subdirectory("${JNI_DIR}/librime/deps/marisa-trie" marisa EXCLUDE_FROM_ALL)

set(LIBMARISA marisa)
option(USE_SYSTEM_MARISA "" ON)
add_subdirectory("${JNI_DIR}/OpenCC" OpenCC EXCLUDE_FROM_ALL)
file(GLOB LIBOPENCC_HEADERS "${JNI_DIR}/OpenCC/src/*.hpp" "${CMAKE_BINARY_DIR}/OpenCC/src/opencc_config.h")
file(COPY ${LIBOPENCC_HEADERS} DESTINATION "${CMAKE_BINARY_DIR}/include/opencc")

include_directories("${JNI_DIR}/librime/include")

# A blank prescribed list disables plugin directory globbing (empty would unset it).
set(ENV{RIME_PLUGINS} " ")
option(BUILD_TEST "" OFF)
option(BUILD_STATIC "" ON)
option(ENABLE_TIMESTAMP "" OFF)
add_subdirectory("${JNI_DIR}/librime" librime EXCLUDE_FROM_ALL)

# librime adds its tools only for shared builds; link the upstream tool source statically.
add_executable(rime_deployer "${JNI_DIR}/librime/tools/rime_deployer.cc")
target_include_directories(rime_deployer PRIVATE
  "${CMAKE_BINARY_DIR}/librime/src" "${JNI_DIR}/librime/src" "${JNI_DIR}/librime/include")
target_link_libraries(rime_deployer rime-static)
target_link_options(rime_deployer PRIVATE -static)

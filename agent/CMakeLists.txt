# Copyright (c) 2026-2027 zbc
# URC 协议库（liburc_protocol）、适配器运行时、服务端核心与测试。
cmake_minimum_required(VERSION 3.22)
project(urc_agent LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

find_package(OpenSSL REQUIRED)

add_library(urc_protocol
    src/crc32c.cpp
    src/frame.cpp
    src/crypto.cpp
    src/messages.cpp
)
target_include_directories(urc_protocol PUBLIC ${CMAKE_CURRENT_SOURCE_DIR}/include)
target_link_libraries(urc_protocol PUBLIC OpenSSL::Crypto)
target_compile_options(urc_protocol PRIVATE -Wall -Wextra -Wpedantic -Wno-deprecated-declarations)

add_library(urc_adapter
    src/robot_adapter.cpp
)
target_include_directories(urc_adapter PUBLIC ${CMAKE_CURRENT_SOURCE_DIR}/include)
target_include_directories(urc_adapter SYSTEM PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/third_party)
target_link_libraries(urc_adapter PUBLIC urc_protocol OpenSSL::Crypto)
target_compile_options(urc_adapter PRIVATE -Wall -Wextra -Wpedantic -Wno-deprecated-declarations)

option(URC_BUILD_APPS "Build mock_robot / reference agent applications" OFF)
option(URC_WERROR "Treat project warnings as errors" OFF)
option(URC_ENABLE_TEST_HOOKS "Compile test-only fault injection hooks" ON)
enable_testing()
if(URC_WERROR)
    target_compile_options(urc_protocol PRIVATE -Werror)
    target_compile_options(urc_adapter PRIVATE -Werror)
endif()

if(URC_BUILD_APPS)
    if(NOT UNIX)
        message(FATAL_ERROR "URC_BUILD_APPS requires POSIX (use WSL/container or Python ref server)")
    endif()
    add_library(urc_server
        src/net.cpp
        src/model_http.cpp
        src/server_core.cpp
    )
    target_include_directories(urc_server PUBLIC ${CMAKE_CURRENT_SOURCE_DIR}/include)
    target_link_libraries(urc_server PUBLIC urc_protocol urc_adapter OpenSSL::Crypto OpenSSL::SSL)
    target_include_directories(urc_server PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/third_party)
    target_compile_options(urc_server PRIVATE -Wall -Wextra -Wpedantic -Wno-deprecated-declarations)
    if(URC_ENABLE_TEST_HOOKS)
        target_compile_definitions(urc_server PUBLIC URC_ENABLE_TEST_HOOKS=1)
    endif()
    if(URC_WERROR)
        target_compile_options(urc_server PRIVATE -Werror)
    endif()

    add_executable(mock_robot apps/mock_robot.cpp)
    target_link_libraries(mock_robot PRIVATE urc_server)
    if(URC_WERROR)
        target_compile_options(mock_robot PRIVATE -Werror)
    endif()

    add_executable(urc-reference-agent apps/urc-reference-agent.cpp)
    target_link_libraries(urc-reference-agent PRIVATE urc_server)
    target_include_directories(urc-reference-agent SYSTEM PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/third_party)
    if(URC_WERROR)
        target_compile_options(urc-reference-agent PRIVATE -Werror)
    endif()
    add_test(NAME urc_config_tests COMMAND bash ${CMAKE_CURRENT_SOURCE_DIR}/tests/test_config.sh
        $<TARGET_FILE:urc-reference-agent> ${CMAKE_CURRENT_SOURCE_DIR}/..)

    add_executable(urc_server_tests tests/test_server_validation.cpp)
    target_link_libraries(urc_server_tests PRIVATE urc_server)
    target_include_directories(urc_server_tests SYSTEM PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/third_party)
    add_test(NAME urc_server_tests COMMAND urc_server_tests)
endif()

add_executable(urc_adapter_tests tests/test_adapter.cpp)
target_link_libraries(urc_adapter_tests PRIVATE urc_adapter)
target_compile_definitions(urc_adapter_tests PRIVATE
    URC_EXAMPLES_DIR="${CMAKE_CURRENT_SOURCE_DIR}/../protocol/examples")
add_test(NAME urc_adapter_tests COMMAND urc_adapter_tests)

add_executable(urc_runtime_tests tests/test_runtime.cpp)
target_link_libraries(urc_runtime_tests PRIVATE urc_adapter)
add_test(NAME urc_runtime_tests COMMAND urc_runtime_tests)

add_executable(urc_vectors tests/test_vectors.cpp)
target_include_directories(urc_vectors PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/third_party)
target_link_libraries(urc_vectors PRIVATE urc_protocol)
target_compile_definitions(urc_vectors PRIVATE
    URC_VECTORS_DIR="${CMAKE_CURRENT_SOURCE_DIR}/../protocol/vectors")
add_test(NAME urc_vectors COMMAND urc_vectors)

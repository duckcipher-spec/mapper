cmake_minimum_required(VERSION 3.22.1)
project(relic_engine LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

option(RELIC_BUILD_HOST_TESTS "Build standalone host unit tests" OFF)

set(RELIC_SHARED_INCLUDE "${CMAKE_CURRENT_SOURCE_DIR}/../../../../shared/include")

set(RELIC_CORE_SOURCES
    view_engine.cpp
    macro_scheduler.cpp
    input_engine.cpp
)

if(RELIC_BUILD_HOST_TESTS)
    add_library(relic_engine_core STATIC ${RELIC_CORE_SOURCES})
    target_include_directories(relic_engine_core PUBLIC
        ${CMAKE_CURRENT_SOURCE_DIR}
        ${RELIC_SHARED_INCLUDE}
    )
    target_compile_options(relic_engine_core PRIVATE
        -Wall -Wextra -Werror -O2
    )
    enable_testing()
    add_executable(relic_engine_host_tests tests/engine_host_tests.cpp)
    target_link_libraries(relic_engine_host_tests PRIVATE relic_engine_core pthread)
    target_compile_options(relic_engine_host_tests PRIVATE -Wall -Wextra -Werror -O2)
    add_test(NAME relic_engine_host_tests COMMAND relic_engine_host_tests)
else()
    add_library(relic_engine SHARED
        ${RELIC_CORE_SOURCES}
        jni_bridge.cpp
    )
    target_include_directories(relic_engine PRIVATE
        ${CMAKE_CURRENT_SOURCE_DIR}
        ${RELIC_SHARED_INCLUDE}
    )
    target_compile_options(relic_engine PRIVATE
        -Wall -Wextra -Werror -fvisibility=hidden
        $<$<CONFIG:Release>:-O2 -flto>
    )
    target_link_options(relic_engine PRIVATE
        $<$<CONFIG:Release>:-flto>
    )
    find_library(log-lib log)
    target_link_libraries(relic_engine PRIVATE ${log-lib})
endif()

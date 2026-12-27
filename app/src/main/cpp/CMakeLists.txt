cmake_minimum_required(VERSION 3.22.1)
project(livekaraoke)

add_library(livekaraoke SHARED
    native-audio-engine.cpp
)

find_package(oboe REQUIRED CONFIG)

target_compile_features(livekaraoke PRIVATE cxx_std_17)
target_compile_options(livekaraoke PRIVATE -O3 -fno-exceptions -fno-rtti)
target_link_libraries(livekaraoke PRIVATE oboe::oboe log android)

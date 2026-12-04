cmake_minimum_required(VERSION 3.22.1)
project(biliterminal_mp3 C)

# LAME 3.100（LGPL）源码，只为「音频导出 mp3」服务。
# 目录结构与上游一致：libmp3lame/*.c + include/lame.h，config.h 为本项目手写的 Android 版本。
set(LAME_DIR ${CMAKE_CURRENT_SOURCE_DIR}/lame)

file(GLOB LAME_SRC ${LAME_DIR}/libmp3lame/*.c)

add_library(mp3lame SHARED ${LAME_SRC} lame_jni.c)

target_include_directories(mp3lame PRIVATE
        ${LAME_DIR}
        ${LAME_DIR}/libmp3lame
        ${LAME_DIR}/include)

target_compile_definitions(mp3lame PRIVATE
        HAVE_CONFIG_H
        STDC_HEADERS=1
        NDEBUG)

target_compile_options(mp3lame PRIVATE -O2 -fPIC -fvisibility=hidden)

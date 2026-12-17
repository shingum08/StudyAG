cmake_minimum_required(VERSION 3.22)
project(studywhisper CXX C)

set(CMAKE_CXX_STANDARD 17)

# whisper.cpp를 정적 라이브러리로 함께 빌드 (예제·테스트 제외)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)   # ggml 자체 스레드풀 사용 (libomp 의존 없음)
# 갤럭시 S23 울트라(Snapdragon 8 Gen 2)는 dotprod·fp16 명령을 지원
set(GGML_CPU_ARM_ARCH "armv8.2-a+dotprod+fp16" CACHE STRING "" FORCE)

add_subdirectory(whisper.cpp)

add_library(studywhisper SHARED jni.cpp sb_core.cpp)
target_include_directories(studywhisper PRIVATE whisper.cpp/include whisper.cpp/ggml/include)
target_link_libraries(studywhisper PRIVATE whisper log android)
target_compile_options(studywhisper PRIVATE -O3)

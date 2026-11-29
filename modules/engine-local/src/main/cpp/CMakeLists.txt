cmake_minimum_required(VERSION 3.22)
project(linecode_local_model LANGUAGES CXX)

set(LINCODE_LLAMA_CPP_DIR "" CACHE PATH "llama.cpp source checkout (headers)")
set(LINCODE_LLAMA_PREBUILT_DIR "" CACHE PATH "directory containing libllama.so, libggml*.so and libomp.so")
set(LINCODE_OPENMP_LIBRARY "" CACHE FILEPATH
    "LLVM OpenMP runtime packaged with the prebuilt llama.cpp libraries; empty uses <prebuilt>/libomp.so")
if (NOT LINCODE_OPENMP_LIBRARY)
  set(LINCODE_OPENMP_LIBRARY "${LINCODE_LLAMA_PREBUILT_DIR}/libomp.so")
endif ()

if (NOT EXISTS "${LINCODE_LLAMA_CPP_DIR}/include/llama.h")
  message(FATAL_ERROR "LINCODE_LLAMA_CPP_DIR is not a llama.cpp checkout: ${LINCODE_LLAMA_CPP_DIR}")
endif ()
if (NOT EXISTS "${LINCODE_LLAMA_PREBUILT_DIR}/libllama.so")
  message(FATAL_ERROR "LINCODE_LLAMA_PREBUILT_DIR has no libllama.so: ${LINCODE_LLAMA_PREBUILT_DIR}")
endif ()
if (NOT EXISTS "${LINCODE_OPENMP_LIBRARY}")
  message(FATAL_ERROR
      "LINCODE_LLAMA_PREBUILT_DIR has no libomp.so: ${LINCODE_LLAMA_PREBUILT_DIR}. "
      "The ggml CPU backend links the LLVM OpenMP runtime; copy libomp.so from the "
      "Android NDK that built the prebuilt llama.cpp libraries.")
endif ()

add_library(llama SHARED IMPORTED)
set_target_properties(llama PROPERTIES IMPORTED_LOCATION "${LINCODE_LLAMA_PREBUILT_DIR}/libllama.so")
add_library(ggml SHARED IMPORTED)
set_target_properties(ggml PROPERTIES IMPORTED_LOCATION "${LINCODE_LLAMA_PREBUILT_DIR}/libggml.so")
add_library(ggml-base SHARED IMPORTED)
set_target_properties(ggml-base PROPERTIES IMPORTED_LOCATION "${LINCODE_LLAMA_PREBUILT_DIR}/libggml-base.so")
add_library(ggml-cpu SHARED IMPORTED)
set_target_properties(ggml-cpu PROPERTIES IMPORTED_LOCATION "${LINCODE_LLAMA_PREBUILT_DIR}/libggml-cpu.so")
add_library(omp SHARED IMPORTED)
set_target_properties(omp PROPERTIES IMPORTED_LOCATION "${LINCODE_OPENMP_LIBRARY}")

# A prebuilt runtime that needs a library absent from the APK only fails at dlopen time on the
# device, so the dependency closure is checked while configuring the build.
set(LINCODE_PACKAGED_PLATFORM_LIBRARIES
    libc.so libm.so libdl.so liblog.so libandroid.so libz.so libc++_shared.so)

function(linecode_verify_prebuilt_dependencies library)
  if (NOT CMAKE_READELF)
    return()
  endif ()
  execute_process(
      COMMAND "${CMAKE_READELF}" -d "${LINCODE_LLAMA_PREBUILT_DIR}/${library}"
      OUTPUT_VARIABLE dump
      RESULT_VARIABLE result)
  if (result)
    message(FATAL_ERROR "Cannot inspect the prebuilt library ${library}")
  endif ()
  string(REPLACE "\r" "" dump "${dump}")
  string(REPLACE "\n" ";" dump_lines "${dump}")
  foreach (line IN LISTS dump_lines)
    if (NOT line MATCHES "\\(NEEDED\\)")
      continue()
    endif ()
    string(REGEX REPLACE ".*\\[([^]]+)\\]" "\\1" dependency "${line}")
    if (dependency IN_LIST LINCODE_PACKAGED_PLATFORM_LIBRARIES)
      continue()
    endif ()
    if (NOT EXISTS "${LINCODE_LLAMA_PREBUILT_DIR}/${dependency}")
      message(FATAL_ERROR
          "${library} needs ${dependency}, which is missing from "
          "${LINCODE_LLAMA_PREBUILT_DIR}. The local model APK must bundle every "
          "non-platform shared object the prebuilt runtime links against.")
    endif ()
  endforeach ()
endfunction()

foreach (library libllama.so libggml.so libggml-base.so libggml-cpu.so libomp.so)
  linecode_verify_prebuilt_dependencies(${library})
endforeach ()

add_library(linecode_local_model SHARED llama_jni.cpp)
target_include_directories(linecode_local_model PRIVATE
    "${LINCODE_LLAMA_CPP_DIR}/include"
    "${LINCODE_LLAMA_CPP_DIR}/ggml/include")
target_compile_features(linecode_local_model PRIVATE cxx_std_17)
target_compile_definitions(linecode_local_model PRIVATE LINCODE_LLAMA_REVISION="b11201")
target_link_libraries(linecode_local_model PRIVATE llama ggml ggml-base ggml-cpu omp android log)

# Package the prebuilt llama.cpp runtime next to the JNI library so AGP collects
# it from the native build output for this ABI.
add_custom_command(TARGET linecode_local_model POST_BUILD
    COMMAND ${CMAKE_COMMAND} -E copy_if_different
        "${LINCODE_LLAMA_PREBUILT_DIR}/libllama.so"
        "${LINCODE_LLAMA_PREBUILT_DIR}/libggml.so"
        "${LINCODE_LLAMA_PREBUILT_DIR}/libggml-base.so"
        "${LINCODE_LLAMA_PREBUILT_DIR}/libggml-cpu.so"
        "${LINCODE_OPENMP_LIBRARY}"
        "$<TARGET_FILE_DIR:linecode_local_model>")

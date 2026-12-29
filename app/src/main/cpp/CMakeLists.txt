cmake_minimum_required(VERSION 3.22.1)
project(comet_rtlsdr_android LANGUAGES C CXX)

include(FetchContent)

# Pinned Android-capable librtlsdr fork. This revision adds rtlsdr_open_fd(),
# implemented using libusb_wrap_sys_device(), and shares normal tuner setup.
FetchContent_Declare(
    rfanalyzer
    GIT_REPOSITORY https://github.com/demantz/RFAnalyzer.git
    GIT_TAG d19c715823591dee1bbea0d7f375c9f6d383b826
    GIT_SHALLOW FALSE
)
FetchContent_GetProperties(rfanalyzer)
if(NOT rfanalyzer_POPULATED)
    FetchContent_Populate(rfanalyzer)
endif()

# Build upstream libusb sources with Android's NDK/Bionic toolchain.
add_subdirectory("${rfanalyzer_SOURCE_DIR}/libusb/src/main/cpp"
                 "${CMAKE_CURRENT_BINARY_DIR}/libusb")

set(RTLSDR_DIR "${rfanalyzer_SOURCE_DIR}/librtlsdr/src/main/cpp/librtlsdr")
add_library(comet_rtlsdr_jni SHARED
    ${RTLSDR_DIR}/librtlsdr.c
    ${RTLSDR_DIR}/tuner_e4k.c
    ${RTLSDR_DIR}/tuner_fc0012.c
    ${RTLSDR_DIR}/tuner_fc0013.c
    ${RTLSDR_DIR}/tuner_fc2580.c
    ${RTLSDR_DIR}/tuner_r82xx.c
    rtlsdr_jni_bridge.cpp
)
target_include_directories(comet_rtlsdr_jni PRIVATE
    "${RTLSDR_DIR}"
    "${rfanalyzer_SOURCE_DIR}/libusb/src/main/cpp/libusb/libusb"
    "${rfanalyzer_SOURCE_DIR}/libusb/src/main/cpp/libusb/libusb/os"
    "${rfanalyzer_SOURCE_DIR}/libusb/src/main/cpp/libusb/android"
)
target_compile_definitions(comet_rtlsdr_jni PRIVATE rtlsdr_EXPORTS)
target_compile_options(comet_rtlsdr_jni PRIVATE -O2 -fvisibility=hidden)
target_link_libraries(comet_rtlsdr_jni PRIVATE usb android log)
set_target_properties(comet_rtlsdr_jni PROPERTIES
    CXX_VISIBILITY_PRESET hidden
    VISIBILITY_INLINES_HIDDEN YES
)

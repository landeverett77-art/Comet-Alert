#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include <android/log.h>
#include "rtl-sdr.h"

#define LOG_TAG "CometRtlSdrJNI"

static void throwIllegalState(JNIEnv *env, const char *message) {
    jclass cls = env->FindClass("java/lang/IllegalStateException");
    if (cls != nullptr) env->ThrowNew(cls, message);
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_example_cometalert_sdr_embedded_native_AndroidRtlSdrNativeBridge_nativeOpenFromFd(
        JNIEnv *env, jobject /* thiz */, jint fd) {
    if (fd < 0) {
        throwIllegalState(env, "UsbDeviceConnection file descriptor is invalid");
        return 0;
    }
    rtlsdr_dev_t *dev = nullptr;
    const int status = rtlsdr_open_fd(fd, &dev);
    if (status != 0 || dev == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, "rtlsdr_open_fd failed: %d", status);
        throwIllegalState(env, "librtlsdr could not open the Android USB file descriptor");
        return 0;
    }
    return reinterpret_cast<jlong>(dev);
}

extern "C" JNIEXPORT void JNICALL
Java_com_example_cometalert_sdr_embedded_native_AndroidRtlSdrNativeBridge_nativeConfigureRx(
        JNIEnv *env, jobject /* thiz */, jlong handle, jlong frequencyHz,
        jint sampleRateHz, jint tunerGainTenthsDb) {
    auto *dev = reinterpret_cast<rtlsdr_dev_t *>(handle);
    if (dev == nullptr || frequencyHz <= 0 || static_cast<uint64_t>(frequencyHz) > UINT32_MAX ||
        sampleRateHz <= 0) {
        throwIllegalState(env, "Invalid RTL-SDR handle, frequency, or sample rate");
        return;
    }
    int status = rtlsdr_set_tuner_gain_mode(dev, 1);
    if (status == 0) status = rtlsdr_set_center_freq(dev, static_cast<uint32_t>(frequencyHz));
    if (status == 0) status = rtlsdr_set_sample_rate(dev, static_cast<uint32_t>(sampleRateHz));
    if (status == 0) status = rtlsdr_set_tuner_gain(dev, tunerGainTenthsDb);
    if (status != 0) {
        __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, "RX configuration failed: %d", status);
        throwIllegalState(env, "RTL-SDR RX configuration failed");
    }
}

extern "C" JNIEXPORT jint JNICALL
Java_com_example_cometalert_sdr_embedded_native_AndroidRtlSdrNativeBridge_nativeReadSync(
        JNIEnv *env, jobject /* thiz */, jlong handle, jobject directBuffer, jint byteLength) {
    auto *dev = reinterpret_cast<rtlsdr_dev_t *>(handle);
    auto *buffer = static_cast<unsigned char *>(env->GetDirectBufferAddress(directBuffer));
    const jlong capacity = env->GetDirectBufferCapacity(directBuffer);
    if (dev == nullptr || buffer == nullptr || byteLength <= 0 ||
        capacity < byteLength || (byteLength & 1) != 0) {
        throwIllegalState(env, "IQ output must be a sufficiently large direct buffer with even byte length");
        return -1;
    }
    int bytesRead = 0;
    const int status = rtlsdr_read_sync(dev, buffer, byteLength, &bytesRead);
    if (status != 0) {
        __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, "rtlsdr_read_sync failed: %d", status);
        throwIllegalState(env, "RTL-SDR synchronous read failed");
        return -1;
    }
    return bytesRead;
}

extern "C" JNIEXPORT void JNICALL
Java_com_example_cometalert_sdr_embedded_native_AndroidRtlSdrNativeBridge_nativeClose(
        JNIEnv * /* env */, jobject /* thiz */, jlong handle) {
    auto *dev = reinterpret_cast<rtlsdr_dev_t *>(handle);
    if (dev != nullptr) rtlsdr_close(dev);
}

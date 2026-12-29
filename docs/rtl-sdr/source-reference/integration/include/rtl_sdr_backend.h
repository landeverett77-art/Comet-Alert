/*
 * Shared RTL-SDR backend contract.
 *
 * Platform implementations live in their respective platform adapters and
 * must use a supported USB transport (for example libusb/WinUSB). The legacy
 * Windows BDA .sys files in the repository are not implementations of this
 * API and must not be loaded on Android or Linux.
 */
#ifndef RTL_SDR_BACKEND_H
#define RTL_SDR_BACKEND_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define RTL_SDR_BACKEND_API_VERSION 1u
#define RTL_SDR_SERIAL_MAX 256u
#define RTL_SDR_TEXT_MAX 128u

typedef enum rtl_sdr_status {
    RTL_SDR_OK = 0,
    RTL_SDR_ERROR_INVALID_ARGUMENT = -1,
    RTL_SDR_ERROR_NO_DEVICE = -2,
    RTL_SDR_ERROR_PERMISSION_DENIED = -3,
    RTL_SDR_ERROR_BUSY = -4,
    RTL_SDR_ERROR_UNSUPPORTED = -5,
    RTL_SDR_ERROR_IO = -6,
    RTL_SDR_ERROR_CANCELLED = -7
} rtl_sdr_status;

typedef struct rtl_sdr_device_info {
    uint16_t vendor_id;
    uint16_t product_id;
    char manufacturer[RTL_SDR_TEXT_MAX];
    char product[RTL_SDR_TEXT_MAX];
    char serial[RTL_SDR_SERIAL_MAX];
} rtl_sdr_device_info;

typedef struct rtl_sdr_config {
    uint32_t sample_rate_hz;
    uint32_t center_frequency_hz;
    int32_t tuner_gain_tenth_db;
    int32_t frequency_correction_ppm;
    uint8_t automatic_gain;
} rtl_sdr_config;

typedef struct rtl_sdr_device rtl_sdr_device;

/* Return the number of matching devices, or a negative rtl_sdr_status. */
int32_t rtl_sdr_enumerate(rtl_sdr_device_info *devices, size_t capacity);

/* Open by stable device index from the latest enumeration. */
rtl_sdr_status rtl_sdr_open(uint32_t device_index, rtl_sdr_device **out_device);
void rtl_sdr_close(rtl_sdr_device *device);

rtl_sdr_status rtl_sdr_set_center_frequency(rtl_sdr_device *device,
                                             uint32_t frequency_hz);
rtl_sdr_status rtl_sdr_set_sample_rate(rtl_sdr_device *device,
                                        uint32_t sample_rate_hz);
rtl_sdr_status rtl_sdr_set_frequency_correction(rtl_sdr_device *device,
                                                 int32_t ppm);
rtl_sdr_status rtl_sdr_set_gain(rtl_sdr_device *device,
                                 int32_t gain_tenth_db);
rtl_sdr_status rtl_sdr_set_automatic_gain(rtl_sdr_device *device, int enabled);

/*
 * Read interleaved unsigned 8-bit I/Q samples.
 * max_bytes must be even. The call may block until data, cancellation, or I/O
 * failure. The backend owns no memory passed by the caller.
 */
rtl_sdr_status rtl_sdr_read(rtl_sdr_device *device,
                             uint8_t *iq_buffer,
                             size_t max_bytes,
                             size_t *bytes_read);
rtl_sdr_status rtl_sdr_cancel_read(rtl_sdr_device *device);

#ifdef __cplusplus
}
#endif

#endif /* RTL_SDR_BACKEND_H */

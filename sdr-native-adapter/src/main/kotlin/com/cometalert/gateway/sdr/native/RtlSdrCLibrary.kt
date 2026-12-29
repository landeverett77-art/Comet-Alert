package com.cometalert.gateway.sdr.native

import com.sun.jna.Library
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference

/** Minimal librtlsdr binding. Only receive/configuration/read APIs are exposed. */
interface RtlSdrCLibrary : Library {
    fun rtlsdr_get_device_count(): Int
    fun rtlsdr_get_index_by_serial(serial: String): Int
    fun rtlsdr_open(device: PointerByReference, index: Int): Int
    fun rtlsdr_close(device: Pointer): Int
    fun rtlsdr_get_usb_strings(device: Pointer, manufacturer: ByteArray, product: ByteArray, serial: ByteArray): Int
    fun rtlsdr_get_tuner_type(device: Pointer): Int
    fun rtlsdr_get_center_freq(device: Pointer): Int
    fun rtlsdr_set_center_freq(device: Pointer, frequency: Int): Int
    fun rtlsdr_get_sample_rate(device: Pointer): Int
    fun rtlsdr_set_sample_rate(device: Pointer, rate: Int): Int
    fun rtlsdr_get_tuner_gains(device: Pointer, gains: IntArray?): Int
    fun rtlsdr_set_tuner_gain_mode(device: Pointer, manual: Int): Int
    fun rtlsdr_set_tuner_gain(device: Pointer, gainTenthsDb: Int): Int
    fun rtlsdr_get_tuner_gain(device: Pointer): Int
    fun rtlsdr_reset_buffer(device: Pointer): Int
    fun rtlsdr_read_sync(device: Pointer, buffer: ByteArray, length: Int, bytesRead: IntByReference): Int
}

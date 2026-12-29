package com.example.cometalert.verkada

import com.google.gson.annotations.SerializedName

data class VerkadaCamera(
    @SerializedName("camera_id") val cameraId: String,
    @SerializedName("camera_name") val cameraName: String?,
    @SerializedName("site_name") val siteName: String?,
    @SerializedName("status") val status: String?,
    @SerializedName("latitude") val latitude: Double?,
    @SerializedName("longitude") val longitude: Double?
)

data class VerkadaEventPage(
    @SerializedName("events") val events: List<VerkadaEvent> = emptyList(),
    @SerializedName("next_cursor") val nextCursor: String? = null
)

data class VerkadaEvent(
    @SerializedName("event_id") val eventId: String?,
    @SerializedName("event_type") val eventType: String,
    @SerializedName("occurred_at") val occurredAt: String?,
    @SerializedName("camera_id") val cameraId: String?,
    @SerializedName("camera_name") val cameraName: String?,
    @SerializedName("site_name") val siteName: String?,
    @SerializedName("latitude") val latitude: Double?,
    @SerializedName("longitude") val longitude: Double?,
    @SerializedName("severity") val severity: String?
)

package com.example.cometalert.verkada

import retrofit2.http.GET
import retrofit2.http.Query

/**
 * Comet Alert gateway contract, not direct Verkada API endpoints.
 * The gateway owns Verkada credentials and returns normalized tenant-scoped data.
 */
interface VerkadaGatewayApi {
    @GET("v1/verkada/cameras")
    suspend fun getCameras(): List<VerkadaCamera>

    @GET("v1/verkada/events")
    suspend fun getEvents(
        @Query("cursor") cursor: String? = null,
        @Query("limit") limit: Int = 100
    ): VerkadaEventPage
}

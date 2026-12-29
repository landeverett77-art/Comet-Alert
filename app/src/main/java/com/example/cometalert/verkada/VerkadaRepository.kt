package com.example.cometalert.verkada

/**
 * Small data boundary for dashboard/scanner consumers.
 * Fetching is explicit: callers decide when to refresh and how to present failures.
 */
class VerkadaRepository(
    private val api: VerkadaGatewayApi
) {
    suspend fun fetchCameras(): List<VerkadaCamera> = api.getCameras()

    /**
     * Reads a bounded number of cursor pages to avoid unbounded background requests.
     * The gateway is responsible for upstream Verkada pagination and tenant isolation.
     */
    suspend fun fetchRecentEvents(maxPages: Int = 5): List<VerkadaEvent> {
        val pageLimit = maxPages.coerceIn(1, 20)
        val collected = mutableListOf<VerkadaEvent>()
        var cursor: String? = null

        repeat(pageLimit) {
            val page = api.getEvents(cursor = cursor, limit = 100)
            collected += page.events
            cursor = page.nextCursor
            if (cursor.isNullOrBlank()) return collected
        }
        return collected
    }
}

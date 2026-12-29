package com.example.cometalert.verkada

import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

/**
 * Builds a client for the Comet Alert integration gateway, never for Verkada directly.
 * The caller supplies an authenticated Comet Alert session token at runtime.
 * Never pass a Verkada credential here or log authorization headers.
 */
object VerkadaGatewayClient {
    fun create(
        gatewayBaseUrl: String,
        sessionTokenProvider: () -> String?
    ): VerkadaGatewayApi {
        val baseUrl = gatewayBaseUrl.toHttpUrl()
        require(baseUrl.isHttps) { "Verkada gateway must use HTTPS" }
        require(baseUrl.encodedPath.endsWith("/")) {
            "Gateway base URL must end with '/'"
        }

        val authInterceptor = Interceptor { chain ->
            val sessionToken = sessionTokenProvider()?.takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("Comet Alert gateway session is unavailable")
            val request: Request = chain.request().newBuilder()
                .header("Authorization", "Bearer $sessionToken")
                .header("Accept", "application/json")
                .build()
            chain.proceed(request)
        }

        val httpClient = OkHttpClient.Builder()
            .addInterceptor(authInterceptor)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .build()

        return Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(httpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(VerkadaGatewayApi::class.java)
    }
}

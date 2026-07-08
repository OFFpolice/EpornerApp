package com.offpolice.eporner.network

import com.offpolice.eporner.model.EpornerResponse
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.GET
import retrofit2.http.Query

interface EpornerApiService {
    @GET("api/v2/video/search/")
    suspend fun searchVideos(
        @Query("query") query: String,
        @Query("per_page") perPage: Int = 50,
        @Query("page") page: Int,
        @Query("thumbsize") thumbSize: String = "big",
        @Query("order") order: String = "top-weekly",
        @Query("gay") gay: String = "1",
        @Query("lq") lq: String = "1",
        @Query("format") format: String = "json"
    ): EpornerResponse
}

object EpornerClient {
    private const val BASE_URL = "https://www.eporner.com/"

    private val moshi by lazy {
        Moshi.Builder()
            .addLast(KotlinJsonAdapterFactory())
            .build()
    }

    private val okHttpClient by lazy {
        val loggingInterceptor = HttpLoggingInterceptor().apply {
            level = HttpLoggingInterceptor.Level.BASIC
        }
        OkHttpClient.Builder()
            .addInterceptor(loggingInterceptor)
            .build()
    }

    val apiService: EpornerApiService by lazy {
        Retrofit.Builder()
            .baseUrl(BASE_URL)
            .client(okHttpClient)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(EpornerApiService::class.java)
    }
}

package com.offpolice.eporner.network

import android.content.Context
import com.offpolice.eporner.model.EpornerResponse
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.Cache
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.GET
import retrofit2.http.Query
import java.io.File
import java.util.concurrent.TimeUnit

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

    private var clientCache: Cache? = null

    fun initCache(context: Context) {
        if (clientCache == null) {
            try {
                val cacheDir = File(context.cacheDir, "http_cache")
                clientCache = Cache(cacheDir, 10 * 1024 * 1024L)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    val okHttpClient: OkHttpClient by lazy {
        val loggingInterceptor = HttpLoggingInterceptor().apply {
            level = HttpLoggingInterceptor.Level.NONE
        }
        val builder = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .addInterceptor(loggingInterceptor)

        clientCache?.let { builder.cache(it) }
        builder.build()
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

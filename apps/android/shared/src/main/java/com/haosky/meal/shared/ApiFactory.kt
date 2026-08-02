package com.haosky.meal.shared

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import okhttp3.MediaType.Companion.toMediaType
import retrofit2.HttpException
import java.io.IOException

object ApiFactory {
    @Volatile var accessToken: String? = null

    fun create(baseUrl: String): MealApi {
        val auth = Interceptor { chain ->
            val request = chain.request().newBuilder().apply { accessToken?.let { header("Authorization", "Bearer $it") } }.build()
            chain.proceed(request)
        }
        val client = OkHttpClient.Builder().addInterceptor(auth).addInterceptor(HttpLoggingInterceptor().apply { level = HttpLoggingInterceptor.Level.BASIC }).build()
        val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
        return Retrofit.Builder().baseUrl(baseUrl).client(client).addConverterFactory(json.asConverterFactory("application/json".toMediaType())).build().create(MealApi::class.java)
    }

    fun friendlyMessage(error: Throwable): String {
        if (error is IOException) return "网络连接失败，请检查网络后重试"
        if (error is HttpException) {
            val message = runCatching {
                error.response()?.errorBody()?.string()?.let {
                    Json.parseToJsonElement(it).jsonObject["message"]?.jsonPrimitive?.contentOrNull
                }
            }.getOrNull()
            if (!message.isNullOrBlank()) return message
            return "服务请求失败（${error.code()}）"
        }
        return error.message?.takeIf { it.isNotBlank() } ?: "操作失败，请稍后重试"
    }
}

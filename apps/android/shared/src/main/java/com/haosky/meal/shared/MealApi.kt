package com.haosky.meal.shared

import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

interface MealApi {
    @POST("api/auth/login") suspend fun login(@Body request: LoginRequest): Session
    @POST("api/auth/register") suspend fun register(@Body request: RegisterRequest): Session
    @POST("api/auth/refresh") suspend fun refresh(@Body request: RefreshRequest): Session
    @GET("api/c/stores") suspend fun stores(): List<Store>
    @GET("api/c/stores/{storeId}/menu") suspend fun menu(@Path("storeId") storeId: String): List<MenuSku>
    @POST("api/c/orders") suspend fun createOrder(@Header("Idempotency-Key") key: String, @Body order: CreateOrder): OrderSummary
    @GET("api/c/orders") suspend fun orders(): List<OrderSummary>
    @GET("api/c/orders/{id}") suspend fun order(@Path("id") id: String): OrderSummary
    @POST("api/c/orders/{id}/cancel") suspend fun cancelOrder(@Path("id") id: String, @Body request: CancelRequest): OrderSummary
    @POST("api/devices") suspend fun registerDevice(@Body request: DeviceRequest): Map<String, Boolean>
    @GET("api/b/work-orders") suspend fun workOrders(@Query("status") status: String? = null): List<WorkOrder>
    @POST("api/b/work-orders/{id}/accept") suspend fun accept(@Path("id") id: String, @Body action: WorkAction): WorkOrder
    @POST("api/b/work-orders/{id}/complete") suspend fun complete(@Path("id") id: String, @Body action: WorkAction): WorkOrder
    @POST("api/b/work-orders/{id}/report-exception") suspend fun reportException(@Path("id") id: String, @Body action: WorkAction): WorkOrder
    @GET("api/b/work-orders/sync") suspend fun sync(@Query("cursor") cursor: Long): Map<String, kotlinx.serialization.json.JsonElement>
}

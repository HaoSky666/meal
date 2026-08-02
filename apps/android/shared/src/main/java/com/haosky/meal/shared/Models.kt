package com.haosky.meal.shared

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull

@Serializable data class User(val userId: String, val tenantId: String, val name: String, val userType: String, val permissions: List<String> = emptyList(), val storeIds: List<String> = emptyList())
@Serializable data class Session(val accessToken: String, val refreshToken: String, val expiresIn: Long, val user: User)
@Serializable data class LoginRequest(val account: String, val password: String, val deviceId: String)
@Serializable data class RegisterRequest(val account: String, val name: String, val password: String, val deviceId: String)
@Serializable data class RefreshRequest(val refreshToken: String, val deviceId: String? = null)
@Serializable data class BusinessHours(val start: String = "", val end: String = "")
@Serializable data class Store(val id: String, val name: String, val status: String, val contact: String = "", val pickupNote: String = "", val businessHours: BusinessHours? = null, val timezone: String = "Asia/Shanghai")
@Serializable data class MenuSku(val id: String, val categoryId: String, val categoryName: String, val name: String, val description: String = "", val imageUrl: String = "", val status: String, val saleStatus: String, val inventoryStatus: String, val skuId: String, val skuName: String, val price: Int)
@Serializable data class CartItem(val skuId: String, val quantity: Int)
@Serializable data class CreateOrder(val storeId: String, val orderType: String, val note: String, val items: List<CartItem>)
@Serializable data class OrderSummary(val id: String, @SerialName("order_no") val orderNo: String, val status: String, @SerialName("total_amount") val totalAmount: Int, val note: String? = null, @SerialName("created_at") val createdAt: String, @SerialName("updated_at") val updatedAt: String = "", @SerialName("store_id") val storeId: String = "", @SerialName("order_type") val orderType: String = "PICKUP", val version: Int = 0, val items: List<OrderItem> = emptyList(), val timeline: List<OrderTimeline> = emptyList())
@Serializable data class OrderItem(val quantity: Int, val unitPrice: Int, val snapshot: DishSnapshot, val recipeSnapshot: JsonElement = JsonNull)
@Serializable data class OrderTimeline(@SerialName("from_status") val fromStatus: String? = null, @SerialName("to_status") val toStatus: String, val reason: String = "", @SerialName("created_at") val createdAt: String)
@Serializable data class WorkOrder(val id: String, @SerialName("order_id") val orderId: String, @SerialName("order_no") val orderNo: String, val status: String, val version: Int, @SerialName("store_id") val storeId: String = "", @SerialName("store_name") val storeName: String = "", @SerialName("group_name") val groupName: String = "", @SerialName("assignee_name") val assigneeName: String? = null, val items: List<WorkItem> = emptyList())
@Serializable data class WorkItem(val quantity: Int, val snapshot: DishSnapshot, val recipeSnapshot: RecipeContent = RecipeContent())
@Serializable data class DishSnapshot(val dishName: String, val skuName: String, val unitPrice: Int)
@Serializable data class RecipeContent(val description: String = "", val tips: String = "", val ingredients: List<RecipeIngredient> = emptyList(), val steps: List<RecipeStep> = emptyList(), val versionNo: Int = 0)
@Serializable data class RecipeIngredient(val name: String, val amount: String = "")
@Serializable data class RecipeStep(val stepNo: Int, val title: String, val instruction: String, val durationSeconds: Int, val mediaUrl: String = "", val versionNo: Int = 0)
@Serializable data class WorkAction(val version: Int, val reason: String? = null)
@Serializable data class DeviceRequest(val appType: String, val deviceId: String, val pushChannel: String, val pushToken: String)
@Serializable data class CancelRequest(val reason: String)

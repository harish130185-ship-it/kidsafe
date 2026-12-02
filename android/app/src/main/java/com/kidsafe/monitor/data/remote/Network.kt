package com.kidsafe.monitor.data.remote

import com.google.gson.annotations.SerializedName
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.*
import java.util.concurrent.TimeUnit

data class InstalledAppInfo(
    @SerializedName("package") val packageName: String,
    @SerializedName("name") val name: String,
    @SerializedName("category") val category: String = "Other",
    @SerializedName("durationMs") val durationMs: Long = 0L
)

data class SyncReportRequest(
    @SerializedName("childId") val childId: String,
    @SerializedName("day") val day: String,
    @SerializedName("screenUnlocksApprox") val screenUnlocksApprox: Int,
    @SerializedName("batteryLevel") val batteryLevel: Int,
    @SerializedName("apps") val apps: List<RemoteAppUsage>,
    @SerializedName("timeline") val timeline: List<RemoteTimelineEvent>,
    @SerializedName("installedApps") val installedApps: List<InstalledAppInfo> = emptyList()
)

data class RemoteAppUsage(
    @SerializedName("package") val packageName: String,
    @SerializedName("name") val name: String,
    @SerializedName("category") val category: String,
    @SerializedName("durationMs") val durationMs: Long
)

data class RemoteTimelineEvent(
    @SerializedName("id") val id: String,
    @SerializedName("package") val packageName: String,
    @SerializedName("name") val name: String,
    @SerializedName("event") val event: String,
    @SerializedName("time") val time: Long,
    @SerializedName("durationMs") val durationMs: Long?,
    @SerializedName("category") val category: String,
    @SerializedName("confidence") val confidence: String,
    @SerializedName("source") val source: String
)

data class SyncResponse(
    @SerializedName("ok") val ok: Boolean,
    @SerializedName("syncedAt") val syncedAt: Long
)

data class LimitsResponse(
    @SerializedName("ok") val ok: Boolean = true,
    @SerializedName("limits") val limits: List<RemoteLimitItem> = emptyList(),
    @SerializedName("availableApps") val availableApps: List<InstalledAppInfo> = emptyList(),
    @SerializedName("dailyLimitMinutes") val dailyLimitMinutes: Int = 120,
    @SerializedName("preventUninstall") val preventUninstall: Boolean = false,
    @SerializedName("mpinEnabled") val mpinEnabled: Boolean = false,
    @SerializedName("mpinSalt") val mpinSalt: String = "",
    @SerializedName("mpinHash") val mpinHash: String = "",
    @SerializedName("mpinUpdatedAt") val mpinUpdatedAt: Long = 0L,
    @SerializedName("serverTime") val serverTime: Long = 0L
)

data class RemoteLimitItem(
    @SerializedName("package") val packageName: String,
    @SerializedName("name") val name: String,
    @SerializedName("category") val category: String,
    @SerializedName("dailyLimitMinutes") val dailyLimitMinutes: Int,
    @SerializedName("isBlocked") val isBlocked: Boolean,
    @SerializedName("lockUntil") val lockUntil: Long = 0L,
    @SerializedName("scheduleStart") val scheduleStart: String? = null,
    @SerializedName("scheduleEnd") val scheduleEnd: String? = null
)

data class SaveLimitRequest(
    @SerializedName("childId") val childId: String,
    @SerializedName("package") val packageName: String,
    @SerializedName("name") val name: String,
    @SerializedName("category") val category: String,
    @SerializedName("dailyLimitMinutes") val dailyLimitMinutes: Int = 0,
    @SerializedName("isBlocked") val isBlocked: Boolean = false,
    @SerializedName("lockUntil") val lockUntil: Long? = null,
    @SerializedName("lockDurationMinutes") val lockDurationMinutes: Int? = null,
    @SerializedName("scheduleStart") val scheduleStart: String? = null,
    @SerializedName("scheduleEnd") val scheduleEnd: String? = null,
    @SerializedName("action") val action: String? = null
)

data class SaveLimitResponse(
    @SerializedName("ok") val ok: Boolean = false,
    @SerializedName("limits") val limits: List<RemoteLimitItem> = emptyList(),
    @SerializedName("serverTime") val serverTime: Long = 0L,
    @SerializedName("error") val error: String? = null
)

data class ClaimPairingRequest(
    @SerializedName("pairingCode") val pairingCode: String,
    @SerializedName("deviceName") val deviceName: String,
    @SerializedName("deviceModel") val deviceModel: String,
    @SerializedName("androidVersion") val androidVersion: String,
    @SerializedName("appGuid") val appGuid: String,
    @SerializedName("batteryLevel") val batteryLevel: Int? = null
)

data class ClaimPairingResponse(
    @SerializedName("ok") val ok: Boolean,
    @SerializedName("deviceToken") val deviceToken: String?,
    @SerializedName("childId") val childId: String?,
    @SerializedName("childName") val childName: String?,
    @SerializedName("childAge") val childAge: Int? = null,
    @SerializedName("dailyLimitMinutes") val dailyLimitMinutes: Int? = null,
    @SerializedName("error") val error: String?
)

data class DirectLinkRequest(
    @SerializedName("childId") val childId: String? = null,
    @SerializedName("childName") val childName: String? = null,
    @SerializedName("childAge") val childAge: Int? = null,
    @SerializedName("dailyLimitMinutes") val dailyLimitMinutes: Int? = null,
    @SerializedName("deviceName") val deviceName: String,
    @SerializedName("deviceModel") val deviceModel: String,
    @SerializedName("androidVersion") val androidVersion: String,
    @SerializedName("appGuid") val appGuid: String,
    @SerializedName("batteryLevel") val batteryLevel: Int? = null
)

data class ParentProfileDto(
    @SerializedName("id") val id: String = "",
    @SerializedName("name") val name: String = "",
    @SerializedName("email") val email: String = "",
    @SerializedName("mpinEnabled") val mpinEnabled: Boolean = false,
    @SerializedName("mpinUpdatedAt") val mpinUpdatedAt: Long = 0L
)

data class PasswordLoginRequest(
    @SerializedName("email") val email: String,
    @SerializedName("password") val password: String
)

data class RegisterRequest(
    @SerializedName("name") val name: String,
    @SerializedName("email") val email: String,
    @SerializedName("password") val password: String
)

data class PasswordLoginResponse(
    @SerializedName("ok") val ok: Boolean,
    @SerializedName("token") val token: String? = null,
    @SerializedName("parent") val parent: ParentProfileDto? = null,
    @SerializedName("message") val message: String? = null,
    @SerializedName("error") val error: String? = null
)

data class ChildDto(
    @SerializedName("id") val id: String = "",
    @SerializedName("name") val name: String = "Child",
    @SerializedName("age") val age: Int = 10,
    @SerializedName("deviceName") val deviceName: String? = null,
    @SerializedName("deviceModel") val deviceModel: String? = null,
    @SerializedName("batteryLevel") val batteryLevel: Int? = null,
    @SerializedName("isOnline") val isOnline: Boolean = false,
    @SerializedName("lastSyncAt") val lastSyncAt: Long = 0L,
    @SerializedName("dailyLimitMinutes") val dailyLimitMinutes: Int = 120,
    @SerializedName("preventUninstall") val preventUninstall: Boolean = false
)

data class ChildrenResponse(
    @SerializedName("children") val children: List<ChildDto> = emptyList()
)

data class UpsertChildRequest(
    @SerializedName("id") val id: String? = null,
    @SerializedName("name") val name: String,
    @SerializedName("age") val age: Int,
    @SerializedName("dailyLimitMinutes") val dailyLimitMinutes: Int
)

data class UpsertChildResponse(
    @SerializedName("ok") val ok: Boolean = false,
    @SerializedName("child") val child: ChildDto? = null,
    @SerializedName("availableChildren") val availableChildren: List<ChildDto> = emptyList(),
    @SerializedName("error") val error: String? = null
)

data class GeneratePairingRequest(
    @SerializedName("childId") val childId: String
)

data class GeneratePairingResponse(
    @SerializedName("ok") val ok: Boolean = false,
    @SerializedName("pairingCode") val pairingCode: String? = null,
    @SerializedName("childId") val childId: String? = null,
    @SerializedName("childName") val childName: String? = null,
    @SerializedName("error") val error: String? = null
)

data class AppVersionResponse(
    @SerializedName("ok") val ok: Boolean = true,
    @SerializedName("versionName") val versionName: String,
    @SerializedName("versionCode") val versionCode: Int,
    @SerializedName("downloadUrl") val downloadUrl: String,
    @SerializedName("releaseNotes") val releaseNotes: String? = null
)

data class DevicePingResponse(
    @SerializedName("ok") val ok: Boolean = false,
    @SerializedName("childId") val childId: String? = null,
    @SerializedName("syncRequestedAt") val syncRequestedAt: Long = 0L,
    @SerializedName("lastSyncAt") val lastSyncAt: Long = 0L,
    @SerializedName("shouldSyncNow") val shouldSyncNow: Boolean = false
)

data class SetParentMpinRequest(
    @SerializedName("mpin") val mpin: String? = null,
    @SerializedName("generate") val generate: Boolean = false,
    @SerializedName("length") val length: Int = 4,
    @SerializedName("action") val action: String? = null
)

data class SetParentMpinResponse(
    @SerializedName("ok") val ok: Boolean = false,
    @SerializedName("mpin") val mpin: String? = null,
    @SerializedName("mpinEnabled") val mpinEnabled: Boolean = false,
    @SerializedName("mpinUpdatedAt") val mpinUpdatedAt: Long = 0L,
    @SerializedName("error") val error: String? = null
)

data class DeviceMpinUnlockRequest(
    @SerializedName("package") val packageName: String? = null,
    @SerializedName("mpin") val mpin: String,
    @SerializedName("mode") val mode: String = "temp_15m"
)

data class DeviceMpinUnlockResponse(
    @SerializedName("ok") val ok: Boolean = false,
    @SerializedName("mode") val mode: String = "temp_15m",
    @SerializedName("limits") val limits: List<RemoteLimitItem> = emptyList(),
    @SerializedName("serverTime") val serverTime: Long = 0L,
    @SerializedName("error") val error: String? = null
)

data class UpdateChildSecurityRequest(
    @SerializedName("childId") val childId: String,
    @SerializedName("preventUninstall") val preventUninstall: Boolean
)

data class UpdateChildSecurityResponse(
    @SerializedName("ok") val ok: Boolean = false,
    @SerializedName("child") val child: ChildDto? = null,
    @SerializedName("error") val error: String? = null
)

interface KidSafeApiService {
    @POST("api/upload")
    suspend fun uploadReport(
        @Header("Authorization") bearerToken: String,
        @Body report: SyncReportRequest
    ): Response<SyncResponse>

    @GET("api/limits")
    suspend fun fetchLimits(
        @Header("Authorization") bearerToken: String,
        @Query("childId") childId: String
    ): Response<LimitsResponse>

    @POST("api/limits")
    suspend fun saveAppLimit(
        @Header("Authorization") bearerToken: String,
        @Body request: SaveLimitRequest
    ): Response<SaveLimitResponse>

    @GET("api/device/ping")
    suspend fun pingDevice(
        @Header("Authorization") bearerToken: String
    ): Response<DevicePingResponse>

    @POST("api/pairing/claim")
    suspend fun claimPairing(
        @Body request: ClaimPairingRequest
    ): Response<ClaimPairingResponse>

    @POST("api/pairing/link-direct")
    suspend fun linkDirect(
        @Header("Authorization") bearerToken: String,
        @Body request: DirectLinkRequest
    ): Response<ClaimPairingResponse>

    @POST("api/pairing/generate")
    suspend fun generatePairingCode(
        @Header("Authorization") bearerToken: String,
        @Body request: GeneratePairingRequest
    ): Response<GeneratePairingResponse>

    @POST("api/auth/password-login")
    suspend fun loginWithPassword(
        @Body request: PasswordLoginRequest
    ): Response<PasswordLoginResponse>

    @POST("api/auth/register")
    suspend fun registerParent(
        @Body request: RegisterRequest
    ): Response<PasswordLoginResponse>

    @GET("api/children")
    suspend fun fetchChildren(
        @Header("Authorization") bearerToken: String
    ): Response<ChildrenResponse>

    @POST("api/children")
    suspend fun upsertChild(
        @Header("Authorization") bearerToken: String,
        @Body request: UpsertChildRequest
    ): Response<UpsertChildResponse>

    @GET("api/app-version")
    suspend fun checkAppVersion(): Response<AppVersionResponse>

    @POST("api/device/mpin-unlock")
    suspend fun deviceMpinUnlock(
        @Header("Authorization") bearerToken: String,
        @Body request: DeviceMpinUnlockRequest
    ): Response<DeviceMpinUnlockResponse>

    @POST("api/parent/mpin")
    suspend fun setParentMpin(
        @Header("Authorization") bearerToken: String,
        @Body request: SetParentMpinRequest
    ): Response<SetParentMpinResponse>

    @POST("api/children/security")
    suspend fun updateChildSecurity(
        @Header("Authorization") bearerToken: String,
        @Body request: UpdateChildSecurityRequest
    ): Response<UpdateChildSecurityResponse>
}

object ApiClient {
    fun create(baseUrl: String): KidSafeApiService {
        val logging = HttpLoggingInterceptor().apply {
            level = HttpLoggingInterceptor.Level.BODY
        }
        val okHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .addInterceptor(logging)
            .build()

        val normalizedUrl = if (baseUrl.endsWith("/")) baseUrl else "$baseUrl/"

        return Retrofit.Builder()
            .baseUrl(normalizedUrl)
            .client(okHttpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(KidSafeApiService::class.java)
    }
}

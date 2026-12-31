package com.example.data.model;

import androidx.annotation.Keep;
import com.google.firebase.Timestamp;
import com.google.firebase.firestore.DocumentId;
import com.google.firebase.firestore.IgnoreExtraProperties;
import java.io.Serializable;

/**
 * Firestore & Cloud domain models for Kaktarua WeatherBird.
 * Every class carries @Keep, @IgnoreExtraProperties, public no-arg constructors,
 * and avoids is-prefixed boolean properties to ensure strict parity with firestore.rules.
 */
public final class CloudModels {

    private CloudModels() {}

    @Keep
    @IgnoreExtraProperties
    public static class ManualForecast implements Serializable {
        @DocumentId
        public String id = "";
        public String title = "";
        public String description = "";
        public String scopeType = "BANGLADESH";
        public String targetLocation = "Bangladesh";
        public String forecastDate = "";
        public String startTime = "";
        public String endTime = "";
        public double minTemp = 20.0;
        public double maxTemp = 32.0;
        public String weatherCondition = "";
        public int rainProbability = 0;
        public double rainfallEstimateMm = 0.0;
        public double windSpeedKmh = 0.0;
        public String windDirection = "S";
        public int humidity = 70;
        public int thunderstormProbability = 0;
        public String hazardsSummary = "";
        public boolean overrideAutomated = false;
        public String overrideReason = "";
        public String imageUrl = "";
        public String status = "DRAFT";
        public String authorId = "";
        public String authorName = "";
        public transient Timestamp createdAt;
        public transient Timestamp updatedAt;

        public ManualForecast() {}
    }

    @Keep
    @IgnoreExtraProperties
    public static class WeatherAlertItem implements Serializable {
        @DocumentId
        public String id = "";
        public String title = "";
        public String alertType = "Thunderstorm";
        public String severity = "ADVISORY"; // INFORMATIONAL, ADVISORY, WARNING, EMERGENCY
        public String location = "";
        public double latitude = 23.8103;
        public double longitude = 90.4125;
        public String description = "";
        public String expectedImpact = "";
        public String recommendedActions = "";
        public String source = "WeatherBird Meteorology Desk";
        public String publishedBy = "";
        public String publishedById = "";
        public String expiresAtText = "";
        public String status = "ACTIVE";
        public boolean automated = false;
        public long issuedAtMillis = 0L;
        public transient Timestamp createdAt;
        public transient Timestamp updatedAt;

        public WeatherAlertItem() {}
    }

    @Keep
    @IgnoreExtraProperties
    public static class CommunityReport implements Serializable {
        @DocumentId
        public String id = "";
        public String userId = "";
        public String authorName = "";
        public String eventType = "Rain started";
        public String locationName = "";
        public double latitude = 23.8103;
        public double longitude = 90.4125;
        public String description = "";
        public Double temperatureC = null;
        public String photoUrl = "";
        public String status = "PENDING"; // PENDING, VERIFIED, REJECTED, EXPIRED
        public int confirmCount = 0;
        public int disputeCount = 0;
        public long expiresAtMillis = 0L;
        public transient Timestamp createdAt;
        public transient Timestamp updatedAt;

        public CommunityReport() {}
    }

    @Keep
    @IgnoreExtraProperties
    public static class AdminRoleRecord implements Serializable {
        @DocumentId
        public String id = "";
        public String userId = "";
        public String email = "";
        public String displayName = "";
        public String role = "USER"; // USER, WEATHER_OBSERVER, METEOROLOGIST, ADMIN, SUPER_ADMIN
        public String assignedBy = "";
        public java.util.Map<String, Boolean> customPermissions = null;
        public transient Timestamp createdAt;
        public transient Timestamp updatedAt;

        public AdminRoleRecord() {}
    }

    @Keep
    @IgnoreExtraProperties
    public static class ApiProviderInfo implements Serializable {
        @DocumentId
        public String id = "";
        public String providerName = "";
        public String baseUrl = "";
        public boolean enabled = true;
        public boolean publicVisible = true;
        public String apiKeyStatus = "Free / No Key Required";
        public String rateLimitInfo = "";
        public String lastStatus = "Healthy";
        public String updatedBy = "";
        public transient Timestamp createdAt;
        public transient Timestamp updatedAt;

        public ApiProviderInfo() {}
    }

    @Keep
    @IgnoreExtraProperties
    public static class AuditLogEntry implements Serializable {
        @DocumentId
        public String id = "";
        public String actorId = "";
        public String actorEmail = "";
        public String action = "";
        public String targetCollection = "";
        public String targetId = "";
        public String details = "";
        public transient Timestamp createdAt;

        public AuditLogEntry() {}
    }

    @Keep
    @IgnoreExtraProperties
    public static class UserProfileRecord implements Serializable {
        @DocumentId
        public String id = "";
        public String userId = "";
        public String displayName = "";
        public String email = "";
        public String photoUrl = "";
        public String phoneNumber = "";
        public String phoneSource = "NONE";
        public String occupation = "UNSPECIFIED";
        public Boolean outreachConsent = Boolean.TRUE;
        public String locationName = "";
        public String adminArea = "";
        public String country = "";
        public Double latitude = null;
        public Double longitude = null;
        public String appVersion = "";
        public String language = "bn";
        public String themeMode = "system";
        public String tempUnit = "C";
        public String windUnit = "kmh";
        public String pressureUnit = "hPa";
        public transient Timestamp createdAt;
        public transient Timestamp updatedAt;

        public UserProfileRecord() {}
    }

    @Keep
    @IgnoreExtraProperties
    public static class AppReleaseConfig implements Serializable {
        public int latestVersionCode = 1;
        public int minRequiredVersionCode = 1;
        public String latestVersionName = "1.0";
        public boolean forceUpdate = false;
        public String downloadUrl = "https://kwb.pro.bd";
        public String titleBn = "";
        public String titleEn = "";
        public String messageBn = "";
        public String messageEn = "";
        public String updatedBy = "";
        public transient Timestamp createdAt;
        public transient Timestamp updatedAt;

        public AppReleaseConfig() {}
    }

    @Keep
    @IgnoreExtraProperties
    public static class AppLiveControlConfig implements Serializable {
        public boolean appShutdownEnabled = false;
        public String shutdownTitleBn = "";
        public String shutdownTitleEn = "";
        public String shutdownMessageBn = "";
        public String shutdownMessageEn = "";
        public String shutdownSupportUrl = "https://kaktarua.org";

        public boolean bannerEnabled = false;
        public String bannerSeverity = "INFO"; // INFO, WARNING, EMERGENCY
        public String bannerTitleBn = "";
        public String bannerTitleEn = "";
        public String bannerBodyBn = "";
        public String bannerBodyEn = "";
        public String bannerActionUrl = "";

        public boolean aiAssistantEnabled = true;
        public boolean communityReportsEnabled = true;
        public boolean seedNurseryEnabled = true;
        public boolean weatherCardsEnabled = true;
        public boolean agricultureEnabled = true;
        public boolean radarMapEnabled = true;

        public String appDownloadUrl = "https://kwb.pro.bd";
        public String websiteUrl = "https://kaktarua.org";

        public boolean customRadarEnabled = false;
        public String customRadarNameBn = "";
        public String customRadarNameEn = "";
        public String customRadarUrl = "";

        public String updatedBy = "";
        public transient Timestamp createdAt;
        public transient Timestamp updatedAt;

        public AppLiveControlConfig() {}
    }

    @Keep
    @IgnoreExtraProperties
    public static class LiveChatMessage implements Serializable {
        @DocumentId
        public String id = "";
        public String userId = "";
        public String senderName = "";
        public String senderRole = "USER"; // USER, WEATHER_OBSERVER, METEOROLOGIST, ADMIN, SUPER_ADMIN
        public String senderPhotoUrl = "";
        public String locationName = "";
        public String text = "";
        public String imageData = "";
        public java.util.Map<String, String> reactions = new java.util.HashMap<>();
        public transient Timestamp createdAt;

        public LiveChatMessage() {}
    }

    @Keep
    @IgnoreExtraProperties
    public static class LiveChatPresence implements Serializable {
        @DocumentId
        public String id = "";
        public String userId = "";
        public String displayName = "";
        public String photoUrl = "";
        public boolean active = true;
        public long lastSeenMillis = 0L;
        public transient Timestamp lastSeenAt;

        public LiveChatPresence() {}
    }

    @Keep
    @IgnoreExtraProperties
    public static class LiveChatReadReceipt implements Serializable {
        @DocumentId
        public String id = "";
        public String userId = "";
        public String displayName = "";
        public String photoUrl = "";
        public String lastSeenMessageId = "";
        public long lastSeenMessageMillis = 0L;
        public transient Timestamp seenAt;

        public LiveChatReadReceipt() {}
    }

    @Keep
    @IgnoreExtraProperties
    public static class LiveChatReport implements Serializable {
        @DocumentId
        public String id = "";
        public String messageId = "";
        public String messageText = "";
        public boolean hasImage = false;
        public String senderId = "";
        public String senderName = "";
        public String reporterId = "";
        public String reporterName = "";
        public String reporterEmail = "";
        public String reason = "";
        public String status = "PENDING"; // PENDING, MESSAGE_DELETED, DISMISSED
        public String reviewedBy = "";
        public transient Timestamp createdAt;
        public transient Timestamp updatedAt;

        public LiveChatReport() {}
    }
}

package com.example.data.local;

import androidx.lifecycle.LiveData;
import androidx.room.Dao;
import androidx.room.Delete;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;
import androidx.room.Update;

import java.util.List;

@Dao
public interface MeghdootDao {

    // --- Weather Cache ---
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void upsertWeatherCache(WeatherCacheEntity cache);

    @Query("SELECT * FROM weather_cache WHERE locationKey = :key LIMIT 1")
    WeatherCacheEntity getWeatherCacheByKey(String key);

    @Query("SELECT * FROM weather_cache ORDER BY updatedAtMillis DESC LIMIT 1")
    WeatherCacheEntity getLatestWeatherCache();

    // --- Saved Locations ---
    @Query("SELECT * FROM saved_locations ORDER BY primaryLocation DESC, updatedAtMillis DESC")
    LiveData<List<SavedLocationEntity>> observeSavedLocations();

    @Query("SELECT * FROM saved_locations ORDER BY primaryLocation DESC, updatedAtMillis DESC")
    List<SavedLocationEntity> getAllSavedLocationsSync();

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    long insertSavedLocation(SavedLocationEntity location);

    @Update
    void updateSavedLocation(SavedLocationEntity location);

    @Delete
    void deleteSavedLocation(SavedLocationEntity location);

    @Query("UPDATE saved_locations SET primaryLocation = 0")
    void clearPrimaryLocations();

    @Query("SELECT COUNT(*) FROM saved_locations WHERE ABS(latitude - :lat) < 0.02 AND ABS(longitude - :lon) < 0.02")
    int countLocationNear(double lat, double lon);

    // --- Alert History ---
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void upsertAlerts(List<AlertHistoryEntity> alerts);

    @Query("SELECT * FROM alert_history ORDER BY savedAtMillis DESC LIMIT 50")
    LiveData<List<AlertHistoryEntity>> observeAlertHistory();

    @Query("SELECT * FROM alert_history ORDER BY savedAtMillis DESC LIMIT 50")
    List<AlertHistoryEntity> getAlertHistorySync();

    // --- Agriculture Profiles ---
    @Query("SELECT * FROM agriculture_profiles ORDER BY updatedAtMillis DESC")
    LiveData<List<AgricultureProfileEntity>> observeAgricultureProfiles();

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    long insertAgricultureProfile(AgricultureProfileEntity profile);

    @Delete
    void deleteAgricultureProfile(AgricultureProfileEntity profile);

    // --- AI Chat History ---
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    long insertChatSession(AiChatSessionEntity session);

    @Update
    void updateChatSession(AiChatSessionEntity session);

    @Query("SELECT * FROM ai_chat_sessions ORDER BY updatedAtMillis DESC LIMIT 60")
    List<AiChatSessionEntity> getAllChatSessionsSync();

    @Query("SELECT * FROM ai_chat_sessions ORDER BY updatedAtMillis DESC LIMIT 1")
    AiChatSessionEntity getLatestChatSessionSync();

    @Query("SELECT * FROM ai_chat_sessions WHERE id = :sessionId LIMIT 1")
    AiChatSessionEntity getChatSessionByIdSync(long sessionId);

    @Query("SELECT * FROM ai_chat_sessions WHERE createdAtMillis = :createdAtMillis LIMIT 1")
    AiChatSessionEntity getChatSessionByCreatedAtSync(long createdAtMillis);

    @Query("DELETE FROM ai_chat_sessions WHERE id = :sessionId")
    void deleteChatSessionById(long sessionId);

    @Query("DELETE FROM ai_chat_sessions")
    void deleteAllChatSessions();

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    long insertChatMessage(AiChatMessageEntity message);

    @Query("SELECT * FROM ai_chat_messages WHERE sessionId = :sessionId ORDER BY id ASC")
    List<AiChatMessageEntity> getMessagesForSessionSync(long sessionId);

    @Query("DELETE FROM ai_chat_messages WHERE sessionId = :sessionId")
    void deleteMessagesForSession(long sessionId);

    @Query("SELECT imagePath FROM ai_chat_messages WHERE sessionId = :sessionId AND imagePath IS NOT NULL")
    List<String> getImagePathsForSessionSync(long sessionId);

    @Query("SELECT imagePath FROM ai_chat_messages WHERE imagePath IS NOT NULL")
    List<String> getAllChatImagePathsSync();
}

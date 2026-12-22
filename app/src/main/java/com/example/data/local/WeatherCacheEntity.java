package com.example.data.local;

import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.PrimaryKey;

@Entity(tableName = "weather_cache")
public class WeatherCacheEntity {
    @PrimaryKey
    @NonNull
    public String locationKey;

    public String locationName;
    public double latitude;
    public double longitude;
    public String snapshotJson;
    public String providerName;
    public long updatedAtMillis;

    public WeatherCacheEntity(@NonNull String locationKey,
                              String locationName,
                              double latitude,
                              double longitude,
                              String snapshotJson,
                              String providerName,
                              long updatedAtMillis) {
        this.locationKey = locationKey;
        this.locationName = locationName;
        this.latitude = latitude;
        this.longitude = longitude;
        this.snapshotJson = snapshotJson;
        this.providerName = providerName;
        this.updatedAtMillis = updatedAtMillis;
    }
}

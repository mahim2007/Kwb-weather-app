package com.example.data.local;

import androidx.room.Entity;
import androidx.room.PrimaryKey;

@Entity(tableName = "saved_locations")
public class SavedLocationEntity {
    @PrimaryKey(autoGenerate = true)
    public long id;

    public String cloudDocId;
    public String name;
    public String customLabel;
    public String adminArea;
    public String country;
    public double latitude;
    public double longitude;
    public boolean alertsEnabled;
    public boolean primaryLocation;
    public long updatedAtMillis;

    public SavedLocationEntity(String cloudDocId,
                               String name,
                               String customLabel,
                               String adminArea,
                               String country,
                               double latitude,
                               double longitude,
                               boolean alertsEnabled,
                               boolean primaryLocation,
                               long updatedAtMillis) {
        this.cloudDocId = cloudDocId;
        this.name = name;
        this.customLabel = customLabel;
        this.adminArea = adminArea;
        this.country = country;
        this.latitude = latitude;
        this.longitude = longitude;
        this.alertsEnabled = alertsEnabled;
        this.primaryLocation = primaryLocation;
        this.updatedAtMillis = updatedAtMillis;
    }

    public String getEffectiveLabel() {
        return (customLabel != null && !customLabel.trim().isEmpty()) ? customLabel : name;
    }
}

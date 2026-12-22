package com.example.data.local;

import androidx.room.Entity;
import androidx.room.PrimaryKey;

@Entity(tableName = "agriculture_profiles")
public class AgricultureProfileEntity {
    @PrimaryKey(autoGenerate = true)
    public long id;

    public String cloudDocId;
    public String cropType;
    public String plantingDate;
    public String growthStage;
    public String locationName;
    public double latitude;
    public double longitude;
    public String notes;
    public long updatedAtMillis;

    public AgricultureProfileEntity(String cloudDocId,
                                    String cropType,
                                    String plantingDate,
                                    String growthStage,
                                    String locationName,
                                    double latitude,
                                    double longitude,
                                    String notes,
                                    long updatedAtMillis) {
        this.cloudDocId = cloudDocId;
        this.cropType = cropType;
        this.plantingDate = plantingDate;
        this.growthStage = growthStage;
        this.locationName = locationName;
        this.latitude = latitude;
        this.longitude = longitude;
        this.notes = notes;
        this.updatedAtMillis = updatedAtMillis;
    }
}

package com.example.data.local;

import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.PrimaryKey;

@Entity(tableName = "alert_history")
public class AlertHistoryEntity {
    @PrimaryKey
    @NonNull
    public String alertId;

    public String title;
    public String alertType;
    public String severity;
    public String location;
    public String description;
    public String expectedImpact;
    public String recommendedActions;
    public String source;
    public String publishedBy;
    public String expiresAtText;
    public boolean automated;
    public long savedAtMillis;

    public AlertHistoryEntity(@NonNull String alertId,
                              String title,
                              String alertType,
                              String severity,
                              String location,
                              String description,
                              String expectedImpact,
                              String recommendedActions,
                              String source,
                              String publishedBy,
                              String expiresAtText,
                              boolean automated,
                              long savedAtMillis) {
        this.alertId = alertId;
        this.title = title;
        this.alertType = alertType;
        this.severity = severity;
        this.location = location;
        this.description = description;
        this.expectedImpact = expectedImpact;
        this.recommendedActions = recommendedActions;
        this.source = source;
        this.publishedBy = publishedBy;
        this.expiresAtText = expiresAtText;
        this.automated = automated;
        this.savedAtMillis = savedAtMillis;
    }
}

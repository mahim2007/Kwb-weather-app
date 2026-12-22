package com.example.data.local;

import androidx.room.Entity;
import androidx.room.PrimaryKey;

@Entity(tableName = "ai_chat_sessions")
public class AiChatSessionEntity {

    @PrimaryKey(autoGenerate = true)
    public long id;

    public String title;
    public String preview;
    public String locationName;
    public int messageCount;
    public long createdAtMillis;
    public long updatedAtMillis;

    public AiChatSessionEntity() {
    }
}

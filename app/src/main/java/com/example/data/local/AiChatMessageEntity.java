package com.example.data.local;

import androidx.annotation.Nullable;
import androidx.room.Entity;
import androidx.room.ForeignKey;
import androidx.room.Index;
import androidx.room.PrimaryKey;

@Entity(
        tableName = "ai_chat_messages",
        foreignKeys = @ForeignKey(
                entity = AiChatSessionEntity.class,
                parentColumns = "id",
                childColumns = "sessionId",
                onDelete = ForeignKey.CASCADE
        ),
        indices = {@Index(value = {"sessionId"})}
)
public class AiChatMessageEntity {

    @PrimaryKey(autoGenerate = true)
    public long id;

    public long sessionId;
    public boolean fromUser;
    public String text;
    @Nullable
    public String imagePath;
    public long timestampMillis;

    public AiChatMessageEntity() {
    }
}

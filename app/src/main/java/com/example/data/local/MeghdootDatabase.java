package com.example.data.local;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.room.Database;
import androidx.room.Room;
import androidx.room.RoomDatabase;
import androidx.room.migration.Migration;
import androidx.sqlite.db.SupportSQLiteDatabase;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@Database(
        entities = {
                WeatherCacheEntity.class,
                SavedLocationEntity.class,
                AlertHistoryEntity.class,
                AgricultureProfileEntity.class,
                AiChatSessionEntity.class,
                AiChatMessageEntity.class
        },
        version = 2,
        exportSchema = false
)
public abstract class MeghdootDatabase extends RoomDatabase {

    private static volatile MeghdootDatabase INSTANCE;
    public static final ExecutorService DB_EXECUTOR = Executors.newFixedThreadPool(4);

    static final Migration MIGRATION_1_2 = new Migration(1, 2) {
        @Override
        public void migrate(@NonNull SupportSQLiteDatabase db) {
            db.execSQL("CREATE TABLE IF NOT EXISTS `ai_chat_sessions` ("
                    + "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, "
                    + "`title` TEXT, "
                    + "`preview` TEXT, "
                    + "`locationName` TEXT, "
                    + "`messageCount` INTEGER NOT NULL, "
                    + "`createdAtMillis` INTEGER NOT NULL, "
                    + "`updatedAtMillis` INTEGER NOT NULL)");
            db.execSQL("CREATE TABLE IF NOT EXISTS `ai_chat_messages` ("
                    + "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, "
                    + "`sessionId` INTEGER NOT NULL, "
                    + "`fromUser` INTEGER NOT NULL, "
                    + "`text` TEXT, "
                    + "`imagePath` TEXT, "
                    + "`timestampMillis` INTEGER NOT NULL, "
                    + "FOREIGN KEY(`sessionId`) REFERENCES `ai_chat_sessions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)");
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_ai_chat_messages_sessionId` "
                    + "ON `ai_chat_messages` (`sessionId`)");
        }
    };

    public abstract MeghdootDao dao();

    public static MeghdootDatabase getInstance(Context context) {
        if (INSTANCE == null) {
            synchronized (MeghdootDatabase.class) {
                if (INSTANCE == null) {
                    INSTANCE = Room.databaseBuilder(
                                    context.getApplicationContext(),
                                    MeghdootDatabase.class,
                                    "meghdoot_offline_db"
                            )
                            .addMigrations(MIGRATION_1_2)
                            .fallbackToDestructiveMigration()
                            .build();
                }
            }
        }
        return INSTANCE;
    }
}

package com.lonerxone.siphon.di

import android.content.Context
import androidx.room.Room
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.lonerxone.siphon.data.db.SiphonDatabase
import com.lonerxone.siphon.data.db.dao.DownloadDao
import com.lonerxone.siphon.data.db.dao.WaitlistRuleDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    private val MIGRATION_1_2 = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE waitlist_rules ADD COLUMN allowedSsids TEXT NOT NULL DEFAULT ''")
        }
    }

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): SiphonDatabase {
        return Room.databaseBuilder(
            context,
            SiphonDatabase::class.java,
            SiphonDatabase.DATABASE_NAME
        )
        .addMigrations(MIGRATION_1_2)
        .fallbackToDestructiveMigration()
        .build()
    }

    @Provides
    fun provideDownloadDao(database: SiphonDatabase): DownloadDao {
        return database.downloadDao()
    }

    @Provides
    fun provideWaitlistRuleDao(database: SiphonDatabase): WaitlistRuleDao {
        return database.waitlistRuleDao()
    }
}

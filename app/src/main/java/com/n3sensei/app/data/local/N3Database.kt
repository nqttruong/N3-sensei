package com.n3sensei.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import com.n3sensei.app.data.local.dao.AnalyticsDao
import com.n3sensei.app.data.local.dao.BackupDao
import com.n3sensei.app.data.local.dao.ContentDao
import com.n3sensei.app.data.local.dao.ContrastDao
import com.n3sensei.app.data.local.dao.ListeningDao
import com.n3sensei.app.data.local.dao.SessionContinuityDao
import com.n3sensei.app.data.local.entity.SyncEventConflictEntity
import com.n3sensei.app.data.local.entity.ServerReviewEventEntity
import com.n3sensei.app.data.local.entity.ReviewSessionSlotEntity
import com.n3sensei.app.data.local.entity.SessionSyncCursorEntity
import com.n3sensei.app.data.local.entity.SessionSyncOutboxEntity
import com.n3sensei.app.data.local.entity.SyncProgressOutboxEntity
import com.n3sensei.app.data.local.entity.SyncProgressStateEntity
import com.n3sensei.app.data.local.dao.ContentPackDao
import com.n3sensei.app.data.local.dao.ProgressDao
import com.n3sensei.app.data.local.dao.ReminderHistoryDao
import com.n3sensei.app.data.local.dao.ReviewSessionDao
import com.n3sensei.app.data.local.dao.UserContentDao
import com.n3sensei.app.data.local.entity.ContentPackEntity
import com.n3sensei.app.data.local.entity.ContentSourceEntity
import com.n3sensei.app.data.local.entity.ErrorRecordEntity
import com.n3sensei.app.data.local.entity.ErrorReviewLogEntity
import com.n3sensei.app.data.local.entity.ExamAnswerEntity
import com.n3sensei.app.data.local.entity.ExamAttemptEntity
import com.n3sensei.app.data.local.entity.ExamAttemptItemEntity
import com.n3sensei.app.data.local.entity.ExamFlagEntity
import com.n3sensei.app.data.local.entity.ExamPassageEntity
import com.n3sensei.app.data.local.entity.ExamQuestionEntity
import com.n3sensei.app.data.local.entity.ExamQuestionItemEntity
import com.n3sensei.app.data.local.entity.ExamSectionEntity
import com.n3sensei.app.data.local.entity.ExamSetEntity
import com.n3sensei.app.data.local.entity.ExampleSentenceEntity
import com.n3sensei.app.data.local.entity.GrammarEntity
import com.n3sensei.app.data.local.entity.GrammarExampleCrossRef
import com.n3sensei.app.data.local.entity.GrammarExerciseEntity
import com.n3sensei.app.data.local.entity.ItemMarkEntity
import com.n3sensei.app.data.local.entity.KanjiEntity
import com.n3sensei.app.data.local.entity.KanjiExampleCrossRef
import com.n3sensei.app.data.local.entity.LearningProgressEntity
import com.n3sensei.app.data.local.entity.LessonEntity
import com.n3sensei.app.data.local.entity.ReminderHistoryEntity
import com.n3sensei.app.data.local.entity.ReviewItemEntity
import com.n3sensei.app.data.local.entity.ReviewRecordEntity
import com.n3sensei.app.data.local.entity.ReviewSessionEntity
import com.n3sensei.app.data.local.entity.TagEntity
import com.n3sensei.app.data.local.entity.UserContentEditEntity
import com.n3sensei.app.data.local.entity.UserKanjiExampleEntity
import com.n3sensei.app.data.local.entity.UserWordEntity
import com.n3sensei.app.data.local.entity.UserWordTranslationEntity
import com.n3sensei.app.data.local.entity.VocabularyEntity
import com.n3sensei.app.data.local.entity.VocabularyExampleCrossRef
import com.n3sensei.app.data.local.entity.VocabularyKanjiLinkEntity
import com.n3sensei.app.data.local.entity.VocabularyTagCrossRef
import com.n3sensei.app.data.local.entity.SyncedExamEntity
import com.n3sensei.app.data.local.entity.SyncedPassageEntity
import com.n3sensei.app.data.local.entity.SyncedQuestionEntity
import com.n3sensei.app.data.local.entity.SyncedExplanationEntity
import com.n3sensei.app.data.local.entity.SyncedAttemptEntity
import com.n3sensei.app.data.local.entity.SyncedKnowledgeEntity
import com.n3sensei.app.data.local.entity.SyncedAttemptAnswerEntity
import com.n3sensei.app.data.local.entity.SyncedReviewItemEntity
import com.n3sensei.app.data.local.entity.SyncedReviewEventEntity
import com.n3sensei.app.data.local.entity.SyncCheckpointEntity
import com.n3sensei.app.data.local.entity.ContrastPackEntity
import com.n3sensei.app.data.local.entity.ContrastGroupEntity
import com.n3sensei.app.data.local.entity.ContrastItemEntity
import com.n3sensei.app.data.local.entity.ContrastNoteEntity
import com.n3sensei.app.data.local.entity.ContrastExampleEntity
import com.n3sensei.app.data.local.entity.ContrastQuestionEntity
import com.n3sensei.app.data.local.entity.ContrastOptionEntity
import com.n3sensei.app.data.local.entity.ContrastRetiredGroupEntity
import com.n3sensei.app.data.local.entity.ContrastProgressEntity
import com.n3sensei.app.data.local.entity.ContrastReviewEntity
import com.n3sensei.app.data.local.entity.ContrastSessionEntity
import com.n3sensei.app.data.local.entity.ContrastSessionItemEntity
import com.n3sensei.app.data.local.entity.ContrastAttemptEntity
import com.n3sensei.app.data.local.entity.ListeningAttemptEntity
import com.n3sensei.app.data.local.entity.ListeningAudioEntity
import com.n3sensei.app.data.local.entity.ListeningLessonEntity
import com.n3sensei.app.data.local.entity.ListeningLessonStateEntity
import com.n3sensei.app.data.local.entity.ListeningLessonTagEntity
import com.n3sensei.app.data.local.entity.ListeningOptionEntity
import com.n3sensei.app.data.local.entity.ListeningPackEntity
import com.n3sensei.app.data.local.entity.ListeningQuestionEntity
import com.n3sensei.app.data.local.entity.ListeningSelfReportEntity
import com.n3sensei.app.data.local.entity.ListeningDictationResultEntity
import com.n3sensei.app.data.local.entity.ListeningSessionEntity
import com.n3sensei.app.data.local.entity.ListeningSessionSlotEntity
import com.n3sensei.app.data.local.entity.ListeningDailyPlanEntity
import com.n3sensei.app.data.local.entity.ListeningDiagnosisEntity
import com.n3sensei.app.data.local.entity.ListeningSkillHistoryEntity
import com.n3sensei.app.data.local.entity.ListeningSkillProfileEntity
import com.n3sensei.app.data.local.entity.ListeningSkillStateEntity
import com.n3sensei.app.data.local.entity.ListeningUtteranceEntity

@Database(
    entities = [
        ContentSourceEntity::class,
        ContentPackEntity::class,
        LessonEntity::class,
        VocabularyEntity::class,
        KanjiEntity::class,
        GrammarEntity::class,
        GrammarExerciseEntity::class,
        ExampleSentenceEntity::class,
        VocabularyExampleCrossRef::class,
        KanjiExampleCrossRef::class,
        GrammarExampleCrossRef::class,
        TagEntity::class,
        VocabularyTagCrossRef::class,
        LearningProgressEntity::class,
        ReviewRecordEntity::class,
        ItemMarkEntity::class,
        ReviewSessionEntity::class,
        UserContentEditEntity::class,
        VocabularyKanjiLinkEntity::class,
        UserWordEntity::class,
        UserWordTranslationEntity::class,
        UserKanjiExampleEntity::class,
        ReminderHistoryEntity::class,
        ExamSetEntity::class,
        ExamSectionEntity::class,
        ExamPassageEntity::class,
        ExamQuestionEntity::class,
        ExamQuestionItemEntity::class,
        ExamAttemptEntity::class,
        ExamAnswerEntity::class,
        ExamFlagEntity::class,
        ExamAttemptItemEntity::class,
        ErrorReviewLogEntity::class,
        ErrorRecordEntity::class,
        ReviewItemEntity::class,
        SyncedExamEntity::class,
        SyncedPassageEntity::class,
        SyncedQuestionEntity::class,
        SyncedExplanationEntity::class,
        SyncedAttemptEntity::class,
        SyncedKnowledgeEntity::class,
        SyncedAttemptAnswerEntity::class,
        SyncedReviewItemEntity::class,
        SyncedReviewEventEntity::class,
        SyncCheckpointEntity::class,
        ContrastPackEntity::class,
        ContrastGroupEntity::class,
        ContrastItemEntity::class,
        ContrastNoteEntity::class,
        ContrastExampleEntity::class,
        ContrastQuestionEntity::class,
        ContrastOptionEntity::class,
        ContrastRetiredGroupEntity::class,
        ContrastProgressEntity::class,
        ContrastReviewEntity::class,
        ContrastSessionEntity::class,
        ContrastSessionItemEntity::class,
        ContrastAttemptEntity::class,
        SyncProgressOutboxEntity::class,
        SyncProgressStateEntity::class,
        SyncEventConflictEntity::class,
        ServerReviewEventEntity::class,
        ReviewSessionSlotEntity::class,
        SessionSyncOutboxEntity::class,
        SessionSyncCursorEntity::class,
        ListeningPackEntity::class,
        ListeningLessonEntity::class,
        ListeningAudioEntity::class,
        ListeningUtteranceEntity::class,
        ListeningQuestionEntity::class,
        ListeningOptionEntity::class,
        ListeningLessonTagEntity::class,
        ListeningAttemptEntity::class,
        ListeningSelfReportEntity::class,
        ListeningDictationResultEntity::class,
        ListeningSkillProfileEntity::class,
        ListeningSkillHistoryEntity::class,
        ListeningDiagnosisEntity::class,
        ListeningDailyPlanEntity::class,
        ListeningSessionEntity::class,
        ListeningSessionSlotEntity::class,
        ListeningLessonStateEntity::class,
        ListeningSkillStateEntity::class,
    ],
    version = N3Database.VERSION,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class N3Database : RoomDatabase() {
    abstract fun contentDao(): ContentDao
    abstract fun contentPackDao(): ContentPackDao
    abstract fun progressDao(): ProgressDao
    abstract fun analyticsDao(): AnalyticsDao
    abstract fun reviewSessionDao(): ReviewSessionDao
    abstract fun backupDao(): BackupDao
    abstract fun userContentDao(): UserContentDao
    abstract fun reminderHistoryDao(): ReminderHistoryDao
    abstract fun contrastDao(): ContrastDao
    abstract fun sessionContinuityDao(): SessionContinuityDao
    abstract fun listeningDao(): ListeningDao

    companion object {
        const val VERSION = 28
        const val NAME = "n3sensei.db"

        /**
         * The production database. Called once by the app container.
         *
         * @param onCorruption runs before a corrupt file is deleted and recreated (see [CorruptionAwareOpenHelperFactory]).
         */
        fun create(context: Context, name: String = NAME, onCorruption: (path: String?) -> Unit = {}): N3Database =
            Room.databaseBuilder(context.applicationContext, N3Database::class.java, name)
                .addMigrations(*N3Migrations.ALL)
                .openHelperFactory(CorruptionAwareOpenHelperFactory(FrameworkSQLiteOpenHelperFactory(), onCorruption))
                .build()
    }
}

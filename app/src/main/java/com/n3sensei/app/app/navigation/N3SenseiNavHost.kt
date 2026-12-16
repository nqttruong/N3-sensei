package com.n3sensei.app.app.navigation

import com.n3sensei.app.feature.listening.DictationViewModel
import com.n3sensei.app.feature.listening.QuickResponseHomeScreen
import com.n3sensei.app.feature.listening.QuickResponseHomeViewModel
import com.n3sensei.app.feature.listening.QuickResponseScreen
import com.n3sensei.app.feature.listening.QuickResponseViewModel
import com.n3sensei.app.domain.listening.quick.QuickResponseMode
import com.n3sensei.app.domain.listening.recommend.ListeningPlanService
import com.n3sensei.app.domain.listening.recommend.ListeningRecommender
import com.n3sensei.app.domain.listening.recommend.PracticeItem
import com.n3sensei.app.domain.listening.recommend.PracticeKind
import com.n3sensei.app.domain.listening.recommend.PreferencesPlanSettingsStore
import com.n3sensei.app.feature.listening.ListeningSkillProfileScreen
import com.n3sensei.app.feature.listening.ListeningSkillProfileViewModel
import com.n3sensei.app.domain.listening.diagnosis.ListeningDiagnosisService
import com.n3sensei.app.domain.listening.skill.ListeningSkillTracker
import com.n3sensei.app.feature.listening.ListeningDiagnosisScreen
import com.n3sensei.app.feature.listening.ListeningDiagnosisViewModel
import com.n3sensei.app.domain.listening.quick.QuickResponseSetup
import com.n3sensei.app.feature.listening.DictationScreen
import com.n3sensei.app.feature.listening.DictationListViewModel
import com.n3sensei.app.feature.listening.DictationListScreen
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavBackStackEntry
import com.n3sensei.app.domain.listening.player.PlaybackSpeed
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navDeepLink
import androidx.navigation.navigation
import androidx.navigation.toRoute
import com.n3sensei.app.R
import com.n3sensei.app.app.di.appSavedStateViewModel
import com.n3sensei.app.app.di.appViewModel
import com.n3sensei.app.app.reminder.ReminderDeepLinks
import com.n3sensei.app.core.designsystem.theme.LocalReduceMotion
import com.n3sensei.app.core.designsystem.theme.N3Motion
import com.n3sensei.app.core.ui.state.StudyLevelViewModel
import com.n3sensei.app.core.ui.state.DashboardViewModel
import com.n3sensei.app.domain.model.JlptLevel
import com.n3sensei.app.domain.level.StudyLevels
import com.n3sensei.app.domain.session.reviewScopeOf
import com.n3sensei.app.domain.srs.ReviewScope
import com.n3sensei.app.domain.contrast.ContrastSourceIds
import com.n3sensei.app.domain.edit.UserWords
import com.n3sensei.app.domain.model.ItemRef
import com.n3sensei.app.domain.model.ItemType
import com.n3sensei.app.domain.model.LearningStatus
import com.n3sensei.app.domain.practice.PracticeResult
import com.n3sensei.app.domain.srs.SubmitReviewUseCase
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.session.DifficultyBand
import com.n3sensei.app.domain.listening.session.SessionConditions
import com.n3sensei.app.domain.listening.session.SessionSetup
import com.n3sensei.app.feature.listening.ListeningHomeScreen
import com.n3sensei.app.feature.listening.ListeningLibraryViewModel
import com.n3sensei.app.feature.listening.ChunkDrillScreen
import com.n3sensei.app.feature.listening.ChunkDrillViewModel
import com.n3sensei.app.feature.listening.ChunkListeningListScreen
import com.n3sensei.app.feature.listening.ChunkListeningListViewModel
import com.n3sensei.app.feature.listening.ListeningAnswerReviewScreen
import com.n3sensei.app.feature.listening.ListeningAnswerReviewViewModel
import com.n3sensei.app.feature.listening.ListeningSessionScreen
import com.n3sensei.app.feature.listening.ListeningSessionSummaryScreen
import com.n3sensei.app.feature.listening.ListeningProgressViewModel
import com.n3sensei.app.feature.listening.ListeningHistoryViewModel
import com.n3sensei.app.feature.listening.ListeningHistoryScreen
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.n3sensei.app.feature.listening.ListeningHomeTab
import com.n3sensei.app.feature.listening.ListeningSessionSummaryViewModel
import com.n3sensei.app.feature.listening.ListeningSessionViewModel
import com.n3sensei.app.feature.listening.ListeningHomeViewModel
import com.n3sensei.app.feature.listening.ListeningLessonListScreen
import com.n3sensei.app.feature.listening.ListeningLessonListViewModel
import com.n3sensei.app.feature.contrast.ContrastErrorsScreen
import com.n3sensei.app.feature.contrast.ContrastErrorsViewModel
import com.n3sensei.app.feature.contrast.ContrastGroupScreen
import com.n3sensei.app.feature.contrast.ContrastHomeScreen
import com.n3sensei.app.feature.contrast.ContrastHomeViewModel
import com.n3sensei.app.feature.contrast.ContrastLearningViewModel
import com.n3sensei.app.feature.contrast.ContrastLibraryScreen
import com.n3sensei.app.feature.contrast.ContrastLibraryViewModel
import com.n3sensei.app.feature.contrast.ContrastLinksSection
import com.n3sensei.app.feature.contrast.ContrastLinksViewModel
import com.n3sensei.app.feature.contrast.ContrastPracticeScreen
import com.n3sensei.app.feature.contrast.ContrastPracticeViewModel
import com.n3sensei.app.feature.contrast.ContrastPreviewFrame
import com.n3sensei.app.feature.contrast.ContrastPreviewViewModel
import com.n3sensei.app.feature.contrast.ContrastProgressScreen
import com.n3sensei.app.feature.contrast.ContrastProgressViewModel
import com.n3sensei.app.feature.contrast.ContrastReviewScreen
import com.n3sensei.app.feature.contrast.ContrastReviewViewModel
import com.n3sensei.app.feature.contrast.ContrastSessionSummaryScreen
import com.n3sensei.app.feature.contrast.ContrastSessionSummaryViewModel
import com.n3sensei.app.feature.contrast.SourceLinks
import com.n3sensei.app.feature.edit.ContentEditScreen
import com.n3sensei.app.feature.edit.ContentEditViewModel
import com.n3sensei.app.feature.edit.EditTarget
import com.n3sensei.app.feature.grammar.GrammarDetailScreen
import com.n3sensei.app.feature.grammar.GrammarDetailViewModel
import com.n3sensei.app.feature.grammar.GrammarListScreen
import com.n3sensei.app.feature.grammar.GrammarListViewModel
import com.n3sensei.app.feature.home.HomeScreen
import com.n3sensei.app.feature.home.ProverbViewModel
import com.n3sensei.app.feature.kanji.KanjiDetailScreen
import com.n3sensei.app.feature.kanji.KanjiDetailViewModel
import com.n3sensei.app.feature.kanji.KanjiListScreen
import com.n3sensei.app.feature.kanji.KanjiListViewModel
import com.n3sensei.app.feature.learn.LearnHubScreen
import com.n3sensei.app.feature.lessons.LessonDetailScreen
import com.n3sensei.app.feature.lessons.LessonDetailViewModel
import com.n3sensei.app.feature.lessons.LessonListScreen
import com.n3sensei.app.feature.lessons.LessonListViewModel
import com.n3sensei.app.feature.practice.PracticeResultScreen
import com.n3sensei.app.feature.practice.PracticeScreen
import com.n3sensei.app.feature.practice.PracticeViewModel
import com.n3sensei.app.feature.review.ReviewScreen
import com.n3sensei.app.feature.review.ReviewViewModel
import com.n3sensei.app.feature.reviewsession.ReviewSessionScreen
import com.n3sensei.app.feature.reviewsession.ReviewSessionViewModel
import com.n3sensei.app.feature.settings.BackupViewModel
import com.n3sensei.app.feature.settings.KanjiReviewLessonsScreen
import com.n3sensei.app.feature.settings.KanjiReviewLessonsViewModel
import com.n3sensei.app.feature.settings.ReminderLessonsScreen
import com.n3sensei.app.feature.settings.ReminderLessonsViewModel
import com.n3sensei.app.feature.settings.ReminderSettingsScreen
import com.n3sensei.app.feature.settings.ReminderSettingsViewModel
import com.n3sensei.app.feature.settings.ReviewSettingsScreen
import com.n3sensei.app.feature.settings.ReviewSettingsViewModel
import com.n3sensei.app.feature.settings.SettingsScreen
import com.n3sensei.app.feature.settings.SettingsViewModel
import com.n3sensei.app.feature.settings.WidgetSettingsScreen
import com.n3sensei.app.feature.settings.WidgetSettingsViewModel
import com.n3sensei.app.feature.stats.StatsScreen
import com.n3sensei.app.feature.stats.StatsViewModel
import com.n3sensei.app.feature.vocabulary.VocabularyDetailScreen
import com.n3sensei.app.feature.vocabulary.VocabularyDetailViewModel
import com.n3sensei.app.feature.vocabulary.VocabularyGroupScreen
import com.n3sensei.app.feature.vocabulary.VocabularyGroupViewModel
import com.n3sensei.app.feature.vocabulary.VocabularyGroupsScreen
import com.n3sensei.app.feature.vocabulary.VocabularyGroupsViewModel
import com.n3sensei.app.feature.vocabulary.VocabularyListScreen
import com.n3sensei.app.feature.vocabulary.VocabularyListViewModel
import kotlinx.coroutines.flow.first

/**
 * The whole navigation graph. ViewModels are created here from the app container and passed
 * to feature screens together with navigation callbacks; features never see the NavController
 * or the container.
 */
@Composable
fun N3SenseiNavHost(
    navController: NavHostController,
    modifier: Modifier = Modifier,
) {
    // Short fade with a small rise instead of the default 700 ms crossfade, which made every
    // tap feel slow. Only the fade is kept when the system asks for reduced motion.
    val reduceMotion = LocalReduceMotion.current
    val rise = if (reduceMotion) 0 else with(LocalDensity.current) { 24.dp.roundToPx() }
    // Contrast Lab moves sideways (Home → Library → Compare → Practice → Summary), back goes the other way.
    val slide = if (reduceMotion) 0 else with(LocalDensity.current) { 56.dp.roundToPx() }
    val contrastEnter: AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition = {
        fadeIn(tween(CONTRAST_IN, easing = N3Motion.EnterEasing)) + slideInHorizontally(tween(CONTRAST_IN, easing = N3Motion.EnterEasing)) { slide }
    }
    val contrastExit: AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition = {
        fadeOut(tween(CONTRAST_OUT)) + slideOutHorizontally(tween(CONTRAST_OUT)) { -slide / 2 }
    }
    val contrastPopEnter: AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition = {
        fadeIn(tween(CONTRAST_IN, easing = N3Motion.EnterEasing)) + slideInHorizontally(tween(CONTRAST_IN, easing = N3Motion.EnterEasing)) { -slide / 2 }
    }
    val contrastPopExit: AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition = {
        fadeOut(tween(CONTRAST_OUT)) + slideOutHorizontally(tween(CONTRAST_OUT)) { slide }
    }
    NavHost(
        navController = navController,
        startDestination = TopLevelDestination.START.route,
        modifier = modifier,
        enterTransition = {
            fadeIn(tween(N3Motion.MEDIUM, easing = N3Motion.EnterEasing)) +
                slideInVertically(tween(N3Motion.MEDIUM, easing = N3Motion.EnterEasing)) { rise }
        },
        exitTransition = { fadeOut(tween(N3Motion.SHORT)) },
        popEnterTransition = { fadeIn(tween(N3Motion.MEDIUM, easing = N3Motion.EnterEasing)) },
        popExitTransition = {
            fadeOut(tween(N3Motion.SHORT)) + slideOutVertically(tween(N3Motion.SHORT)) { rise }
        },
    ) {
        composable<HomeRoute> {
            HomeScreen(
                viewModel = appViewModel { DashboardViewModel(analyticsRepository, reviewSessionRepository, userPreferencesRepository, clock, progressRepository) },
                proverbViewModel = appViewModel { ProverbViewModel(proverbRepository, clock) },
                studyLevelViewModel = appViewModel { StudyLevelViewModel(userPreferencesRepository, contentRepository) },
                onOpenReview = { navController.navigateToTopLevel(TopLevelDestination.REVIEW) },
                onStartSession = { navController.navigate(ReviewSessionRoute()) },
                onOpenLessons = { navController.navigateToLessons() },
                onOpenItem = { navController.navigateToItem(it) },
            )
        }
        navigation<LearnGraphRoute>(startDestination = LearnHubRoute) {
            composable<LearnHubRoute> {
                LearnHubScreen(
                    onOpenLessons = { navController.navigate(LessonListRoute) },
                    onOpenVocabulary = { navController.navigate(VocabularyGroupsRoute) },
                    onOpenKanji = { navController.navigate(KanjiRoute()) },
                    onOpenGrammar = { navController.navigate(GrammarRoute()) },
                    onOpenMyWords = { navController.navigate(MyWordsRoute) },
                    onOpenContrast = { navController.navigate(ContrastHomeRoute) },
                    onOpenListening = { navController.navigate(ListeningHomeRoute) },
                    studyLevelViewModel = appViewModel { StudyLevelViewModel(userPreferencesRepository, contentRepository) },
                )
            }
            composable<ListeningHomeRoute> { homeEntry ->
                // "Về tổng quan" from a session summary asks for the Overview tab.
                val requestedTab by homeEntry.savedStateHandle.getStateFlow<String?>(LISTENING_HOME_TAB_REQUEST, null).collectAsStateWithLifecycle()
                ListeningHomeScreen(
                    requestedTab = ListeningHomeTab.entries.firstOrNull { it.name == requestedTab },
                    onTabRequestHandled = { homeEntry.savedStateHandle[LISTENING_HOME_TAB_REQUEST] = null },
                    viewModel = appViewModel {
                        val tracker = ListeningSkillTracker(listeningContentRepository, listeningProgressRepository)
                        val planner = ListeningPlanService(
                            listeningContentRepository, listeningProgressRepository, tracker,
                            ListeningDiagnosisService(listeningContentRepository, listeningProgressRepository, listeningSelfReportRepository),
                            PreferencesPlanSettingsStore(userPreferencesRepository),
                        )
                        ListeningHomeViewModel(listeningContentRepository, listeningProgressRepository, listeningFixtureLoader, listeningArchiveInstaller, tracker, planner)
                    },
                    onOpenType = { navController.navigate(ListeningLessonsRoute(it.name)) },
                    onResumeSession = { navController.navigate(ListeningSessionRoute(resume = true)) },
                    onOpenChunk = { navController.navigate(ChunkListeningRoute) },
                    onOpenDictation = { navController.navigate(DictationListRoute) },
                    onOpenQuick = { navController.navigate(QuickResponseRoute) },
                    onOpenDiagnosis = { navController.navigate(ListeningDiagnosisRoute) },
                    onOpenPlanItem = { navController.openPractice(it.item) },
                    onOpenProfile = { navController.navigate(ListeningSkillProfileRoute) },
                    libraryViewModel = appSavedStateViewModel { saved -> ListeningLibraryViewModel(listeningContentRepository, listeningProgressRepository, saved) },
                    onStartLesson = { lesson, conditions ->
                        if (homeEntry.isResumed()) {
                            navController.navigate(ListeningSessionRoute(type = lesson.questionType.name, lessonId = lesson.id, conditions = conditions.name))
                        }
                    },
                    progressViewModel = appViewModel { ListeningProgressViewModel(listeningProgressRepository) },
                    onOpenHistory = { if (homeEntry.isResumed()) navController.navigate(ListeningHistoryRoute) },
                )
            }
            composable<ListeningHistoryRoute> {
                ListeningHistoryScreen(
                    viewModel = appViewModel { ListeningHistoryViewModel(listeningContentRepository, listeningProgressRepository) },
                    onOpenSession = { navController.navigate(ListeningSessionSummaryRoute(it)) },
                    onOpenAnswer = { navController.navigate(ListeningAnswerReviewRoute(it)) },
                )
            }
            composable<ListeningSkillProfileRoute> {
                ListeningSkillProfileScreen(
                    viewModel = appViewModel {
                        val tracker = ListeningSkillTracker(listeningContentRepository, listeningProgressRepository)
                        val planner = ListeningPlanService(
                            listeningContentRepository, listeningProgressRepository, tracker,
                            ListeningDiagnosisService(listeningContentRepository, listeningProgressRepository, listeningSelfReportRepository),
                            PreferencesPlanSettingsStore(userPreferencesRepository),
                        )
                        ListeningSkillProfileViewModel(tracker::profile, planner::gapReport.let { f -> suspend { f(30) } })
                    },
                )
            }
            composable<ListeningDiagnosisRoute> {
                ListeningDiagnosisScreen(
                    viewModel = appViewModel {
                        val service = ListeningDiagnosisService(listeningContentRepository, listeningProgressRepository, listeningSelfReportRepository)
                        ListeningDiagnosisViewModel(service::report, listeningContentRepository)
                    },
                    onExercise = { e -> navController.openPractice(ListeningRecommender.practice(e)) },
                )
            }
            composable<QuickResponseRoute> {
                QuickResponseHomeScreen(
                    viewModel = appViewModel { QuickResponseHomeViewModel(listeningContentRepository, listeningProgressRepository) },
                    onStart = { setup -> navController.navigate(QuickResponseSessionRoute(setup.mode.name, setup.count, setup.function?.name)) },
                    onResume = { navController.navigate(QuickResponseSessionRoute(resume = true)) },
                )
            }
            composable<QuickResponseSessionRoute> { entry ->
                val route = entry.toRoute<QuickResponseSessionRoute>()
                QuickResponseScreen(
                    viewModel = appSavedStateViewModel { saved ->
                        val setup = QuickResponseSetup.fromOptions(
                            buildMap {
                                put(QuickResponseMode.OPTION_KEY, route.mode)
                                put("count", route.count.toString())
                                route.function?.let { put("function", it) }
                            },
                        )
                        QuickResponseViewModel(listeningContentRepository, listeningProgressRepository, listeningAudioPlayerFactory, clock, saved, setup, route.resume)
                    },
                    onNewSession = { navController.popBackStack() },
                    onBack = { navController.popBackStack(ListeningHomeRoute, inclusive = false) },
                )
            }
            composable<ChunkListeningRoute> {
                ChunkListeningListScreen(
                    viewModel = appViewModel { ChunkListeningListViewModel(listeningContentRepository, listeningProgressRepository) },
                    onOpen = { lessonId, drillId -> navController.navigate(ChunkDrillRoute(lessonId, drillId)) },
                )
            }
            composable<ChunkDrillRoute> { entry ->
                val route = entry.toRoute<ChunkDrillRoute>()
                ChunkDrillScreen(
                    viewModel = appSavedStateViewModel { saved ->
                        ChunkDrillViewModel(listeningContentRepository, listeningProgressRepository, listeningAudioPlayerFactory, clock, saved, route.lessonId, route.drillId)
                    },
                    onBack = { navController.popBackStack() },
                )
            }
            composable<DictationListRoute> {
                DictationListScreen(
                    viewModel = appViewModel { DictationListViewModel(listeningContentRepository, listeningProgressRepository) },
                    onOpen = { lessonId, itemId -> navController.navigate(DictationRoute(lessonId, itemId)) },
                )
            }
            composable<DictationRoute> { entry ->
                val route = entry.toRoute<DictationRoute>()
                DictationScreen(
                    viewModel = appSavedStateViewModel { saved ->
                        DictationViewModel(listeningContentRepository, listeningProgressRepository, listeningAudioPlayerFactory, clock, saved, route.lessonId, route.itemId)
                    },
                    onBack = { navController.popBackStack() },
                )
            }
            composable<ListeningLessonsRoute> { entry ->
                val typeName = entry.toRoute<ListeningLessonsRoute>().type
                ListeningLessonListScreen(
                    appSavedStateViewModel { saved -> ListeningLessonListViewModel(listeningContentRepository, ListeningQuestionType.entries.firstOrNull { it.name == typeName }, saved) },
                    onStart = { lessonId, setup, speed ->
                        // Once: a second tap while the session screen opens would plan a second session.
                        if (entry.isResumed()) {
                            navController.navigate(
                                ListeningSessionRoute(
                                    type = typeName, lessonId = lessonId, conditions = setup.conditions.name,
                                    difficulty = setup.difficulty.name, topic = setup.topic, count = setup.count,
                                    speed = speed.factor.takeIf { setup.conditions == SessionConditions.PRACTICE && speed != PlaybackSpeed.NORMAL },
                                ),
                            )
                        }
                    },
                )
            }
            composable<ListeningSessionRoute> { entry ->
                val route = entry.toRoute<ListeningSessionRoute>()
                ListeningSessionScreen(
                    viewModel = appSavedStateViewModel { saved ->
                        ListeningSessionViewModel(
                            listeningContentRepository, listeningProgressRepository, listeningAudioPlayerFactory, clock, saved,
                            type = ListeningQuestionType.entries.firstOrNull { it.name == route.type }.takeIf { route.lessonId == null },
                            lessonId = route.lessonId,
                            setup = SessionSetup(
                                difficulty = DifficultyBand.entries.firstOrNull { it.name == route.difficulty } ?: DifficultyBand.ALL,
                                topic = route.topic,
                                count = route.count?.takeIf { it > 0 },
                                conditions = SessionConditions.entries.firstOrNull { it.name == route.conditions } ?: SessionConditions.PRACTICE,
                            ),
                            resume = route.resume,
                            dictionary = contentRepository, userContent = userContentRepository, selfReports = listeningSelfReportRepository,
                            initialSpeed = route.speed?.let(PlaybackSpeed::of),
                        )
                    },
                    // Leaving keeps the session open (answers are stored); the Listening home offers to resume it.
                    onExit = { navController.popBackStack() },
                    onFinished = { id -> navController.navigate(ListeningSessionSummaryRoute(id)) { popUpTo<ListeningSessionRoute> { inclusive = true } } },
                    onOpenVocabulary = { navController.navigate(VocabularyDetailRoute(it)) },
                    onOpenGrammar = { navController.navigate(GrammarDetailRoute(it)) },
                )
            }
            composable<ListeningSessionSummaryRoute> { entry ->
                val id = entry.toRoute<ListeningSessionSummaryRoute>().sessionId
                ListeningSessionSummaryScreen(
                    viewModel = appViewModel { ListeningSessionSummaryViewModel(id, listeningContentRepository, listeningProgressRepository, listeningSelfReportRepository) },
                    onOpenAnswer = { navController.navigate(ListeningAnswerReviewRoute(it)) },
                    onDone = { navController.popBackStack() },
                    onOverview = { navController.toListeningOverview() },
                    onOpenPlanItem = { item ->
                        navController.openPractice(item.item)
                    },
                )
            }
            composable<ListeningAnswerReviewRoute> { entry ->
                val requestId = entry.toRoute<ListeningAnswerReviewRoute>().requestId
                ListeningAnswerReviewScreen(
                    viewModel = appViewModel {
                        ListeningAnswerReviewViewModel(
                            requestId, listeningContentRepository, listeningProgressRepository, listeningAudioPlayerFactory,
                            contentRepository, userContentRepository, listeningSelfReportRepository,
                        )
                    },
                    onBack = { navController.popBackStack() },
                    onOpenVocabulary = { navController.navigate(VocabularyDetailRoute(it)) },
                    onOpenGrammar = { navController.navigate(GrammarDetailRoute(it)) },
                    // The next answer replaces this one: Back still goes to the summary.
                    onOpenAnswer = { next -> navController.navigate(ListeningAnswerReviewRoute(next)) { popUpTo<ListeningAnswerReviewRoute> { inclusive = true } } },
                )
            }
            composable<ContrastHomeRoute>(enterTransition = contrastEnter, exitTransition = contrastExit, popEnterTransition = contrastPopEnter, popExitTransition = contrastPopExit) {
                ContrastPreviewFrame(appViewModel { ContrastPreviewViewModel(contrastContentRepository) }, showDetail = true) { m ->
                    ContrastHomeScreen(
                        viewModel = appViewModel { ContrastHomeViewModel(contrastContentRepository, contrastPracticeRepository, contrastProgressRepository, contrastAnalyticsRepository, clock) },
                        onOpenGroup = { navController.navigate(ContrastGroupRoute(it)) },
                        onOpenLibrary = { navController.navigate(ContrastLibraryRoute()) },
                        onStartPractice = { navController.navigate(ContrastPracticeRoute()) },
                        onResumePractice = { navController.navigate(ContrastPracticeRoute(resume = true)) },
                        onOpenErrors = { navController.navigate(ContrastErrorsRoute) },
                        onOpenReview = { navController.navigate(ContrastReviewRoute) },
                        onOpenProgress = { navController.navigate(ContrastProgressRoute) },
                        modifier = m,
                        onOpenCategory = { navController.navigate(ContrastLibraryRoute(it.name)) },
                    )
                }
            }
            composable<ContrastErrorsRoute>(enterTransition = contrastEnter, exitTransition = contrastExit, popEnterTransition = contrastPopEnter, popExitTransition = contrastPopExit) {
                val retired = retiredGroupLabel()
                ContrastPreviewFrame(appViewModel { ContrastPreviewViewModel(contrastContentRepository) }) { m ->
                    ContrastErrorsScreen(
                        viewModel = appSavedStateViewModel { saved -> ContrastErrorsViewModel(contrastContentRepository, contrastAnalyticsRepository, saved, retiredLabel = retired) },
                        onOpenGroup = { navController.navigate(ContrastGroupRoute(it)) },
                        modifier = m,
                    )
                }
            }
            composable<ContrastReviewRoute>(enterTransition = contrastEnter, exitTransition = contrastExit, popEnterTransition = contrastPopEnter, popExitTransition = contrastPopExit) {
                val retired = retiredGroupLabel()
                ContrastPreviewFrame(appViewModel { ContrastPreviewViewModel(contrastContentRepository) }) { m ->
                    ContrastReviewScreen(
                        viewModel = appViewModel {
                            ContrastReviewViewModel(contrastContentRepository, contrastPracticeRepository, contrastProgressRepository, contrastAnalyticsRepository, clock, retiredLabel = retired)
                        },
                        // The M6 practice with due groups only: no second exercise screen.
                        onStartReview = { navController.navigate(ContrastPracticeRoute(review = true)) },
                        onResume = { navController.navigate(ContrastPracticeRoute(resume = true)) },
                        onOpenGroup = { navController.navigate(ContrastGroupRoute(it)) },
                        modifier = m,
                    )
                }
            }
            composable<ContrastProgressRoute>(enterTransition = contrastEnter, exitTransition = contrastExit, popEnterTransition = contrastPopEnter, popExitTransition = contrastPopExit) {
                ContrastPreviewFrame(appViewModel { ContrastPreviewViewModel(contrastContentRepository) }) { m ->
                    ContrastProgressScreen(
                        viewModel = appViewModel {
                            ContrastProgressViewModel(contrastContentRepository, contrastPracticeRepository, contrastProgressRepository, contrastAnalyticsRepository, clock)
                        },
                        onOpenReview = { navController.navigate(ContrastReviewRoute) },
                        onOpenGroup = { navController.navigate(ContrastGroupRoute(it)) },
                        modifier = m,
                    )
                }
            }
            composable<ContrastLibraryRoute>(enterTransition = contrastEnter, exitTransition = contrastExit, popEnterTransition = contrastPopEnter, popExitTransition = contrastPopExit) {
                ContrastPreviewFrame(appViewModel { ContrastPreviewViewModel(contrastContentRepository) }) { m ->
                    ContrastLibraryScreen(
                        viewModel = appSavedStateViewModel { saved ->
                            ContrastLibraryViewModel(contrastContentRepository, contrastPracticeRepository, contrastProgressRepository, clock, saved)
                        },
                        onOpenGroup = { navController.navigate(ContrastGroupRoute(it)) },
                        modifier = m,
                    )
                }
            }
            composable<ContrastGroupRoute>(enterTransition = contrastEnter, exitTransition = contrastExit, popEnterTransition = contrastPopEnter, popExitTransition = contrastPopExit) { entry ->
                val groupId = entry.toRoute<ContrastGroupRoute>().groupId
                ContrastPreviewFrame(appViewModel { ContrastPreviewViewModel(contrastContentRepository) }) { m ->
                    ContrastGroupScreen(
                        viewModel = appViewModel {
                            ContrastLearningViewModel(groupId, contrastContentRepository, contrastSourceResolver, contrastPracticeRepository, contrastProgressRepository, clock)
                        },
                        links = SourceLinks(
                            openGrammar = { navController.navigate(GrammarDetailRoute(it)) },
                            openVocabulary = { navController.navigate(VocabularyDetailRoute(it)) },
                            openKanji = { navController.navigate(KanjiDetailRoute(it)) },
                        ),
                        onPractice = { navController.navigate(ContrastPracticeRoute(groupId = it)) },
                        modifier = m,
                    )
                }
            }
            composable<ContrastPracticeRoute>(enterTransition = contrastEnter, exitTransition = contrastExit, popEnterTransition = contrastPopEnter, popExitTransition = contrastPopExit) { entry ->
                val route = entry.toRoute<ContrastPracticeRoute>()
                ContrastPreviewFrame(appViewModel { ContrastPreviewViewModel(contrastContentRepository) }) { m ->
                    ContrastPracticeScreen(
                        viewModel = appSavedStateViewModel { saved ->
                            ContrastPracticeViewModel(contrastContentRepository, contrastPracticeRepository, contrastProgressRepository, clock, saved, route.groupId, route.resume, review = route.review)
                        },
                        // Leaving keeps the session (every answer is already stored); nothing is marked skipped.
                        onExit = { navController.popBackStack() },
                        onFinished = { sessionId ->
                            navController.navigate(ContrastSummaryRoute(sessionId)) { popUpTo<ContrastPracticeRoute> { inclusive = true } }
                        },
                        modifier = m,
                    )
                }
            }
            composable<ContrastSummaryRoute>(enterTransition = contrastEnter, exitTransition = contrastExit, popEnterTransition = contrastPopEnter, popExitTransition = contrastPopExit) { entry ->
                val sessionId = entry.toRoute<ContrastSummaryRoute>().sessionId
                ContrastPreviewFrame(appViewModel { ContrastPreviewViewModel(contrastContentRepository) }) { m ->
                    ContrastSessionSummaryScreen(
                        viewModel = appViewModel { ContrastSessionSummaryViewModel(sessionId, contrastContentRepository, contrastPracticeRepository, contrastProgressRepository, clock) },
                        onOpenHome = { navController.navigate(ContrastHomeRoute) { popUpTo<ContrastHomeRoute> { inclusive = true } } },
                        onOpenLibrary = { navController.navigate(ContrastLibraryRoute()) { popUpTo<ContrastHomeRoute>() } },
                        modifier = m,
                    )
                }
            }
            composable<LessonListRoute> {
                val viewModel = appViewModel { LessonListViewModel(contentRepository, StudyLevels.selected(userPreferencesRepository)) }
                LessonListScreen(
                    viewModel = viewModel,
                    onOpenLesson = { navController.navigate(LessonDetailRoute(it, viewModel.level.value.code)) },
                )
            }
            composable<LessonDetailRoute> { entry ->
                val route = entry.toRoute<LessonDetailRoute>()
                LessonDetailScreen(
                    viewModel = appViewModel { LessonDetailViewModel(route.number, contentRepository, route.level ?: JlptLevel.DEFAULT.code) },
                    onOpenVocabulary = { navController.navigate(VocabularyDetailRoute(it)) },
                    onOpenKanji = { navController.navigate(KanjiDetailRoute(it)) },
                    onOpenGrammar = { navController.navigate(GrammarDetailRoute(it)) },
                    onStartPractice = { navController.navigate(PracticeRoute(courseLesson = route.number, courseLevel = route.level)) },
                    contrastLinks = { lesson ->
                        val sources = remember(lesson) {
                            ContrastSourceIds(
                                grammar = lesson.grammar.map { it.item.id }.toSet(),
                                vocabulary = lesson.words.map { it.item.id }.toSet(),
                                kanji = lesson.kanji.map { it.item.id }.toSet(),
                            )
                        }
                        ContrastLinks(navController, sources, stringResource(R.string.contrast_links_lesson))
                    },
                )
            }
            composable<VocabularyRoute> { entry ->
                val route = entry.toRoute<VocabularyRoute>()
                val status = route.status.toLearningStatus()
                val listViewModel = appViewModel { VocabularyListViewModel(contentRepository, status, route.lessonId, studyLevel = StudyLevels.selected(userPreferencesRepository)) }
                VocabularyListScreen(
                    viewModel = listViewModel,
                    onOpenVocabulary = { navController.navigate(VocabularyDetailRoute(it)) },
                    onPracticeMarked = { navController.navigate(PracticeRoute(markedOnly = true, level = listViewModel.appliedLevel.value)) },
                    onAddWord = { navController.navigate(AddWordRoute) },
                )
            }
            composable<VocabularyGroupsRoute> {
                VocabularyGroupsScreen(
                    viewModel = appViewModel { VocabularyGroupsViewModel(contentRepository, StudyLevels.selected(userPreferencesRepository)) },
                    onOpenGroup = { navController.navigate(VocabularyGroupRoute(it)) },
                    onOpenAll = { navController.navigate(VocabularyRoute()) },
                )
            }
            composable<VocabularyGroupRoute> { entry ->
                val key = entry.toRoute<VocabularyGroupRoute>().key
                VocabularyGroupScreen(
                    viewModel = appViewModel { VocabularyGroupViewModel(key, contentRepository) },
                    onOpenVocabulary = { navController.navigate(VocabularyDetailRoute(it)) },
                    onPractice = { navController.navigate(PracticeRoute(vocabularyGroup = key)) },
                )
            }
            composable<MyWordsRoute> {
                VocabularyListScreen(
                    viewModel = appViewModel { VocabularyListViewModel(contentRepository, myWords = true) },
                    onOpenVocabulary = { navController.navigate(VocabularyDetailRoute(it)) },
                    // Marked words of this list only, not marked words of every pack.
                    onPracticeMarked = { navController.navigate(PracticeRoute(lessonId = UserWords.LESSON_ID, markedOnly = true)) },
                    onAddWord = { navController.navigate(AddWordRoute) },
                )
            }
            composable<VocabularyDetailRoute>(
                deepLinks = listOf(navDeepLink<VocabularyDetailRoute>(basePath = ReminderDeepLinks.VOCABULARY_BASE)),
            ) { entry ->
                val id = entry.toRoute<VocabularyDetailRoute>().vocabularyId
                VocabularyDetailScreen(
                    viewModel = appViewModel { VocabularyDetailViewModel(id, contentRepository, progressRepository, userPreferencesRepository, clock) },
                    onPracticeLesson = { navController.navigate(PracticeRoute(lessonId = it)) },
                    onEdit = { navController.navigate(VocabularyEditRoute(id)) },
                    onOpenKanji = { navController.navigate(KanjiDetailRoute(it)) },
                    contrastLinks = { ItemContrastLinks(navController, ContrastSourceIds(vocabulary = setOf(id))) },
                )
            }
            composable<VocabularyEditRoute> { entry ->
                val id = entry.toRoute<VocabularyEditRoute>().vocabularyId
                ContentEditScreen(
                    viewModel = appViewModel { ContentEditViewModel(EditTarget.Existing(ItemType.VOCABULARY, id), userContentRepository) },
                    onDone = { deleted ->
                        navController.popBackStack()
                        // The word no longer exists: leave its detail screen too.
                        if (deleted) navController.popBackStack()
                    },
                    onCancel = { navController.popBackStack() },
                    onOpenWord = { navController.navigate(VocabularyDetailRoute(it)) },
                )
            }
            composable<AddWordRoute> {
                ContentEditScreen(
                    viewModel = appViewModel { ContentEditViewModel(EditTarget.NewWord, userContentRepository) },
                    onDone = { navController.popBackStack() },
                    onCancel = { navController.popBackStack() },
                    onOpenWord = { navController.navigate(VocabularyDetailRoute(it)) },
                )
            }
            composable<KanjiRoute> { entry ->
                val status = entry.toRoute<KanjiRoute>().status.toLearningStatus()
                val listViewModel = appViewModel { KanjiListViewModel(contentRepository, status, StudyLevels.selected(userPreferencesRepository)) }
                KanjiListScreen(
                    viewModel = listViewModel,
                    onOpenKanji = { navController.navigate(KanjiDetailRoute(it)) },
                    onPracticeMarked = { navController.navigate(PracticeRoute(markedOnly = true, level = listViewModel.appliedLevel.value)) },
                )
            }
            composable<KanjiDetailRoute>(
                deepLinks = listOf(navDeepLink<KanjiDetailRoute>(basePath = ReminderDeepLinks.KANJI_BASE)),
            ) { entry ->
                val id = entry.toRoute<KanjiDetailRoute>().kanjiId
                KanjiDetailScreen(
                    viewModel = appViewModel { KanjiDetailViewModel(id, contentRepository, progressRepository, userPreferencesRepository, clock) },
                    onPracticeLesson = { navController.navigate(PracticeRoute(lessonId = it)) },
                    onEdit = { navController.navigate(KanjiEditRoute(id)) },
                    onOpenVocabulary = { navController.navigate(VocabularyDetailRoute(it)) },
                    contrastLinks = { ItemContrastLinks(navController, ContrastSourceIds(kanji = setOf(id))) },
                )
            }
            composable<KanjiEditRoute> { entry ->
                val id = entry.toRoute<KanjiEditRoute>().kanjiId
                ContentEditScreen(
                    viewModel = appViewModel { ContentEditViewModel(EditTarget.Existing(ItemType.KANJI, id), userContentRepository) },
                    onDone = { navController.popBackStack() },
                    onCancel = { navController.popBackStack() },
                    onOpenWord = { navController.navigate(VocabularyDetailRoute(it)) },
                )
            }
            composable<GrammarRoute> { entry ->
                val status = entry.toRoute<GrammarRoute>().status.toLearningStatus()
                val listViewModel = appViewModel { GrammarListViewModel(contentRepository, status, StudyLevels.selected(userPreferencesRepository)) }
                GrammarListScreen(
                    viewModel = listViewModel,
                    onOpenGrammar = { navController.navigate(GrammarDetailRoute(it)) },
                    onPracticeMarked = { navController.navigate(PracticeRoute(markedOnly = true, level = listViewModel.appliedLevel.value)) },
                )
            }
            composable<GrammarDetailRoute>(
                deepLinks = listOf(navDeepLink<GrammarDetailRoute>(basePath = ReminderDeepLinks.GRAMMAR_BASE)),
            ) { entry ->
                val id = entry.toRoute<GrammarDetailRoute>().grammarId
                GrammarDetailScreen(
                    viewModel = appViewModel { GrammarDetailViewModel(id, contentRepository, progressRepository, userPreferencesRepository, clock) },
                    onPracticeLesson = { navController.navigate(PracticeRoute(lessonId = it)) },
                    onEdit = { navController.navigate(GrammarEditRoute(id)) },
                    contrastLinks = { ItemContrastLinks(navController, ContrastSourceIds(grammar = setOf(id))) },
                )
            }
            composable<GrammarEditRoute> { entry ->
                val id = entry.toRoute<GrammarEditRoute>().grammarId
                ContentEditScreen(
                    viewModel = appViewModel { ContentEditViewModel(EditTarget.Existing(ItemType.GRAMMAR, id), userContentRepository) },
                    onDone = { navController.popBackStack() },
                    onCancel = { navController.popBackStack() },
                    onOpenWord = { navController.navigate(VocabularyDetailRoute(it)) },
                )
            }
            composable<PracticeRoute> { entry ->
                val route = entry.toRoute<PracticeRoute>()
                PracticeScreen(
                    viewModel = appViewModel {
                        PracticeViewModel(
                            route.lessonId, route.markedOnly, contentRepository, clock,
                            progressRepository, userPreferencesRepository, route.courseLesson, route.vocabularyGroup,
                            courseLevel = route.courseLevel ?: JlptLevel.DEFAULT.code,
                            level = route.level,
                        )
                    },
                    markedOnly = route.markedOnly,
                    onFinished = { result ->
                        // Replace the finished session so Back from the result returns to where it started.
                        navController.navigate(result.toRoute(route)) {
                            popUpTo<PracticeRoute> { inclusive = true }
                        }
                    },
                )
            }
            composable<PracticeResultRoute> { entry ->
                val route = entry.toRoute<PracticeResultRoute>()
                PracticeResultScreen(
                    result = PracticeResult(route.total, route.again, route.hard, route.good, route.easy, route.durationSeconds),
                    onPracticeAgain = {
                        navController.navigate(PracticeRoute(route.lessonId, route.markedOnly, route.courseLesson, route.vocabularyGroup, route.courseLevel, route.level)) {
                            popUpTo<PracticeResultRoute> { inclusive = true }
                        }
                    },
                    onBackToLesson = { navController.popBackStack() },
                    backLabelRes = if (route.markedOnly) R.string.common_navigate_up else R.string.practice_result_back,
                )
            }
        }
        composable<ReviewRoute> {
            val reviewViewModel = appViewModel { ReviewViewModel(progressRepository, userPreferencesRepository, clock, reviewSessionRepository) }
            ReviewScreen(
                viewModel = reviewViewModel,
                onContinueSession = { session ->
                    val scope = session.scopeKey?.let(::reviewScopeOf) ?: ReviewScope.ALL
                    navController.navigate(ReviewSessionRoute(scope.type?.name, scope.mode.name, sessionId = session.id, level = scope.level?.code))
                },
                onStartSession = { navController.navigate(ReviewSessionRoute(it)) },
                onOpenLessons = { navController.navigateToLessons() },
                onPracticeMarked = { navController.navigate(PracticeRoute(markedOnly = true, level = reviewViewModel.level.value.code)) },
            )
        }
        composable<ReviewSessionRoute> { entry ->
            val route = entry.toRoute<ReviewSessionRoute>()
            ReviewSessionScreen(
                viewModel = appViewModel {
                    ReviewSessionViewModel(
                        contentRepository, progressRepository, userPreferencesRepository,
                        SubmitReviewUseCase(progressRepository), reviewSessionRepository, clock,
                        scope = route.scope,
                        resumeSessionId = route.sessionId,
                    )
                },
                onFinished = { result ->
                    navController.navigate(
                        ReviewResultRoute(result.total, result.again, result.hard, result.good, result.easy, result.durationSeconds, route.type, route.mode),
                    ) { popUpTo<ReviewSessionRoute> { inclusive = true } }
                },
            )
        }
        composable<ReviewResultRoute> { entry ->
            val route = entry.toRoute<ReviewResultRoute>()
            PracticeResultScreen(
                result = PracticeResult(route.total, route.again, route.hard, route.good, route.easy, route.durationSeconds),
                onPracticeAgain = {
                    navController.navigate(ReviewSessionRoute(route.type, route.mode)) { popUpTo<ReviewResultRoute> { inclusive = true } }
                },
                onBackToLesson = { navController.popBackStack() },
                backLabelRes = R.string.review_result_back,
                againLabelRes = R.string.review_result_again,
                saved = true,
            )
        }
        composable<StatsRoute> {
            StatsScreen(
                viewModel = appViewModel { StatsViewModel(analyticsRepository, clock, StudyLevels.selected(userPreferencesRepository)) },
                dashboardViewModel = appViewModel { DashboardViewModel(analyticsRepository, reviewSessionRepository, userPreferencesRepository, clock, progressRepository) },
                onOpenReview = { navController.navigateToTopLevel(TopLevelDestination.REVIEW) },
                onOpenList = { type, status -> navController.navigateToItemList(type, status) },
                onOpenItem = { ref -> navController.navigateToItem(ref) },
            )
        }
        composable<SettingsRoute> {
            SettingsScreen(
                viewModel = appViewModel { SettingsViewModel(userPreferencesRepository, contentRepository, contentImportRepository) },
                backupViewModel = appViewModel { BackupViewModel(backupRepository, clock) },
                onOpenReviewSettings = { navController.navigate(ReviewSettingsRoute) },
                onOpenReminderSettings = { navController.navigate(ReminderSettingsRoute) },
                onOpenWidgetSettings = { navController.navigate(WidgetSettingsRoute) },
            )
        }
        composable<WidgetSettingsRoute> {
            WidgetSettingsScreen(viewModel = appViewModel { WidgetSettingsViewModel(userPreferencesRepository, contentRepository, widgetUpdater) })
        }
        composable<ReminderSettingsRoute> {
            ReminderSettingsScreen(
                viewModel = appViewModel {
                    ReminderSettingsViewModel(userPreferencesRepository, reminderScheduler, reminderNotifier, reminderRunner, contentRepository)
                },
                onChooseLessons = { navController.navigate(ReminderLessonsRoute(it.name)) },
            )
        }
        composable<ReminderLessonsRoute> { entry ->
            val type = ItemType.entries.firstOrNull { it.name == entry.toRoute<ReminderLessonsRoute>().type } ?: ItemType.VOCABULARY
            ReminderLessonsScreen(
                viewModel = appViewModel { ReminderLessonsViewModel(type, userPreferencesRepository, contentRepository) },
            )
        }
        composable<ReviewSettingsRoute> {
            ReviewSettingsScreen(
                viewModel = appViewModel { ReviewSettingsViewModel(userPreferencesRepository) },
                onChooseKanjiLessons = { navController.navigate(KanjiReviewLessonsRoute) },
            )
        }
        composable<KanjiReviewLessonsRoute> {
            KanjiReviewLessonsScreen(viewModel = appViewModel { KanjiReviewLessonsViewModel(userPreferencesRepository, contentRepository) })
        }
    }
}

/** Contrast Lab entry point of an item page (grammar / vocabulary / kanji). */
@Composable
private fun ItemContrastLinks(navController: NavHostController, sources: ContrastSourceIds) =
    ContrastLinks(navController, sources, stringResource(R.string.contrast_links_item))

@Composable
private fun ContrastLinks(navController: NavHostController, sources: ContrastSourceIds, title: String) {
    val viewModel = appViewModel { ContrastLinksViewModel(contrastContentRepository) }
    ContrastLinksSection(viewModel, sources, title, onOpenGroup = { navController.navigate(ContrastGroupRoute(it)) })
}

private const val CONTRAST_IN = 260
private const val CONTRAST_OUT = 180

private fun PracticeResult.toRoute(practice: PracticeRoute) =
    PracticeResultRoute(
        practice.lessonId, practice.markedOnly, total, again, hard, good, easy, durationSeconds, practice.courseLesson, practice.vocabularyGroup,
        practice.courseLevel, practice.level,
    )

private fun String?.toLearningStatus(): LearningStatus? = LearningStatus.entries.firstOrNull { it.name == this }

/** Opens a vocabulary / kanji / grammar list in the Learn tab, optionally filtered by status. */
private fun NavHostController.navigateToItemList(type: ItemType, status: LearningStatus?) {
    navigateToTopLevel(TopLevelDestination.LEARN)
    when (type) {
        ItemType.VOCABULARY -> navigate(VocabularyRoute(status?.name))
        ItemType.KANJI -> navigate(KanjiRoute(status?.name))
        ItemType.GRAMMAR -> navigate(GrammarRoute(status?.name))
    }
}

private fun NavHostController.navigateToItem(ref: ItemRef) {
    navigateToTopLevel(TopLevelDestination.LEARN)
    when (ref.type) {
        ItemType.VOCABULARY -> navigate(VocabularyDetailRoute(ref.id))
        ItemType.KANJI -> navigate(KanjiDetailRoute(ref.id))
        ItemType.GRAMMAR -> navigate(GrammarDetailRoute(ref.id))
    }
}

/** "Nhóm đã ngừng sử dụng (id)": the title of a group whose history remains after it left the pack. */
@androidx.compose.runtime.Composable
private fun retiredGroupLabel(): (String) -> String {
    val resources = androidx.compose.ui.platform.LocalContext.current.resources
    return { id -> resources.getString(com.n3sensei.app.R.string.contrast_group_retired_title, id) }
}

/** Opens one practice item (a recommended or diagnostic one) in its own screen. */
private const val LISTENING_HOME_TAB_REQUEST = "listening_home_tab_request"

/** Back to the Listening home on its Overview tab (it is under the summary), or opened fresh if it is not. */
private fun NavHostController.toListeningOverview() {
    val home = runCatching { getBackStackEntry<ListeningHomeRoute>() }.getOrNull()
    if (home != null) {
        home.savedStateHandle[LISTENING_HOME_TAB_REQUEST] = ListeningHomeTab.OVERVIEW.name
        popBackStack<ListeningHomeRoute>(inclusive = false)
    } else {
        navigate(ListeningHomeRoute) { popUpTo<ListeningSessionSummaryRoute> { inclusive = true } }
    }
}

private fun NavHostController.openPractice(item: PracticeItem) {
    when (item.kind) {
        PracticeKind.CHUNK_DRILL -> navigate(ChunkDrillRoute(item.lessonId!!, item.itemId!!))
        PracticeKind.DICTATION -> navigate(DictationRoute(item.lessonId!!, item.itemId!!))
        PracticeKind.LESSON -> navigate(ListeningSessionRoute(lessonId = item.lessonId, conditions = (if (item.exam) SessionConditions.EXAM else SessionConditions.PRACTICE).name))
        PracticeKind.QUICK_SESSION -> navigate(QuickResponseSessionRoute((item.quickMode ?: QuickResponseMode.STANDARD).name, item.count.coerceAtLeast(1)))
    }
}

/** The entry is the screen on top and not leaving: a second tap during a navigation is ignored. */
private fun NavBackStackEntry.isResumed(): Boolean = lifecycle.currentState == androidx.lifecycle.Lifecycle.State.RESUMED

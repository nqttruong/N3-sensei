package com.n3sensei.app.app.navigation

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
import com.n3sensei.app.domain.dashboard.ExamDashboardManager
import com.n3sensei.app.domain.dashboard.PlanTask
import com.n3sensei.app.domain.edit.UserWords
import com.n3sensei.app.domain.exam.AnswerManager
import com.n3sensei.app.domain.exam.ExamResultManager
import com.n3sensei.app.domain.exam.ExamSessionManager
import com.n3sensei.app.domain.exam.ExamSkill
import com.n3sensei.app.domain.exam.ExamSubmissionManager
import com.n3sensei.app.domain.mistakes.ErrorReviewSessionManager
import com.n3sensei.app.domain.mistakes.MistakeAnalysisManager
import com.n3sensei.app.domain.model.ItemRef
import com.n3sensei.app.domain.model.ItemType
import com.n3sensei.app.domain.model.LearningStatus
import com.n3sensei.app.domain.practice.PracticeResult
import com.n3sensei.app.domain.srs.SubmitReviewUseCase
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
import com.n3sensei.app.feature.exam.ErrorDetailScreen
import com.n3sensei.app.feature.exam.ErrorDetailViewModel
import com.n3sensei.app.feature.exam.ErrorNotebookScreen
import com.n3sensei.app.feature.exam.ErrorNotebookViewModel
import com.n3sensei.app.feature.exam.ErrorReviewSessionScreen
import com.n3sensei.app.feature.exam.ErrorReviewSessionViewModel
import com.n3sensei.app.feature.exam.ExamDashboardScreen
import com.n3sensei.app.feature.exam.ExamDashboardViewModel
import com.n3sensei.app.feature.exam.ExamIntroScreen
import com.n3sensei.app.feature.exam.ExamIntroViewModel
import com.n3sensei.app.feature.exam.ExamListScreen
import com.n3sensei.app.feature.exam.ExamListViewModel
import com.n3sensei.app.feature.exam.ExamResultScreen
import com.n3sensei.app.feature.exam.ExamResultViewModel
import com.n3sensei.app.feature.exam.ExamReviewScreen
import com.n3sensei.app.feature.exam.ExamReviewViewModel
import com.n3sensei.app.feature.exam.ExamSessionScreen
import com.n3sensei.app.feature.exam.ExamSessionViewModel
import com.n3sensei.app.feature.exam.MistakeActions
import com.n3sensei.app.feature.exam.MistakeAnalysisScreen
import com.n3sensei.app.feature.exam.MistakeAnalysisViewModel
import com.n3sensei.app.feature.exam.ReviewFilter
import com.n3sensei.app.feature.exam.SkillDetailScreen
import com.n3sensei.app.feature.exam.SkillDetailViewModel
import com.n3sensei.app.feature.exam.WeaknessScreen
import com.n3sensei.app.feature.exam.WeaknessViewModel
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
import com.n3sensei.app.feature.settings.AndroidSyncViewModel
import com.n3sensei.app.feature.settings.BackupViewModel
import com.n3sensei.app.feature.settings.JlptAiReviewViewModel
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
                    onOpenExams = { navController.navigate(ExamListRoute) },
                    onOpenErrors = { navController.navigate(ErrorNotebookRoute()) },
                    onOpenJlpt = { navController.navigate(ExamDashboardRoute) },
                    onOpenContrast = { navController.navigate(ContrastHomeRoute) },
                    studyLevelViewModel = appViewModel { StudyLevelViewModel(userPreferencesRepository, contentRepository, examRepository) },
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
            composable<ExamListRoute> {
                ExamListScreen(
                    viewModel = appViewModel { ExamListViewModel(examRepository, ExamSubmissionManager(examRepository, clock), StudyLevels.selected(userPreferencesRepository)) },
                    onOpenExam = { navController.navigate(ExamIntroRoute(it)) },
                )
            }
            composable<ExamIntroRoute> { entry ->
                val id = entry.toRoute<ExamIntroRoute>().examSetId
                ExamIntroScreen(
                    viewModel = appViewModel {
                        ExamIntroViewModel(id, examRepository, ExamSessionManager(examRepository, ExamSubmissionManager(examRepository, clock)), clock)
                    },
                    onStart = { navController.navigate(ExamSessionRoute(id)) },
                    onResume = { navController.navigate(ExamSessionRoute(id, attemptId = it)) },
                    onOpenResult = { navController.navigate(ExamResultRoute(it)) },
                )
            }
            composable<ExamSessionRoute> { entry ->
                val route = entry.toRoute<ExamSessionRoute>()
                ExamSessionScreen(
                    viewModel = appSavedStateViewModel { saved ->
                        val submission = ExamSubmissionManager(examRepository, clock)
                        ExamSessionViewModel(
                            route.examSetId, saved, ExamSessionManager(examRepository, submission), AnswerManager(examRepository, clock),
                            submission, clock, resumeAttemptId = route.attemptId, autoStart = route.attemptId == null,
                        )
                    },
                    onDone = { navController.popBackStack() },
                    onSubmitted = { attemptId ->
                        navController.navigate(ExamResultRoute(attemptId)) { popUpTo<ExamSessionRoute> { inclusive = true } }
                    },
                )
            }
            composable<ExamResultRoute> { entry ->
                val attemptId = entry.toRoute<ExamResultRoute>().attemptId
                ExamResultScreen(
                    viewModel = appViewModel { ExamResultViewModel(attemptId, ExamResultManager(examRepository)) },
                    onReview = { filter, position -> navController.navigate(ExamReviewRoute(attemptId, filter.name, position)) },
                    onOpenNotebook = { navController.navigate(ErrorNotebookRoute()) },
                    onNewExam = { navController.navigate(ExamListRoute) { popUpTo<ExamListRoute> { inclusive = true } } },
                    onRetake = { setId -> navController.navigate(ExamIntroRoute(setId)) { popUpTo<ExamIntroRoute> { inclusive = true } } },
                    onOpenAttempt = { navController.navigate(ExamResultRoute(it)) },
                    onAnalyze = { navController.navigate(MistakeAnalysisRoute(attemptId)) },
                )
            }
            composable<ExamReviewRoute> { entry ->
                val route = entry.toRoute<ExamReviewRoute>()
                val filter = ReviewFilter.entries.firstOrNull { it.name == route.filter } ?: ReviewFilter.ALL
                ExamReviewScreen(
                    viewModel = appViewModel { ExamReviewViewModel(route.attemptId, filter, ExamResultManager(examRepository), errorRepository) },
                    startPosition = route.position,
                    onOpenError = { navController.navigate(ErrorDetailRoute(it)) },
                )
            }
            composable<MistakeAnalysisRoute> { entry ->
                val attemptId = entry.toRoute<MistakeAnalysisRoute>().attemptId
                val viewModel = appViewModel {
                    MistakeAnalysisViewModel(attemptId, MistakeAnalysisManager(examRepository, contentRepository, progressRepository))
                }
                MistakeAnalysisScreen(viewModel, navController.mistakeActions { refs, then -> viewModel.practiceWords(refs, then) })
            }
            composable<ErrorNotebookRoute> {
                ErrorNotebookScreen(
                    viewModel = appSavedStateViewModel { saved -> ErrorNotebookViewModel(errorRepository, saved, clock, StudyLevels.selected(userPreferencesRepository)) },
                    onOpenError = { navController.navigate(ErrorDetailRoute(it)) },
                    onOpenWeakness = { navController.navigate(WeaknessRoute) },
                    onReviewDue = { navController.navigate(ErrorReviewRoute()) },
                )
            }
            composable<ErrorDetailRoute> { entry ->
                val errorId = entry.toRoute<ErrorDetailRoute>().errorId
                val viewModel = appViewModel {
                    ErrorDetailViewModel(errorId, errorRepository, MistakeAnalysisManager(examRepository, contentRepository, progressRepository))
                }
                ErrorDetailScreen(
                    viewModel = viewModel,
                    actions = navController.mistakeActions { refs, then -> viewModel.practiceWords(refs, then) },
                    onReviewNow = { navController.navigate(ErrorReviewRoute(errorId)) },
                )
            }
            composable<ErrorReviewRoute>(
                deepLinks = listOf(navDeepLink<ErrorReviewRoute>(basePath = ReminderDeepLinks.ERROR_REVIEW)),
            ) { entry ->
                val route = entry.toRoute<ErrorReviewRoute>()
                ErrorReviewSessionScreen(
                    viewModel = appViewModel {
                        ErrorReviewSessionViewModel(
                            route.errorId, ErrorReviewSessionManager(errorRepository, examRepository, clock),
                            ExamSkill.entries.firstOrNull { it.name == route.skill }, route.limit, route.level,
                        )
                    },
                    onDone = { navController.popBackStack() },
                )
            }
            composable<WeaknessRoute> {
                val viewModel = appViewModel { WeaknessViewModel(
                        MistakeAnalysisManager(examRepository, contentRepository, progressRepository, level = { userPreferencesRepository.preferences.first().studyLevel.code }),
                    )
                }
                WeaknessScreen(viewModel, navController.mistakeActions { refs, then -> viewModel.practiceWords(refs, then) })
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
            composable<ExamDashboardRoute> {
                val viewModel = appViewModel {
                    ExamDashboardViewModel(
                        ExamDashboardManager(examRepository, errorRepository, progressRepository, contentRepository, userPreferencesRepository, clock),
                    )
                }
                ExamDashboardScreen(
                    viewModel = viewModel,
                    onTask = { task ->
                        when (task) {
                            is PlanTask.ReviewErrors -> navController.navigate(ErrorReviewRoute(skill = task.skill?.name, limit = task.count))
                            is PlanTask.StudyWeakItems -> viewModel.practice(task.refs) { navController.navigate(PracticeRoute(markedOnly = true)) }
                            is PlanTask.TakeSectionExam -> navController.navigate(ExamIntroRoute(task.examSetId))
                            is PlanTask.ReviewFlashcards -> navController.navigate(ReviewSessionRoute())
                        }
                    },
                    onOpenSkill = { navController.navigate(SkillDetailRoute(it.name)) },
                )
            }
            composable<SkillDetailRoute> { entry ->
                val skill = ExamSkill.entries.firstOrNull { it.name == entry.toRoute<SkillDetailRoute>().skill } ?: ExamSkill.VOCABULARY
                SkillDetailScreen(
                    viewModel = appViewModel {
                        SkillDetailViewModel(
                            skill,
                            ExamDashboardManager(examRepository, errorRepository, progressRepository, contentRepository, userPreferencesRepository, clock),
                        )
                    },
                    onOpenItem = { navController.navigateToItem(it) },
                    onOpenErrors = { navController.navigate(ErrorNotebookRoute(it.name)) },
                )
            }
        }
        composable<ReviewRoute> {
            val reviewViewModel = appViewModel { ReviewViewModel(progressRepository, userPreferencesRepository, clock, errorRepository, reviewSessionRepository) }
            ReviewScreen(
                viewModel = reviewViewModel,
                onContinueSession = { session ->
                    val scope = session.scopeKey?.let(::reviewScopeOf) ?: ReviewScope.ALL
                    navController.navigate(ReviewSessionRoute(scope.type?.name, scope.mode.name, sessionId = session.id, level = scope.level?.code))
                },
                onStartErrorReview = { navController.navigate(ErrorReviewRoute(level = reviewViewModel.level.value.code)) },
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
                        // Web answers first, so a slot answered there is not asked again; offline → no wait.
                        refreshRemote = { kotlinx.coroutines.withTimeoutOrNull(SESSION_REFRESH_TIMEOUT_MILLIS) { syncRepository.refreshSessions() } },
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
                onOpenJlpt = { navController.navigateToExamDashboard() },
            )
        }
        composable<SettingsRoute> {
            SettingsScreen(
                viewModel = appViewModel { SettingsViewModel(userPreferencesRepository, contentRepository, contentImportRepository) },
                backupViewModel = appViewModel { BackupViewModel(backupRepository, clock) },
                syncViewModel = appViewModel { AndroidSyncViewModel(syncRepository) },
                jlptAiReviewViewModel = appViewModel { JlptAiReviewViewModel(syncRepository, StudyLevels.selected(userPreferencesRepository)) },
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

/** Where the mistake analysis links to: the existing detail, lesson and practice screens. */
private fun NavHostController.mistakeActions(mark: (List<ItemRef>, () -> Unit) -> Unit) = MistakeActions(
    onOpenItem = { ref ->
        when (ref.type) {
            ItemType.VOCABULARY -> navigate(VocabularyDetailRoute(ref.id))
            ItemType.KANJI -> navigate(KanjiDetailRoute(ref.id))
            ItemType.GRAMMAR -> navigate(GrammarDetailRoute(ref.id))
        }
    },
    onOpenLesson = { navigate(LessonDetailRoute(it)) },
    onPracticeWords = { refs -> mark(refs) { navigate(PracticeRoute(markedOnly = true)) } },
)

/** "Nhóm đã ngừng sử dụng (id)": the title of a group whose history remains after it left the pack. */
@androidx.compose.runtime.Composable
private fun retiredGroupLabel(): (String) -> String {
    val resources = androidx.compose.ui.platform.LocalContext.current.resources
    return { id -> resources.getString(com.n3sensei.app.R.string.contrast_group_retired_title, id) }
}

/** Longest wait for Web answers before a synced review session is shown. */
private const val SESSION_REFRESH_TIMEOUT_MILLIS = 4_000L

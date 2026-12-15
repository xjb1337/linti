package com.xjb.linti.ui

import com.xjb.linti.ui.theme.LocalLintiPalette
import com.xjb.linti.ui.theme.LocalLintiHeaderScroll
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NamedNavArgument
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.xjb.linti.ui.nav.LintiBottomBar
import com.xjb.linti.ui.nav.Routes
import com.xjb.linti.ui.components.UpdateDialog
import com.xjb.linti.ui.components.LocalAiExplanationSettings
import com.xjb.linti.ui.components.LocalAiFollowUpCoordinator
import com.xjb.linti.ui.screens.AboutSettingsScreen
import com.xjb.linti.ui.screens.AiQuestionScreen
import com.xjb.linti.ui.screens.AiServiceSettingsScreen
import com.xjb.linti.ui.screens.AnswerSheetScreen
import com.xjb.linti.ui.screens.AppearanceSettingsScreen
import com.xjb.linti.ui.screens.BankDetailBatchSection
import com.xjb.linti.ui.screens.ChapterScreen
import com.xjb.linti.ui.screens.DataSettingsScreen
import com.xjb.linti.ui.screens.OcrSettingsScreen
import com.xjb.linti.ui.screens.PastPapersScreen
import com.xjb.linti.ui.screens.PasteImportScreen
import com.xjb.linti.ui.screens.BankHomeScreen
import com.xjb.linti.ui.screens.BanksScreen
import com.xjb.linti.ui.screens.ExamHistoryDetailScreen
import com.xjb.linti.ui.screens.ExamHistoryScreen
import com.xjb.linti.ui.screens.ExamPaperReviewScreen
import com.xjb.linti.ui.screens.ExamSetupScreen
import com.xjb.linti.ui.screens.FavoritesScreen
import com.xjb.linti.ui.screens.FlashcardsScreen
import com.xjb.linti.ui.screens.HomeScreen
import com.xjb.linti.ui.screens.ImageOcrScreen
import com.xjb.linti.ui.screens.ImportReviewScreen
import com.xjb.linti.ui.screens.NotesScreen
import com.xjb.linti.ui.screens.PdfOcrScreen
import com.xjb.linti.ui.screens.PracticeHubScreen
import com.xjb.linti.ui.screens.QuestionEditScreen
import com.xjb.linti.ui.screens.QuizScreen
import com.xjb.linti.ui.screens.ReciteScreen
import com.xjb.linti.ui.screens.ResultScreen
import com.xjb.linti.ui.screens.SearchScreen
import com.xjb.linti.ui.screens.SettingsScreen
import com.xjb.linti.ui.screens.SplitImportScreen
import com.xjb.linti.ui.screens.StatsScreen
import com.xjb.linti.ui.screens.StudySettingsScreen
import com.xjb.linti.ui.screens.TopicPracticeSetupScreen
import com.xjb.linti.ui.screens.WrongBookScreen

@Composable
fun LintiRoot(viewModel: LintiViewModel) {
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    val message by viewModel.message.collectAsStateWithLifecycle()
    val pendingExamNavigation by viewModel.pendingExamNavigation.collectAsStateWithLifecycle()
    val activeBankId by viewModel.activeBankId.collectAsStateWithLifecycle()
    val eyeCarePaperMode by viewModel.eyeCarePaperMode.collectAsStateWithLifecycle()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val showBottomBar = currentRoute in Routes.topLevel
    val headerScroll = LocalLintiHeaderScroll.current
    LaunchedEffect(currentRoute, headerScroll) { headerScroll?.reset() }

    fun NavGraphBuilder.page(
        route: String,
        arguments: List<NamedNavArgument> = emptyList(),
        content: @Composable (NavBackStackEntry) -> Unit,
    ) {
        composable(route = route, arguments = arguments) { entry ->
            // NavHost can retain the outgoing destination for a frame even with no animation.
            Box(
                Modifier.fillMaxSize().drawWithContent {
                    if (transition.targetState == EnterExitState.Visible) drawContent()
                },
            ) {
                content(entry)
            }
        }
    }

    LaunchedEffect(Unit) {
        // 先消费再展示：相同文案可重复提示；展示期间的新消息排队展示而不被吞掉
        snapshotFlow { message }.collect { text ->
            if (text != null) {
                viewModel.consumeMessage()
                snackbarHostState.showSnackbar(text)
            }
        }
    }

    LaunchedEffect(pendingExamNavigation, currentRoute) {
        val token = pendingExamNavigation ?: return@LaunchedEffect
        if (navController.currentDestination?.route in setOf(Routes.Quiz, Routes.AnswerSheet) &&
            viewModel.consumeExamNavigation(token)
        ) {
            navController.navigate(Routes.Result) {
                popUpTo(Routes.Quiz) { inclusive = true }
                launchSingleTop = true
            }
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            if (showBottomBar) {
                LintiBottomBar(
                    currentRoute = currentRoute,
                    onNavigate = { navController.navigateTopLevel(it) },
                )
            }
        },
    ) { innerPadding ->
        CompositionLocalProvider(
            LocalAiExplanationSettings provides { navController.navigate(Routes.SettingsAi) { launchSingleTop = true } },
            LocalAiFollowUpCoordinator provides viewModel.aiFollowUpCoordinator,
        ) {
        NavHost(
            navController = navController,
            startDestination = Routes.Home,
            enterTransition = { EnterTransition.None },
            exitTransition = { ExitTransition.None },
            popEnterTransition = { EnterTransition.None },
            popExitTransition = { ExitTransition.None },
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            page(Routes.Home) {
                HomeScreen(
                    viewModel = viewModel,
                    onReview = { navController.navigate(Routes.Review) },
                    onSplitImport = { navController.navigate(Routes.SplitImport) },
                    onImageOcr = { navController.navigate(Routes.ImageOcr) },
                    onPdfOcr = { navController.navigate(Routes.PdfOcr) },
                    onOpenBank = { navController.navigate(Routes.bank(it)) },
                    onAiQuestions = { navController.navigate(Routes.AiQuestionsHome) },
                    onQuiz = { navController.navigate(Routes.Quiz) },
                    onSearch = { navController.navigate(Routes.search(null)) },
                    onExamSetup = { navController.navigate(Routes.examSetup(it)) },
                    onOpenBanks = { navController.navigateTopLevel(Routes.Banks) },
                    onWrongBook = { navController.navigate(Routes.wrongBook(null)) },
                    onOpenAiSettings = { navController.navigate(Routes.SettingsAi) { launchSingleTop = true } },
                    onFlashcards = { navController.navigate(Routes.flashcards(null)) },
                    onStats = { navController.navigate(Routes.SettingsStats) },
                    activeBankId = activeBankId,
                    onSelectActiveBank = viewModel::setActiveBankId,
                    onPasteImport = { navController.navigate(Routes.PasteImport) },
                    onChapters = { navController.navigate(Routes.chapters(it)) },
                    onTopicPractice = { navController.navigate(Routes.topicSetup(it)) },
                    onRecite = { navController.navigate(Routes.recite(it)) },
                    onFavorites = { navController.navigate(Routes.favorites(it)) },
                    onNotes = { navController.navigate(Routes.notes(it)) },
                    onPastPapers = { navController.navigate(Routes.pastPapers(it)) },
                    onExamHistory = { navController.navigate(Routes.ExamHistory) },
                )
            }
            page(Routes.Banks) {
                BanksScreen(
                    viewModel = viewModel,
                    onOpenBank = { navController.navigate(Routes.bank(it)) },
                    onQuiz = { navController.navigate(Routes.Quiz) },
                    onOpenImport = { navController.navigateTopLevel(Routes.Home) },
                    onReview = { navController.navigate(Routes.Review) },
                    onSplitImport = { navController.navigate(Routes.SplitImport) },
                    onImageOcr = { navController.navigate(Routes.ImageOcr) },
                    onPdfOcr = { navController.navigate(Routes.PdfOcr) },
                    onPasteImport = { navController.navigate(Routes.PasteImport) },
                    onAiQuestions = { navController.navigate(Routes.AiQuestionsHome) },
                    onOpenAiSettings = { navController.navigate(Routes.SettingsAi) { launchSingleTop = true } },
                    activeBankId = activeBankId,
                    onSelectActiveBank = viewModel::setActiveBankId,
                )
            }
            page(Routes.Practice) {
                PracticeHubScreen(
                    viewModel = viewModel,
                    onOpenBank = { navController.navigate(Routes.bank(it)) },
                    onOpenHome = { navController.navigateTopLevel(Routes.Home) },
                    onQuiz = { navController.navigate(Routes.Quiz) },
                    onExamSetup = { navController.navigate(Routes.examSetup(it)) },
                    onTopicPractice = { navController.navigate(Routes.topicSetup(null)) },
                    onExamHistory = { navController.navigate(Routes.ExamHistory) },
                    onWrongBook = { navController.navigate(Routes.wrongBook(null)) },
                    onFavorites = { navController.navigate(Routes.favorites(null)) },
                    onFlashcards = { navController.navigate(Routes.flashcards(null)) },
                    onRecite = { navController.navigate(Routes.recite(null)) },
                    onStats = { navController.navigate(Routes.SettingsStats) },
                )
            }
            page(Routes.Settings) {
                SettingsScreen(
                    viewModel = viewModel,
                    onNavigate = { navController.navigate(it) },
                )
            }
            page(Routes.SettingsStats) {
                StatsScreen(
                    viewModel = viewModel,
                    onBack = { navController.popBackStack() },
                    onQuiz = { navController.navigate(Routes.Quiz) },
                )
            }
            page(Routes.SettingsAppearance) {
                AppearanceSettingsScreen(
                    viewModel = viewModel,
                    onBack = { navController.popBackStack() },
                    eyeCarePaper = eyeCarePaperMode,
                    onEyeCarePaperChange = viewModel::setEyeCarePaperMode,
                )
            }
            page(Routes.SettingsStudy) {
                StudySettingsScreen(viewModel, onBack = { navController.popBackStack() })
            }
            page(Routes.SettingsAi) {
                AiServiceSettingsScreen(viewModel, onBack = { navController.popBackStack() })
            }
            page(Routes.SettingsOcr) {
                OcrSettingsScreen(viewModel, onBack = { navController.popBackStack() })
            }
            page(Routes.SettingsData) {
                DataSettingsScreen(viewModel, onBack = { navController.popBackStack() })
            }
            page(Routes.SettingsAbout) {
                AboutSettingsScreen(viewModel, onBack = { navController.popBackStack() })
            }
            page(Routes.Review) {
                ImportReviewScreen(
                    viewModel = viewModel,
                    onBack = { navController.popBackStack() },
                    onImported = { bankId ->
                        navController.navigate(Routes.bank(bankId)) {
                            popUpTo(Routes.Review) { inclusive = true }
                        }
                    },
                    loadExistingStems = viewModel::questionStemsForBank,
                    onBatchDeleteDrafts = viewModel::batchDeleteDrafts,
                    onBatchChangeDraftType = viewModel::batchChangeDraftType,
                )
            }
            page(Routes.PasteImport) {
                val settings by viewModel.settings.collectAsStateWithLifecycle()
                val importProgress by viewModel.importProgress.collectAsStateWithLifecycle()
                LaunchedEffect(viewModel) {
                    viewModel.importNavigation.collect { target ->
                        if (target == ImportNavigationTarget.REVIEW) {
                            navController.navigate(Routes.Review) {
                                popUpTo(Routes.PasteImport) { inclusive = true }
                                launchSingleTop = true
                            }
                        }
                    }
                }
                PasteImportScreen(
                    onBack = { navController.popBackStack() },
                    onStartPasteImport = viewModel::startPasteImport,
                    hasApiKey = settings.hasApiKey,
                    onOpenAiSettings = { navController.navigate(Routes.SettingsAi) { launchSingleTop = true } },
                    isImporting = importProgress.isImporting,
                )
            }
            page(Routes.SplitImport) {
                SplitImportScreen(
                    viewModel = viewModel,
                    onBack = { navController.popBackStack() },
                    onMatched = {
                        navController.navigate(Routes.Review) {
                            popUpTo(Routes.SplitImport) { inclusive = true }
                        }
                    },
                )
            }
            page(Routes.ImageOcr) {
                ImageOcrScreen(
                    viewModel = viewModel,
                    onBack = { navController.popBackStack() },
                    onRecognized = {
                        navController.navigate(Routes.Review) {
                            popUpTo(Routes.ImageOcr) { inclusive = true }
                        }
                    },
                    onOpenSettings = { navController.navigate(Routes.SettingsAi) { launchSingleTop = true } },
                )
            }
            page(Routes.PdfOcr) {
                PdfOcrScreen(
                    viewModel = viewModel,
                    onBack = { navController.popBackStack() },
                    onRecognized = {
                        navController.navigate(Routes.Review) {
                            popUpTo(Routes.PdfOcr) { inclusive = true }
                        }
                    },
                    onOpenSettings = { navController.navigate(Routes.SettingsAi) { launchSingleTop = true } },
                )
            }
            page(
                route = Routes.BankPattern,
                arguments = listOf(navArgument("bankId") { type = NavType.LongType }),
            ) { entry ->
                val bankId = entry.arguments?.getLong("bankId") ?: return@page
                val summariesFlow = remember(viewModel, bankId) { viewModel.observeBankQuestionSummaries(bankId) }
                val chaptersFlow = remember(viewModel, bankId) { viewModel.chaptersForBank(bankId) }
                val questionSummaries by summariesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
                val chapters by chaptersFlow.collectAsStateWithLifecycle(initialValue = emptyList())
                val bankScope = rememberCoroutineScope()
                BankHomeScreen(
                    viewModel = viewModel,
                    bankId = bankId,
                    onBack = { navController.popBackStack() },
                    onOpenHome = { navController.navigateTopLevel(Routes.Home) },
                    onQuiz = { navController.navigate(Routes.Quiz) },
                    onExamSetup = { navController.navigate(Routes.examSetup(bankId)) },
                    onTopicPractice = { navController.navigate(Routes.topicSetup(bankId)) },
                    onChapters = { navController.navigate(Routes.chapters(bankId)) },
                    onPastPapers = { navController.navigate(Routes.pastPapers(bankId)) },
                    onAiQuestions = { navController.navigate(Routes.aiQuestions(bankId)) },
                    onAddQuestion = { navController.navigate(Routes.questionAdd(bankId)) },
                    onWrongBook = { navController.navigate(Routes.wrongBook(bankId)) },
                    onFavorites = { navController.navigate(Routes.favorites(bankId)) },
                    onNotes = { navController.navigate(Routes.notes(bankId)) },
                    onSearch = { navController.navigate(Routes.search(bankId)) },
                    onFlashcards = { navController.navigate(Routes.flashcards(bankId)) },
                    onRecite = { navController.navigate(Routes.recite(bankId)) },
                    batchSectionSlot = {
                        BankDetailBatchSection(
                            questions = questionSummaries,
                            chapters = chapters,
                            onPracticeFiltered = { ids ->
                                bankScope.launch(Dispatchers.Main.immediate) {
                                    val result = viewModel.startFilteredBankQuiz(bankId, ids)
                                    if (result.started) {
                                        navController.navigate(Routes.Quiz)
                                    } else {
                                        viewModel.showMessage(result.message ?: "当前筛选没有可练题")
                                    }
                                }
                            },
                            onMoveToChapter = { ids, chapterId ->
                                viewModel.moveQuestionsToChapterBatch(ids, chapterId)
                            },
                            onDeleteQuestions = { ids ->
                                viewModel.deleteQuestionsBatch(ids)
                            },
                            onQuestionClick = { questionId ->
                                navController.navigate(Routes.questionEdit(questionId))
                            },
                        )
                    },
                )
            }
            page(route = Routes.QuestionAddPattern, arguments = listOf(navArgument("bankId") { type = NavType.LongType })) { entry ->
                val bankId = entry.arguments?.getLong("bankId") ?: return@page
                QuestionEditScreen(viewModel, 0, onBack = { navController.popBackStack() }, newBankId = bankId)
            }
            page(Routes.AiQuestionsHome) {
                AiQuestionScreen(viewModel, null, onBack = { navController.popBackStack() }, onSettings = { navController.navigate(Routes.SettingsAi) })
            }
            page(route = Routes.AiQuestionsPattern, arguments = listOf(navArgument("bankId") { type = NavType.LongType })) { entry ->
                val bankId = entry.arguments?.getLong("bankId") ?: return@page
                AiQuestionScreen(viewModel, bankId, onBack = { navController.popBackStack() }, onSettings = { navController.navigate(Routes.SettingsAi) })
            }
            page(route = Routes.PastPapersPattern, arguments = listOf(navArgument("bankId") { type = NavType.LongType })) { entry ->
                val bankId = entry.arguments?.getLong("bankId") ?: return@page
                PastPapersScreen(viewModel, bankId, onBack = { navController.popBackStack() }, onQuiz = { navController.navigate(Routes.Quiz) })
            }
            page(route = Routes.ChaptersPattern, arguments = listOf(navArgument("bankId") { type = NavType.LongType })) { entry ->
                val bankId = entry.arguments?.getLong("bankId") ?: return@page
                ChapterScreen(viewModel, bankId, onBack = { navController.popBackStack() })
            }
            page(
                route = Routes.WrongBookPattern,
                arguments = listOf(navArgument("bankId") { type = NavType.LongType }),
            ) { entry ->
                WrongBookScreen(
                    viewModel = viewModel,
                    initialBankId = entry.arguments?.getLong("bankId")?.takeIf { it > 0 },
                    onBack = { navController.popBackStack() },
                    onQuiz = { navController.navigate(Routes.Quiz) },
                )
            }
            page(
                route = Routes.ExamSetupPattern,
                arguments = listOf(navArgument("bankId") { type = NavType.LongType }),
            ) { entry ->
                val bankId = entry.arguments?.getLong("bankId") ?: return@page
                ExamSetupScreen(
                    viewModel = viewModel,
                    bankId = bankId,
                    onBack = { navController.popBackStack() },
                    onQuiz = { navController.navigate(Routes.Quiz) },
                )
            }
            page(
                route = Routes.TopicSetupPattern,
                arguments = listOf(navArgument("bankId") { type = NavType.LongType }),
            ) { entry ->
                val bankId = entry.arguments?.getLong("bankId") ?: -1L
                TopicPracticeSetupScreen(
                    viewModel = viewModel,
                    initialBankId = bankId.takeIf { it > 0 },
                    onBack = { navController.popBackStack() },
                    onQuiz = { navController.navigate(Routes.Quiz) },
                )
            }
            page(
                route = Routes.FavoritesPattern,
                arguments = listOf(navArgument("bankId") { type = NavType.LongType }),
            ) { entry ->
                FavoritesScreen(
                    viewModel = viewModel,
                    bankId = entry.arguments?.getLong("bankId")?.takeIf { it > 0 },
                    onBack = { navController.popBackStack() },
                    onQuiz = { navController.navigate(Routes.Quiz) },
                )
            }
            page(
                route = Routes.NotesPattern,
                arguments = listOf(navArgument("bankId") { type = NavType.LongType }),
            ) { entry ->
                NotesScreen(
                    viewModel = viewModel,
                    bankId = entry.arguments?.getLong("bankId")?.takeIf { it > 0 },
                    onBack = { navController.popBackStack() },
                    onQuiz = { navController.navigate(Routes.Quiz) },
                )
            }
            page(
                route = Routes.SearchPattern,
                arguments = listOf(navArgument("bankId") { type = NavType.LongType }),
            ) { entry ->
                SearchScreen(
                    viewModel = viewModel,
                    bankId = entry.arguments?.getLong("bankId")?.takeIf { it > 0 },
                    onBack = { navController.popBackStack() },
                    onQuiz = { navController.navigate(Routes.Quiz) },
                )
            }
            page(
                route = Routes.FlashcardsPattern,
                arguments = listOf(navArgument("bankId") { type = NavType.LongType }),
            ) { entry ->
                FlashcardsScreen(
                    viewModel = viewModel,
                    bankId = entry.arguments?.getLong("bankId")?.takeIf { it > 0 },
                    onBack = { navController.popBackStack() },
                )
            }
            page(
                route = Routes.RecitePattern,
                arguments = listOf(navArgument("bankId") { type = NavType.LongType }),
            ) { entry ->
                ReciteScreen(
                    viewModel = viewModel,
                    bankId = entry.arguments?.getLong("bankId")?.takeIf { it > 0 },
                    onBack = { navController.popBackStack() },
                )
            }
            page(Routes.Quiz) {
                QuizScreen(
                    viewModel = viewModel,
                    onBack = { navController.popBackStack() },
                    onAnswerSheet = { navController.navigate(Routes.AnswerSheet) },
                    onWrongBook = { bankId ->
                        navController.navigate(Routes.wrongBook(bankId)) {
                            popUpTo(Routes.Home)
                        }
                    },
                    onEditQuestion = { questionId ->
                        navController.navigate(Routes.questionEdit(questionId))
                    },
                    eyeCarePaper = eyeCarePaperMode,
                    onToggleEyeCarePaper = { viewModel.setEyeCarePaperMode(!eyeCarePaperMode) },
                    followUpCoordinator = viewModel.aiFollowUpCoordinator,
                )
            }
            page(Routes.AnswerSheet) {
                AnswerSheetScreen(
                    viewModel = viewModel,
                    onBack = { navController.popBackStack() },
                )
            }
            page(Routes.Result) {
                ResultScreen(
                    viewModel = viewModel,
                    onClose = {
                        viewModel.clearLastResult()
                        navController.popBackStack()
                    },
                    onOpenBank = { bankId ->
                        navController.navigate(Routes.bank(bankId)) {
                            popUpTo(Routes.Home)
                        }
                    },
                    onWrongBook = { bankId ->
                        navController.navigate(Routes.wrongBook(bankId)) {
                            popUpTo(Routes.Home)
                        }
                    },
                    onReviewPaper = { sessionId, wrongOnly ->
                        navController.navigate(Routes.examPaperReview(sessionId, wrongOnly))
                    },
                    onRetryExam = { bankId ->
                        navController.navigate(Routes.examSetup(bankId)) {
                            popUpTo(Routes.Home)
                        }
                    },
                )
            }
            page(Routes.ExamHistory) {
                ExamHistoryScreen(
                    viewModel = viewModel,
                    onBack = { navController.popBackStack() },
                    onOpenSession = { sessionId ->
                        navController.navigate(Routes.examHistoryDetail(sessionId))
                    },
                )
            }
            page(
                route = Routes.ExamHistoryDetailPattern,
                arguments = listOf(navArgument("sessionId") { type = NavType.LongType }),
            ) { entry ->
                ExamHistoryDetailScreen(
                    viewModel = viewModel,
                    sessionId = entry.arguments?.getLong("sessionId") ?: 0L,
                    onBack = { navController.popBackStack() },
                    onReviewPaper = { sessionId, wrongOnly ->
                        navController.navigate(Routes.examPaperReview(sessionId, wrongOnly))
                    },
                )
            }
            page(
                route = Routes.ExamPaperReviewPattern,
                arguments = listOf(
                    navArgument("sessionId") { type = NavType.LongType },
                    navArgument("filter") {
                        type = NavType.StringType
                        defaultValue = "all"
                    },
                ),
            ) { entry ->
                ExamPaperReviewScreen(
                    viewModel = viewModel,
                    sessionId = entry.arguments?.getLong("sessionId") ?: 0L,
                    initialWrongOnly = entry.arguments?.getString("filter") == "wrong",
                    onBack = { navController.popBackStack() },
                )
            }
            page(
                route = Routes.QuestionEditPattern,
                arguments = listOf(navArgument("questionId") { type = NavType.LongType }),
            ) { entry ->
                QuestionEditScreen(
                    viewModel = viewModel,
                    questionId = entry.arguments?.getLong("questionId") ?: 0L,
                    onBack = { navController.popBackStack() },
                )
            }
        }
        }
    }
    UpdateDialog(viewModel)
}

private fun NavHostController.navigateTopLevel(route: String) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) {
            saveState = true
        }
        launchSingleTop = true
        restoreState = true
    }
}

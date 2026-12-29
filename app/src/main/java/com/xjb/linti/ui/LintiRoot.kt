package com.xjb.linti.ui

import android.os.Build
import com.xjb.linti.ui.theme.LintiBorders
import com.xjb.linti.ui.theme.LintiMotion
import com.xjb.linti.ui.theme.LintiRadius
import com.xjb.linti.ui.theme.LintiSpacing
import com.xjb.linti.ui.theme.LocalLintiHeaderScroll
import com.xjb.linti.ui.theme.LocalLintiPalette
import com.xjb.linti.ui.theme.BackdropBlurController
import com.xjb.linti.ui.theme.LocalBackdropBlurController
import com.xjb.linti.ui.theme.LocalEdgeToEdgeTopPadding
import com.xjb.linti.ui.theme.LocalFloatingBottomBarPadding
import com.xjb.linti.ui.theme.LocalHazeState
import com.xjb.linti.ui.theme.LocalRootHazeActive
import com.xjb.linti.ui.theme.LocalUnconsumedTopInset
import com.xjb.linti.ui.theme.LintiWindowSize
import com.xjb.linti.ui.theme.lintiWindowSizeFor
import com.xjb.linti.ui.theme.isExpanded
import com.xjb.linti.ui.theme.rememberLintiWindowSize
import com.xjb.linti.ui.theme.isRobolectricEnvironment
import com.xjb.linti.domain.BottomBarStyle
import com.xjb.linti.domain.LiquidGlassLevel
import com.xjb.linti.domain.TabTransitionStyle
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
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
import com.xjb.linti.ui.nav.topLevelDestinations
import com.xjb.linti.ui.components.UpdateDialog
import com.xjb.linti.ui.components.LintiConfirmationSheet
import com.xjb.linti.ui.components.LocalAiExplanationSettings
import com.xjb.linti.ui.components.LocalAiFollowUpCoordinator
import com.xjb.linti.ui.screens.AboutSettingsScreen
import com.xjb.linti.ui.screens.AiQuestionScreen
import com.xjb.linti.ui.screens.AiServiceSettingsScreen
import com.xjb.linti.ui.screens.AppearanceSettingsScreen
import com.xjb.linti.ui.screens.BankDetailBatchDialogs
import com.xjb.linti.ui.screens.BankDetailBatchFloatingBar
import com.xjb.linti.ui.screens.BankDetailBatchState
import com.xjb.linti.ui.screens.bankDetailBatchItems
import com.xjb.linti.ui.screens.bankQuestionFilterCounts
import com.xjb.linti.ui.screens.filterBankQuestions
import com.xjb.linti.ui.screens.ChapterScreen
import com.xjb.linti.ui.screens.DataSettingsScreen
import com.xjb.linti.ui.screens.LanWebScreen
import com.xjb.linti.ui.screens.PastPapersScreen
import com.xjb.linti.ui.screens.PasteImportScreen
import com.xjb.linti.ui.screens.BankHomeScreen
import com.xjb.linti.ui.screens.BankImportSuccessCard
import com.xjb.linti.ui.screens.BanksScreen
import com.xjb.linti.ui.screens.ExamHistoryDetailScreen
import com.xjb.linti.ui.screens.ExamHistoryScreen
import com.xjb.linti.ui.screens.ExamPaperReviewScreen
import com.xjb.linti.ui.screens.ExamSetupScreen
import com.xjb.linti.ui.screens.FavoritesScreen
import com.xjb.linti.ui.screens.FlashcardsScreen
import com.xjb.linti.ui.screens.ForegroundImportProgressPill
import com.xjb.linti.ui.screens.HomeScreen
import com.xjb.linti.ui.screens.ImportReviewScreen
import com.xjb.linti.ui.screens.ImportTasksQueueSheet
import com.xjb.linti.ui.screens.NotesScreen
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
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze
import kotlinx.coroutines.delay

private data class ActiveUiToast(
    val event: UiToastEvent,
    val token: Long,
)

@Composable
fun LintiRoot(viewModel: LintiViewModel) {
    val navController = rememberNavController()
    val pendingExamNavigation by viewModel.pendingExamNavigation.collectAsStateWithLifecycle()
    val importTasks by viewModel.importTasks.collectAsStateWithLifecycle()
    val activeBankId by viewModel.activeBankId.collectAsStateWithLifecycle()
    val appearanceConfig by viewModel.appearanceConfig.collectAsStateWithLifecycle()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val showBottomBar = currentRoute in Routes.topLevel
    val headerScroll = LocalLintiHeaderScroll.current
    val latestRoute by rememberUpdatedState(currentRoute)
    LaunchedEffect(currentRoute, headerScroll) { headerScroll?.reset() }

    fun NavGraphBuilder.page(
        route: String,
        arguments: List<NamedNavArgument> = emptyList(),
        edgeToEdgeTop: Boolean = false,
        content: @Composable (NavBackStackEntry) -> Unit,
    ) {
        composable(route = route, arguments = arguments) { entry ->
            if (edgeToEdgeTop) {
                Box(Modifier.fillMaxSize()) {
                    content(entry)
                }
            } else {
                val topInset = LocalEdgeToEdgeTopPadding.current
                CompositionLocalProvider(
                    LocalEdgeToEdgeTopPadding provides 0.dp,
                    LocalUnconsumedTopInset provides 0.dp,
                ) {
                    Box(Modifier.fillMaxSize().padding(top = topInset)) {
                        content(entry)
                    }
                }
            }
        }
    }

    var activeToast by remember { mutableStateOf<ActiveUiToast?>(null) }
    var toastToken by remember { mutableStateOf(0L) }
    var showGlobalImportQueueSheet by remember { mutableStateOf(false) }
    LaunchedEffect(viewModel) {
        var lastShownText: String? = null
        var lastShownAtMs = 0L
        viewModel.messages.collect { event ->
            val now = System.currentTimeMillis()
            val actionable = event.actionLabel != null || event.onAction != null
            if (!actionable && event.message == lastShownText && now - lastShownAtMs < 1500L) {
                return@collect
            }
            lastShownText = event.message
            lastShownAtMs = now
            toastToken += 1L
            activeToast = ActiveUiToast(event = event, token = toastToken)
        }
    }
    val currentToast = activeToast
    LaunchedEffect(currentToast?.token) {
        val toast = currentToast ?: return@LaunchedEffect
        delay(toast.event.durationMs.coerceAtLeast(1200L))
        if (activeToast?.token == toast.token) activeToast = null
    }

    LaunchedEffect(pendingExamNavigation, currentRoute) {
        val token = pendingExamNavigation ?: return@LaunchedEffect
        if (navController.currentDestination?.route == Routes.Quiz &&
            viewModel.consumeExamNavigation(token)
        ) {
            navController.navigate(Routes.Result) {
                popUpTo(Routes.Quiz) { inclusive = true }
                launchSingleTop = true
            }
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.importNavigation.collect { target ->
            if (target == ImportNavigationTarget.REVIEW) {
                navController.navigate(Routes.Review) {
                    if (latestRoute == Routes.PasteImport) {
                        popUpTo(Routes.PasteImport) { inclusive = true }
                    }
                    launchSingleTop = true
                }
            }
        }
    }

    val palette = LocalLintiPalette.current
    val hazeState = remember { HazeState() }
    val backdropBlurController = remember { BackdropBlurController() }
    val overlayCount = backdropBlurController.activeOverlayCount
    val blurSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !isRobolectricEnvironment()
    val blurTarget = if (appearanceConfig.sheetBackdropBlur && overlayCount > 0 && blurSupported) 10.dp else 0.dp
    val animatedBlurDp by animateDpAsState(
        targetValue = blurTarget,
        animationSpec = tween(200, easing = LintiMotion.EaseOut),
        label = "sheet-backdrop-blur",
    )
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
    val windowSize = lintiWindowSizeFor(maxWidth)
    val useNavigationRail = windowSize != LintiWindowSize.Compact
    val showNavigationRail = showBottomBar && useNavigationRail
    val showBottomNav = showBottomBar && !useNavigationRail
    val floatingBottomBar = showBottomNav && appearanceConfig.bottomBarStyle == BottomBarStyle.FLOATING
    val floatingBottomBarPadding = if (floatingBottomBar) 88.dp else 0.dp
    val rootHazeEnabled = floatingBottomBar &&
        appearanceConfig.liquidGlassLevel != LiquidGlassLevel.NONE &&
        !isRobolectricEnvironment() &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val scaffoldWindowInsets = if (showNavigationRail) {
        WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.End)
    } else {
        WindowInsets.safeDrawing
    }
    val contentBlurModifier = if (blurSupported && animatedBlurDp > 0.dp) Modifier.blur(animatedBlurDp) else Modifier

    CompositionLocalProvider(
        LocalHazeState provides hazeState,
        LocalRootHazeActive provides rootHazeEnabled,
        LocalBackdropBlurController provides backdropBlurController,
        LocalFloatingBottomBarPadding provides floatingBottomBarPadding,
    ) {
    Box(modifier = Modifier.fillMaxSize().then(contentBlurModifier)) {
    Row(modifier = Modifier.fillMaxSize()) {
    if (showNavigationRail) {
        LintiNavigationRail(
            currentRoute = currentRoute,
            onNavigate = { navController.navigateTopLevel(it) },
            filledIcons = appearanceConfig.filledIcons,
        )
    }
    Scaffold(
        modifier = Modifier
            .weight(1f)
            .fillMaxHeight()
            .then(if (rootHazeEnabled) Modifier.haze(hazeState) else Modifier),
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        contentWindowInsets = scaffoldWindowInsets,
        bottomBar = {
            if (showBottomNav && appearanceConfig.bottomBarStyle == BottomBarStyle.FIXED) {
                LintiBottomBar(
                    currentRoute = currentRoute,
                    onNavigate = { navController.navigateTopLevel(it) },
                    style = BottomBarStyle.FIXED,
                    filledIcons = appearanceConfig.filledIcons,
                )
            }
        },
    ) { innerPadding ->
        val layoutDirection = LocalLayoutDirection.current
        val topInset = innerPadding.calculateTopPadding()
        val nonTopPadding = PaddingValues(
            start = innerPadding.calculateStartPadding(layoutDirection),
            top = 0.dp,
            end = innerPadding.calculateEndPadding(layoutDirection),
            bottom = innerPadding.calculateBottomPadding(),
        )
        CompositionLocalProvider(
            LocalHazeState provides null,
            LocalEdgeToEdgeTopPadding provides topInset,
            LocalUnconsumedTopInset provides topInset,
            LocalAiExplanationSettings provides { navController.navigate(Routes.SettingsAi) { launchSingleTop = true } },
            LocalAiFollowUpCoordinator provides viewModel.aiFollowUpCoordinator,
        ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(nonTopPadding)
                .consumeWindowInsets(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
        fun tabEnter(
            from: String?,
            to: String?,
            pop: Boolean,
        ): EnterTransition {
            val isTabSwitch = from in Routes.topLevel && to in Routes.topLevel
            return if (isTabSwitch) {
                when (appearanceConfig.tabTransitionStyle) {
                    TabTransitionStyle.FADE -> fadeIn(tween(180, easing = LintiMotion.EaseOut))
                    TabTransitionStyle.SLIDE -> {
                        val direction = tabIndex(to) - tabIndex(from)
                        slideInHorizontally(tween(LintiMotion.NavSlideMillis, easing = LintiMotion.EaseOut)) { width ->
                            if (direction > 0) width else if (direction < 0) -width else 0
                        } + fadeIn(tween(LintiMotion.NavFadeMillis, easing = LintiMotion.EaseOut))
                    }
                    TabTransitionStyle.NONE -> EnterTransition.None
                }
            } else {
                slideInHorizontally(tween(LintiMotion.NavSlideMillis, easing = LintiMotion.EaseOut)) {
                    if (pop) -it / 10 else it / 4
                } + fadeIn(tween(LintiMotion.TransitionMillis, easing = LintiMotion.EaseOut))
            }
        }
        fun tabExit(
            from: String?,
            to: String?,
            pop: Boolean,
        ): ExitTransition {
            val isTabSwitch = from in Routes.topLevel && to in Routes.topLevel
            return if (isTabSwitch) {
                when (appearanceConfig.tabTransitionStyle) {
                    TabTransitionStyle.FADE -> fadeOut(tween(140, easing = LintiMotion.EaseOut))
                    TabTransitionStyle.SLIDE -> {
                        val direction = tabIndex(to) - tabIndex(from)
                        slideOutHorizontally(tween(LintiMotion.NavSlideMillis, easing = LintiMotion.EaseOut)) { width ->
                            if (direction > 0) -width / 4 else if (direction < 0) width / 4 else 0
                        } + fadeOut(tween(LintiMotion.NavFadeMillis, easing = LintiMotion.EaseOut))
                    }
                    TabTransitionStyle.NONE -> ExitTransition.None
                }
            } else {
                slideOutHorizontally(tween(LintiMotion.NavSlideMillis, easing = LintiMotion.EaseOut)) {
                    if (pop) it / 3 else -it / 10
                } + fadeOut(tween(LintiMotion.NavFadeMillis, easing = LintiMotion.EaseOut))
            }
        }
        NavHost(
            navController = navController,
            startDestination = Routes.Home,
            enterTransition = { tabEnter(initialState.destination.route, targetState.destination.route, pop = false) },
            exitTransition = { tabExit(initialState.destination.route, targetState.destination.route, pop = false) },
            popEnterTransition = { tabEnter(initialState.destination.route, targetState.destination.route, pop = true) },
            popExitTransition = { tabExit(initialState.destination.route, targetState.destination.route, pop = true) },
            modifier = if (showNavigationRail) {
                Modifier
                    .widthIn(max = TabletContentMaxWidth)
                    .fillMaxWidth()
                    .fillMaxHeight()
                    .testTag("tablet-content-container")
            } else {
                Modifier.fillMaxSize()
            },
        ) {
            page(Routes.Home) {
                HomeScreen(
                    viewModel = viewModel,
                    onReview = { navController.navigate(Routes.Review) },
                    onOpenBank = { navController.navigate(Routes.bank(it)) },
                    onAiQuestions = { navController.navigate(Routes.AiQuestionsHome) },
                    onQuiz = { navController.navigate(Routes.Quiz) },
                    onSearch = { navController.navigate(Routes.search(null)) },
                    onExamSetup = { navController.navigate(Routes.examSetup(it)) },
                    onOpenBanks = { navController.navigateTopLevel(Routes.Banks) },
                    onWrongBook = { bankId -> navController.navigate(Routes.wrongBook(bankId)) },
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
                    onSplitImport = { navController.navigate(Routes.SplitImport) },
                )
            }
            page(Routes.Banks, edgeToEdgeTop = true) {
                BanksScreen(
                    viewModel = viewModel,
                    onOpenBank = { navController.navigate(Routes.bank(it)) },
                    onQuiz = { navController.navigate(Routes.Quiz) },
                    onReview = { navController.navigate(Routes.Review) },
                    onSplitImport = { navController.navigate(Routes.SplitImport) },
                    onPasteImport = { navController.navigate(Routes.PasteImport) },
                    onAiQuestions = { navController.navigate(Routes.AiQuestionsHome) },
                    onOpenAiSettings = { navController.navigate(Routes.SettingsAi) { launchSingleTop = true } },
                    activeBankId = activeBankId,
                    onSelectActiveBank = viewModel::setActiveBankId,
                )
            }
            page(Routes.Settings, edgeToEdgeTop = true) {
                SettingsScreen(
                    viewModel = viewModel,
                    onNavigate = { navController.navigate(it) },
                )
            }
            page(Routes.SettingsStats, edgeToEdgeTop = true) {
                StatsScreen(
                    viewModel = viewModel,
                    onBack = { navController.popBackStack() },
                    onQuiz = { navController.navigate(Routes.Quiz) },
                )
            }
            page(Routes.SettingsAppearance, edgeToEdgeTop = true) {
                AppearanceSettingsScreen(
                    viewModel = viewModel,
                    onBack = { navController.popBackStack() },
                )
            }
            page(Routes.SettingsStudy, edgeToEdgeTop = true) {
                StudySettingsScreen(viewModel, onBack = { navController.popBackStack() })
            }
            page(Routes.SettingsAi, edgeToEdgeTop = true) {
                AiServiceSettingsScreen(viewModel, onBack = { navController.popBackStack() })
            }
            page(Routes.SettingsData, edgeToEdgeTop = true) {
                DataSettingsScreen(viewModel, onBack = { navController.popBackStack() })
            }
            page(Routes.SettingsLanWeb, edgeToEdgeTop = true) {
                LanWebScreen(viewModel = viewModel, onBack = { navController.popBackStack() })
            }
            page(Routes.SettingsAbout, edgeToEdgeTop = true) {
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
                )
            }
            page(Routes.PasteImport) {
                val settings by viewModel.settings.collectAsStateWithLifecycle()
                val importTasks by viewModel.importTasks.collectAsStateWithLifecycle()
                PasteImportScreen(
                    onBack = { navController.popBackStack() },
                    onStartPasteImport = viewModel::startPasteImport,
                    hasApiKey = settings.hasApiKey,
                    onOpenAiSettings = { navController.navigate(Routes.SettingsAi) { launchSingleTop = true } },
                    isImporting = false,
                    importTasks = importTasks,
                    onBackgroundTask = viewModel::backgroundImportTask,
                    onCancelTask = viewModel::cancelImportTask,
                    onRetryTask = viewModel::retryImportTask,
                    onDismissTask = viewModel::dismissImportTask,
                    onCancelAllTasks = viewModel::cancelAllImports,
                    onClearFailed = viewModel::clearImportProgressError,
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
            page(
                route = Routes.BankPattern,
                arguments = listOf(navArgument("bankId") { type = NavType.LongType }),
                edgeToEdgeTop = true,
            ) { entry ->
                val bankId = entry.arguments?.getLong("bankId") ?: return@page
                val summariesFlow = remember(viewModel, bankId) { viewModel.observeBankQuestionSummaries(bankId) }
                val chaptersFlow = remember(viewModel, bankId) { viewModel.chaptersForBank(bankId) }
                val questionSummaries by summariesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
                val chapters by chaptersFlow.collectAsStateWithLifecycle(initialValue = emptyList())
                val allBanks by viewModel.banks.collectAsStateWithLifecycle()
                val masteredIds by viewModel.masteredQuestionIds.collectAsStateWithLifecycle()
                val pendingImportNotice by viewModel.importBatchNotice.collectAsStateWithLifecycle()
                val lastPractice by viewModel.lastPracticeSession.collectAsStateWithLifecycle()
                var importNotice by remember(bankId) { mutableStateOf<ImportBatchNotice?>(null) }
                var importBatchOnly by rememberSaveable(bankId) { mutableStateOf(false) }
                var pendingImportPractice by remember { mutableStateOf<ImportBatchNotice?>(null) }
                LaunchedEffect(pendingImportNotice?.id, bankId) {
                    val notice = pendingImportNotice
                    if (notice != null && notice.bankId == bankId) {
                        importNotice = notice
                        importBatchOnly = false
                        viewModel.consumeImportBatchNotice(notice.id)
                    }
                }
                fun startImportBatchPractice(notice: ImportBatchNotice) {
                    viewModel.launchTask {
                        val result = viewModel.startFilteredBankQuiz(bankId, notice.questionIds)
                        if (result.started) {
                            importNotice = null
                            importBatchOnly = false
                            navController.navigate(Routes.Quiz)
                        } else {
                            viewModel.showMessage(result.message ?: "本批题目无法开始练习")
                        }
                    }
                }
                val importNoticeValue = importNotice
                val visibleQuestionSummaries = if (importBatchOnly && importNoticeValue != null) {
                    val batchIds = importNoticeValue.questionIds.toSet()
                    questionSummaries.filter { it.id in batchIds }
                } else {
                    questionSummaries
                }
                val batchState = remember(bankId) { BankDetailBatchState() }
                val batchFiltered = remember(visibleQuestionSummaries, batchState.activeFilter, masteredIds) {
                    filterBankQuestions(visibleQuestionSummaries, batchState.activeFilter, masteredIds)
                }
                val batchCounts = remember(visibleQuestionSummaries, masteredIds) {
                    bankQuestionFilterCounts(visibleQuestionSummaries, masteredIds)
                }
                val bankWindowSize = rememberLintiWindowSize()
                var selectedQuestionId by rememberSaveable(bankId) { mutableStateOf<Long?>(null) }
                LaunchedEffect(batchFiltered) {
                    batchState.pruneVisible(batchFiltered.mapTo(HashSet()) { it.id })
                }
                LaunchedEffect(bankWindowSize, batchFiltered) {
                    if (bankWindowSize.isExpanded) {
                        if (selectedQuestionId == null || batchFiltered.none { it.id == selectedQuestionId }) {
                            selectedQuestionId = batchFiltered.firstOrNull()?.id
                        }
                    } else {
                        selectedQuestionId = null
                    }
                }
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
                    importSuccessSlot = if (importNoticeValue != null) {
                        {
                            BankImportSuccessCard(
                                notice = importNoticeValue,
                                onPractice = {
                                    if (lastPractice != null) {
                                        pendingImportPractice = importNoticeValue
                                    } else {
                                        startImportBatchPractice(importNoticeValue)
                                    }
                                },
                                onViewBatch = { importBatchOnly = true },
                                onDismiss = {
                                    importNotice = null
                                    importBatchOnly = false
                                },
                            )
                        }
                    } else {
                        null
                    },
                    batchSection = {
                        if (importBatchOnly && importNoticeValue != null) {
                            item(key = "bank-import-batch-only") {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "仅查看本批 ${importNoticeValue.questionIds.size} 题",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = LocalLintiPalette.current.primary,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(onClick = { importBatchOnly = false }) {
                                        Text("显示全部")
                                    }
                                }
                            }
                        }
                        bankDetailBatchItems(
                            questions = visibleQuestionSummaries,
                            filtered = batchFiltered,
                            counts = batchCounts,
                            state = batchState,
                            selectedQuestionId = if (bankWindowSize.isExpanded) selectedQuestionId else null,
                            onPracticeFiltered = { ids ->
                                viewModel.launchTask {
                                    val result = viewModel.startFilteredBankQuiz(bankId, ids)
                                    if (result.started) {
                                        navController.navigate(Routes.Quiz)
                                    } else {
                                        viewModel.showMessage(result.message ?: "当前筛选没有可练题")
                                    }
                                }
                            },
                            onQuestionClick = { questionId ->
                                if (bankWindowSize.isExpanded) {
                                    selectedQuestionId = questionId
                                } else {
                                    navController.navigate(Routes.questionEdit(questionId))
                                }
                            },
                            onMarkReviewed = { ids ->
                                viewModel.markQuestionsReviewedBatch(ids)
                            },
                        )
                    },
                    batchOverlay = if (batchState.batchMode) {
                        {
                            BankDetailBatchFloatingBar(
                                state = batchState,
                                filtered = batchFiltered,
                                onMarkReviewed = viewModel::markQuestionsReviewedBatch,
                                onRestoreMastered = viewModel::restoreMasteredQuestionsBatch,
                                onMoveToChapter = { batchState.showMoveSheet = true },
                                onMoveToBank = { batchState.showMoveBankSheet = true },
                                onDelete = { batchState.showDeleteConfirm = true },
                            )
                        }
                    } else {
                        null
                    },
                    selectedQuestionId = selectedQuestionId,
                    onOpenQuestion = { questionId ->
                        navController.navigate(Routes.questionEdit(questionId))
                    },
                    onPracticeQuestion = { questionId ->
                        viewModel.launchTask {
                            val result = viewModel.startSingleQuestionQuiz(questionId)
                            if (result.started) {
                                navController.navigate(Routes.Quiz)
                            } else {
                                viewModel.showMessage(result.message ?: "无法开始练习")
                            }
                        }
                    },
                    onMarkQuestionReviewed = { questionId ->
                        viewModel.markQuestionsReviewedBatch(setOf(questionId))
                    },
                )
                BankDetailBatchDialogs(
                    state = batchState,
                    chapters = chapters,
                    availableBanks = allBanks.map { it.id to it.name },
                    currentBankId = bankId,
                    onMoveToChapter = { ids, chapterId ->
                        viewModel.moveQuestionsToChapterBatch(ids, chapterId)
                    },
                    onDeleteQuestions = { ids ->
                        viewModel.deleteQuestionsBatch(ids)
                    },
                    onMoveToBank = { ids, targetBankId ->
                        viewModel.moveQuestionsToBankBatch(ids, targetBankId)
                    },
                )
                pendingImportPractice?.let { notice ->
                    LintiConfirmationSheet(
                        title = "开始本批练习？",
                        message = "将替换当前可恢复的「${lastPractice?.bankName.orEmpty()} · ${lastPractice?.mode?.label.orEmpty()}」练习入口；题库的顺序练习进度不受影响。",
                        confirmLabel = "开始本批",
                        dismissLabel = "保留原进度",
                        onConfirm = {
                            pendingImportPractice = null
                            startImportBatchPractice(notice)
                        },
                        onDismiss = { pendingImportPractice = null },
                    )
                }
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
            page(route = Routes.PastPapersPattern, arguments = listOf(navArgument("bankId") { type = NavType.LongType }), edgeToEdgeTop = true) { entry ->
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
                edgeToEdgeTop = true,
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
                    onQuiz = {
                        navController.navigate(Routes.Quiz) {
                            popUpTo(Routes.ExamSetupPattern) { inclusive = true }
                        }
                    },
                )
            }
            page(
                route = Routes.TopicSetupPattern,
                arguments = listOf(navArgument("bankId") { type = NavType.LongType }),
                edgeToEdgeTop = true,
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
                edgeToEdgeTop = true,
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
                edgeToEdgeTop = true,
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
                edgeToEdgeTop = true,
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
                edgeToEdgeTop = true,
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
                    onWrongBook = { bankId ->
                        navController.navigate(Routes.wrongBook(bankId)) {
                            popUpTo(Routes.Home)
                        }
                    },
                    onEditQuestion = { questionId ->
                        navController.navigate(Routes.questionEdit(questionId))
                    },
                    eyeCarePaper = appearanceConfig.eyeCarePaper,
                    onToggleEyeCarePaper = { viewModel.setEyeCarePaperMode(!appearanceConfig.eyeCarePaper) },
                    onStudySettings = { navController.navigate(Routes.SettingsStudy) },
                )
            }
            page(Routes.Result, edgeToEdgeTop = true) {
                ResultScreen(
                    viewModel = viewModel,
                    onPractice = { navController.navigate(Routes.Quiz) },
                    onClose = {
                        viewModel.clearLastResult()
                        navController.popBackStack()
                    },
                    onOpenBank = { bankId ->
                        navController.navigate(Routes.bank(bankId)) {
                            popUpTo(Routes.Home)
                        }
                    },
                    onReviewPaper = { sessionId, wrongOnly ->
                        navController.navigate(Routes.examPaperReview(sessionId, wrongOnly))
                    },
                    onReviewUnanswered = { sessionId ->
                        navController.navigate(
                            Routes.examPaperReview(sessionId, unansweredOnly = true),
                        )
                    },
                    onRetryExam = { bankId ->
                        navController.navigate(Routes.examSetup(bankId)) {
                            popUpTo(Routes.Home)
                        }
                    },
                )
            }
            page(Routes.ExamHistory, edgeToEdgeTop = true) {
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
                edgeToEdgeTop = true,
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
                val reviewFilter = entry.arguments?.getString("filter") ?: "all"
                ExamPaperReviewScreen(
                    viewModel = viewModel,
                    sessionId = entry.arguments?.getLong("sessionId") ?: 0L,
                    initialWrongOnly = reviewFilter == "wrong",
                    onBack = { navController.popBackStack() },
                    initialUnansweredOnly = reviewFilter == "unanswered",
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
    }
    }
    if (floatingBottomBar) {
        LintiBottomBar(
            currentRoute = currentRoute,
            onNavigate = { navController.navigateTopLevel(it) },
            style = BottomBarStyle.FLOATING,
            filledIcons = appearanceConfig.filledIcons,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
    val foregroundImportTask = importTasks.foregroundTask
    if (foregroundImportTask != null) {
        ForegroundImportProgressPill(
            task = foregroundImportTask,
            onOpenQueue = { showGlobalImportQueueSheet = true },
            onCancel = { viewModel.cancelImportTask(foregroundImportTask.taskId) },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(
                    start = 12.dp,
                    end = 12.dp,
                    bottom = 12.dp + if (showBottomNav) 76.dp else 0.dp,
                ),
        )
    }
    if (currentToast != null) {
        val toast = currentToast.event
        val toastTopPadding = if (currentRoute == Routes.Quiz) 60.dp else 8.dp
        LintiToastCapsule(
            event = toast,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(start = 16.dp, top = toastTopPadding, end = 16.dp, bottom = 8.dp)
                .testTag("global-toast"),
            onDismiss = { activeToast = null },
            onAction = {
                activeToast = null
                toast.onAction?.invoke()
            },
        )
    }
    }
    }
    }
    if (showGlobalImportQueueSheet) {
        ImportTasksQueueSheet(
            importTasks = importTasks,
            onCancelTask = viewModel::cancelImportTask,
            onRetryTask = viewModel::retryImportTask,
            onDismissTask = viewModel::dismissImportTask,
            onCancelAll = viewModel::cancelAllImports,
            onClearFailed = {
                importTasks.failedTasks.forEach { viewModel.dismissImportTask(it.taskId) }
            },
            onOpenAiSettings = {
                showGlobalImportQueueSheet = false
                navController.navigate(Routes.SettingsAi) { launchSingleTop = true }
            },
            onDismiss = { showGlobalImportQueueSheet = false },
        )
    }
    UpdateDialog(viewModel)
}

@Composable
private fun LintiToastCapsule(
    event: UiToastEvent,
    onDismiss: () -> Unit,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLintiPalette.current
    val isDark = palette.background.luminance() < 0.25f
    val dotColor = when (event.tone) {
        ToastTone.Neutral -> palette.textSecondary
        ToastTone.Success -> palette.success
        ToastTone.Warning -> palette.warning
        ToastTone.Error -> palette.error
    }
    val capsuleShape = RoundedCornerShape(LintiRadius.pill)
    val borderColor = if (isDark) palette.hairlineStrong else palette.line.copy(alpha = 0.95f)
    Surface(
        modifier = modifier.widthIn(max = 560.dp),
        shape = capsuleShape,
        color = palette.surface.copy(alpha = 0.98f),
        border = BorderStroke(LintiBorders.hairline, borderColor),
        tonalElevation = 0.dp,
        shadowElevation = if (isDark) 0.dp else 3.dp,
    ) {
        Row(
            modifier = Modifier
                .clip(capsuleShape)
                .clickable(onClickLabel = "关闭提示", onClick = onDismiss)
                .heightIn(min = 44.dp)
                .padding(
                    start = LintiSpacing.sm,
                    end = if (event.actionLabel != null) LintiSpacing.xxs else LintiSpacing.sm,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LintiSpacing.xs),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(RoundedCornerShape(LintiRadius.pill))
                    .background(dotColor),
            )
            Text(
                text = event.message,
                style = MaterialTheme.typography.labelMedium,
                color = palette.textPrimary,
                maxLines = 2,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (event.actionLabel != null) {
                TextButton(
                    onClick = onAction,
                    modifier = Modifier
                        .heightIn(min = 44.dp)
                        .testTag("global-toast-action"),
                ) {
                    Text(
                        text = event.actionLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.primary,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

internal val TabletContentMaxWidth = 960.dp

@Composable
internal fun LintiNavigationRail(
    currentRoute: String?,
    onNavigate: (String) -> Unit,
    filledIcons: Boolean,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLintiPalette.current
    val isDark = palette.background.luminance() < 0.25f
    Row(
        modifier = modifier
            .fillMaxHeight()
            .testTag("tablet-navigation-rail"),
    ) {
        NavigationRail(
            modifier = Modifier.fillMaxHeight(),
            containerColor = palette.surface,
            contentColor = palette.textPrimary,
            windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.Start),
        ) {
            Spacer(Modifier.weight(1f))
            topLevelDestinations.forEach { destination ->
                val isSelected = currentRoute == destination.route
                NavigationRailItem(
                    selected = isSelected,
                    onClick = { onNavigate(destination.route) },
                    icon = {
                        Icon(
                            imageVector = if (filledIcons || isSelected) {
                                destination.selectedIcon
                            } else {
                                destination.unselectedIcon
                            },
                            contentDescription = null,
                        )
                    },
                    label = {
                        Text(
                            text = destination.label,
                            maxLines = 1,
                        )
                    },
                    alwaysShowLabel = true,
                    colors = NavigationRailItemDefaults.colors(
                        selectedIconColor = palette.primary,
                        selectedTextColor = palette.primary,
                        indicatorColor = if (isDark) palette.primarySoft else palette.primaryPale,
                        unselectedIconColor = palette.textSecondary,
                        unselectedTextColor = palette.textSecondary,
                    ),
                    modifier = Modifier.testTag("rail-nav-${destination.route}"),
                )
            }
            Spacer(Modifier.weight(1f))
        }
        Box(
            modifier = Modifier
                .width(0.75.dp)
                .fillMaxHeight()
                .background((if (isDark) palette.hairlineStrong else palette.line).copy(alpha = 0.8f)),
        )
    }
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

private fun tabIndex(route: String?): Int = when (route) {
    Routes.Home -> 0
    Routes.Banks -> 1
    Routes.Settings -> 2
    else -> -1
}

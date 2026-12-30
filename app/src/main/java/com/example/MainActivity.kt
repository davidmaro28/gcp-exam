package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.compose.ui.platform.LocalContext
import com.example.data.remote.attemptSilentGoogleSignIn
import com.example.data.remote.authStateFlow
import com.example.model.PoolType
import com.example.ui.components.AccountSyncBottomSheet
import com.example.ui.screens.ActiveTestScreen
import com.example.ui.screens.ExamsHubScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.TestConfigScreen
import com.example.ui.screens.TestSummaryScreen
import com.example.ui.screens.TranslationRegistryScreen
import com.example.ui.theme.AceExamTheme
import com.example.ui.viewmodel.ExamsHubViewModel
import com.example.ui.viewmodel.HomeViewModel
import com.example.ui.viewmodel.TestSessionViewModel
import com.example.ui.viewmodel.TranslationRegistryViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.auth

private const val ROUTE_EXAMS = "exams"
private const val ROUTE_HOME = "home"
private const val ROUTE_CONFIG = "config"
private const val ROUTE_TEST = "test"
private const val ROUTE_SUMMARY = "summary"
private const val ROUTE_TRANSLATIONS = "translations"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AceExamTheme {
                AceExamApp()
            }
        }
    }
}

@Composable
fun AceExamApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }
    val navController = rememberNavController()

    val currentUser by Firebase.auth
        .authStateFlow()
        .collectAsStateWithLifecycle(initialValue = Firebase.auth.currentUser)

    val hubViewModel: ExamsHubViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) as AceApplication
                ExamsHubViewModel(app.repository)
            }
        }
    )

    val homeViewModel: HomeViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) as AceApplication
                HomeViewModel(app.repository)
            }
        }
    )

    val hubUiState by hubViewModel.uiState.collectAsStateWithLifecycle()
    val homeUiState by homeViewModel.uiState.collectAsStateWithLifecycle()
    val configError by homeViewModel.configError.collectAsStateWithLifecycle()
    var showSyncSheet by remember { mutableStateOf(false) }

    // Silent auto sign-in attempt on startup for returning synced users; stays offline seamlessly if none
    LaunchedEffect(Unit) {
        attemptSilentGoogleSignIn(
            context = context,
            credentialManager = credentialManager,
            scope = scope,
            onSignedIn = {
                homeViewModel.syncWithCloud()
            },
        )
    }

    // Automatically switch local profile and sync when user auth state changes
    LaunchedEffect(currentUser?.uid) {
        homeViewModel.onAuthUserChanged(currentUser?.uid)
    }

    if (!hubUiState.hasInitialized) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator()
        }
        return
    }

    val startDestination = remember {
        if (!hubUiState.selectedExamId.isNullOrBlank()) ROUTE_HOME else ROUTE_EXAMS
    }

    var lastObservedProfileId by remember { mutableStateOf(hubUiState.activeProfileId) }
    LaunchedEffect(hubUiState.activeProfileId) {
        if (hubUiState.activeProfileId != lastObservedProfileId) {
            lastObservedProfileId = hubUiState.activeProfileId
            navController.navigate(ROUTE_EXAMS) {
                popUpTo(navController.graph.id) { inclusive = true }
                launchSingleTop = true
            }
            if (!hubUiState.selectedExamId.isNullOrBlank()) {
                navController.navigate(ROUTE_HOME) {
                    launchSingleTop = true
                }
            }
        }
    }

    NavHost(
        navController = navController,
        startDestination = startDestination,
    ) {
        composable(ROUTE_EXAMS) {
            ExamsHubScreen(
                uiState = hubUiState,
                currentUser = currentUser,
                onSelectExam = { examId ->
                    hubViewModel.selectExam(examId) {
                        navController.navigate(ROUTE_HOME) {
                            launchSingleTop = true
                        }
                    }
                },
                onImportCommentsForExam = hubViewModel::importExamUpdates,
                onClearLocalCommentsForExam = hubViewModel::clearLocalCommentsForExam,
                onImportCustomExam = hubViewModel::importCustomExam,
                onDeleteCustomExam = hubViewModel::deleteCustomExam,
                onSubmitExamPullRequest = hubViewModel::submitExamPullRequest,
                onExportExamPrZip = hubViewModel::exportExamPrZip,
                onResetPrSubmissionState = hubViewModel::resetPrSubmissionState,
                onClearMessages = hubViewModel::clearMessages,
                onOpenSyncSheet = { showSyncSheet = true },
            )
        }

        composable(ROUTE_HOME) {
            HomeScreen(
                uiState = homeUiState,
                currentUser = currentUser,
                onOpenExamsHub = {
                    val poppedToExams = navController.popBackStack(ROUTE_EXAMS, inclusive = false)
                    if (!poppedToExams) {
                        navController.navigate(ROUTE_EXAMS) {
                            launchSingleTop = true
                        }
                    }
                },
                onResumeSession = { sessionId ->
                    navController.navigate("$ROUTE_TEST/$sessionId")
                },
                onOpenConfigurator = { presetPool, presetRandom ->
                    homeViewModel.clearConfigError()
                    val poolArg = (presetPool ?: PoolType.ALL).name
                    val randomArg = presetRandom ?: true
                    navController.navigate("$ROUTE_CONFIG?pool=$poolArg&random=$randomArg")
                },
                onOpenTranslationRegistry = {
                    navController.navigate(ROUTE_TRANSLATIONS)
                },
                onOpenSyncSheet = {
                    showSyncSheet = true
                },
                onImportComments = homeViewModel::importExamUpdatesForActiveExam,
                onResetPrSubmissionState = homeViewModel::resetPrSubmissionState,
                onClearLocalComments = homeViewModel::clearLocalCommentsForActiveExam,
                onClearCommentsStatus = homeViewModel::clearCommentsStatus,
            )
        }

        composable(
            route = "$ROUTE_CONFIG?pool={pool}&random={random}",
            arguments = listOf(
                navArgument("pool") {
                    type = NavType.StringType
                    defaultValue = PoolType.ALL.name
                },
                navArgument("random") {
                    type = NavType.BoolType
                    defaultValue = true
                },
            ),
        ) { backStackEntry ->
            val poolArg = backStackEntry.arguments?.getString("pool")
            val initialPool = PoolType.entries.firstOrNull { it.name == poolArg } ?: PoolType.ALL
            val initialRandom = backStackEntry.arguments?.getBoolean("random") ?: true
            val bank = homeUiState.bankSummary

            TestConfigScreen(
                examId = homeUiState.activeExam?.id ?: bank?.examId ?: "ace",
                eligibleQuestions = bank?.eligibleQuestions.orEmpty(),
                failedQuestionNumbers = homeUiState.failedQuestionNumbers,
                unansweredQuestionNumbers = homeUiState.unansweredQuestionNumbers,
                excludedCount = bank?.excludedQuestions?.size ?: 0,
                hasSpanishTranslation = bank?.hasSpanishTranslation ?: true,
                initialPool = initialPool,
                initialSelectionRandom = initialRandom,
                configError = configError,
                onBack = { navController.popBackStack() },
                onStartTest = { mode, poolType, selectionType, randomCount, shuffleAll, recentFirst, randomizeSelection, selectedTopics ->
                    homeViewModel.startNewTest(
                        mode = mode,
                        poolType = poolType,
                        selectionType = selectionType,
                        randomCount = randomCount,
                        shuffleAllQuestions = shuffleAll,
                        recentFirst = recentFirst,
                        randomizeSelection = randomizeSelection,
                        selectedTopics = selectedTopics,
                    ) { sessionId ->
                        navController.navigate("$ROUTE_TEST/$sessionId") {
                            popUpTo(ROUTE_HOME)
                        }
                    }
                },
            )
        }

        composable(
            route = "$ROUTE_TEST/{sessionId}",
            arguments = listOf(navArgument("sessionId") { type = NavType.StringType }),
        ) { backStackEntry ->
            val sessionId = backStackEntry.arguments?.getString("sessionId") ?: return@composable
            val testVm: TestSessionViewModel = viewModel(
                key = "test_$sessionId",
                factory = viewModelFactory {
                    initializer {
                        val app = checkNotNull(this[APPLICATION_KEY]) as AceApplication
                        TestSessionViewModel(app.repository, sessionId)
                    }
                },
            )
            val testState by testVm.uiState.collectAsStateWithLifecycle()
            val toast by testVm.toastMessage.collectAsStateWithLifecycle()

            ActiveTestScreen(
                uiState = testState,
                toastMessage = toast,
                onClearToast = testVm::clearToast,
                onExitToHome = {
                    navController.popBackStack(ROUTE_HOME, inclusive = false)
                },
                onToggleChoice = testVm::toggleOption,
                onSelectLanguage = testVm::setDisplayLanguage,
                onGoToIndex = testVm::goToIndex,
                onPrevQuestion = testVm::goPrevious,
                onNextQuestion = testVm::goNext,
                onDeferQuestion = testVm::deferCurrentQuestion,
                onUnmarkDeferred = testVm::unmarkDeferredQuestion,
                onCheckPracticeAnswer = testVm::checkPracticeAnswer,
                onFinishTest = {
                    testVm.completeSession {
                        navController.navigate("$ROUTE_SUMMARY/$sessionId") {
                            popUpTo("$ROUTE_TEST/$sessionId") { inclusive = true }
                        }
                    }
                },
                onMarkFailed = testVm::markQuestionAsFailed,
                onMarkCorrect = testVm::markQuestionAsCorrect,
                onSubmitTranslationReport = testVm::createTranslationReport,
            )
        }

        composable(
            route = "$ROUTE_SUMMARY/{sessionId}",
            arguments = listOf(navArgument("sessionId") { type = NavType.StringType }),
        ) { backStackEntry ->
            val sessionId = backStackEntry.arguments?.getString("sessionId") ?: return@composable
            val summaryVm: TestSessionViewModel = viewModel(
                key = "summary_$sessionId",
                factory = viewModelFactory {
                    initializer {
                        val app = checkNotNull(this[APPLICATION_KEY]) as AceApplication
                        TestSessionViewModel(app.repository, sessionId)
                    }
                },
            )
            val summaryState by summaryVm.uiState.collectAsStateWithLifecycle()
            val toast by summaryVm.toastMessage.collectAsStateWithLifecycle()

            TestSummaryScreen(
                uiState = summaryState,
                toastMessage = toast,
                onClearToast = summaryVm::clearToast,
                onSelectLanguage = summaryVm::setDisplayLanguage,
                onMarkFailed = summaryVm::markQuestionAsFailed,
                onMarkCorrect = summaryVm::markQuestionAsCorrect,
                onSubmitTranslationReport = summaryVm::createTranslationReport,
                onDoneToHome = {
                    navController.popBackStack(ROUTE_HOME, inclusive = false)
                },
            )
        }

        composable(ROUTE_TRANSLATIONS) {
            val registryVm: TranslationRegistryViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        val app = checkNotNull(this[APPLICATION_KEY]) as AceApplication
                        TranslationRegistryViewModel(app.repository)
                    }
                },
            )
            val reports by registryVm.reports.collectAsStateWithLifecycle()

            TranslationRegistryScreen(
                reports = reports,
                onBack = { navController.popBackStack() },
                onEditReport = registryVm::updateReportNote,
                onMarkReviewed = registryVm::markAsReviewed,
                onDeleteReport = registryVm::deleteReport,
                onRequestExportJson = registryVm::exportJson,
            )
        }
    }

    if (showSyncSheet) {
        AccountSyncBottomSheet(
            currentUser = currentUser,
            syncStatus = homeUiState.syncStatus,
            onSignInSuccess = { homeViewModel.syncWithCloud() },
            onSyncNow = { homeViewModel.syncWithCloud() },
            onSignedOut = {
                homeViewModel.onSignedOut()
                showSyncSheet = false
            },
            onDismiss = { showSyncSheet = false },
        )
    }
}

package ai.scriptum.ocr.ui.navigation

import ai.scriptum.ocr.ui.auth.LoginScreen
import ai.scriptum.ocr.ui.auth.RegisterScreen
import ai.scriptum.ocr.ui.auth.UpgradeAccountScreen
import ai.scriptum.ocr.ui.components.GuestBanner
import ai.scriptum.ocr.ui.components.GuestLockedScreen
import ai.scriptum.ocr.ui.billing.SubscriptionScreen
import ai.scriptum.ocr.ui.components.OfflineBanner
import ai.scriptum.ocr.ui.dashboard.DashboardScreen
import ai.scriptum.ocr.ui.document.DocumentDetailScreen
import ai.scriptum.ocr.ui.document.DocumentPreviewScreen
import ai.scriptum.ocr.ui.document.HandwritingScreen
import ai.scriptum.ocr.ui.document.TextEditorScreen
import ai.scriptum.ocr.ui.export.DownloadsScreen
import ai.scriptum.ocr.ui.exam.CreateExamScreen
import ai.scriptum.ocr.ui.exam.ExamDetailScreen
import ai.scriptum.ocr.ui.exam.ExamsScreen
import ai.scriptum.ocr.ui.exam.MarksVerificationScreen
import ai.scriptum.ocr.ui.exam.SheetReviewScreen
import ai.scriptum.ocr.ui.export.ExportPreviewScreen
import ai.scriptum.ocr.ui.export.ExportStudioScreen
import ai.scriptum.ocr.ui.history.HistoryScreen
import ai.scriptum.ocr.ui.importer.ImportScreen
import ai.scriptum.ocr.ui.library.BookDetailScreen
import ai.scriptum.ocr.ui.library.LibraryScreen
import ai.scriptum.ocr.ui.ocr.LanguageScreen
import ai.scriptum.ocr.ui.ocr.OcrSetupScreen
import ai.scriptum.ocr.ui.ocr.OnDeviceResultScreen
import ai.scriptum.ocr.ui.ocr.ProcessingScreen
import ai.scriptum.ocr.ui.onboarding.OnboardingScreen
import ai.scriptum.ocr.ui.profile.ProfileScreen
import ai.scriptum.ocr.ui.scanner.CameraScannerScreen
import ai.scriptum.ocr.ui.scanner.PageEditScreen
import ai.scriptum.ocr.ui.scanner.ScanReviewScreen
import ai.scriptum.ocr.ui.settings.SettingsScreen
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.School
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import kotlin.reflect.KClass

/** Thin wrapper so screens don't depend on NavController details. */
class Nav(val controller: NavHostController) {
    fun go(route: Route) = controller.navigate(route) { launchSingleTop = true }
    fun back() { if (!controller.popBackStack()) Unit }
    fun replaceAll(route: Route) = controller.navigate(route) {
        popUpTo(controller.graph.id) { inclusive = true }
        launchSingleTop = true
    }
    fun replace(route: Route) {
        controller.popBackStack()
        controller.navigate(route) { launchSingleTop = true }
    }
    fun tab(route: Route) = controller.navigate(route) {
        popUpTo(controller.graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

/** True on tablets / unfolded foldables; screens use it to switch to two-pane layouts. */
val LocalExpandedLayout = compositionLocalOf { false }

private data class TopLevel(val route: Route, val cls: KClass<*>, val label: String, val icon: ImageVector)

private val topLevels = listOf(
    TopLevel(Route.Dashboard, Route.Dashboard::class, "Home", Icons.Default.Home),
    TopLevel(Route.Library, Route.Library::class, "Library", Icons.AutoMirrored.Filled.MenuBook),
    TopLevel(Route.Exams, Route.Exams::class, "Exams", Icons.Default.School),
    TopLevel(Route.History, Route.History::class, "History", Icons.Default.History),
    TopLevel(Route.Profile, Route.Profile::class, "Profile", Icons.Default.AccountCircle),
)

@Composable
fun AppRoot(vm: MainViewModel, windowSize: WindowSizeClass) {
    val start by vm.startRoute.collectAsStateWithLifecycle()
    val online by vm.isOnline.collectAsStateWithLifecycle()
    val session by vm.session.collectAsStateWithLifecycle()
    val guestUsage by vm.guestUsage.collectAsStateWithLifecycle()
    val isGuest = session?.user?.isGuest == true
    // Library and Exams need a full account, so guests don't see those tabs.
    val tabs = if (isGuest) topLevels.filter { it.route != Route.Library && it.route != Route.Exams } else topLevels
    val startRoute = start ?: return
    val controller = rememberNavController()
    val nav = remember(controller) { Nav(controller) }
    val expanded = windowSize.widthSizeClass != WindowWidthSizeClass.Compact

    LaunchedEffect(Unit) {
        vm.navEvents.collect { route -> if (route == Route.Login) nav.replaceAll(Route.Login) else nav.go(route) }
    }

    val backStack by controller.currentBackStackEntryAsState()
    val dest = backStack?.destination
    val showNav = topLevels.any { t -> dest?.hierarchy?.any { it.hasRoute(t.cls) } == true }

    CompositionLocalProvider(LocalExpandedLayout provides expanded) {
        Row(Modifier.fillMaxSize()) {
            if (showNav && expanded) {
                NavigationRail {
                    tabs.forEach { t ->
                        NavigationRailItem(
                            selected = dest?.hierarchy?.any { it.hasRoute(t.cls) } == true,
                            onClick = { nav.tab(t.route) },
                            icon = { Icon(t.icon, contentDescription = t.label) },
                            label = { Text(t.label) },
                        )
                    }
                }
            }
            Scaffold(
                modifier = Modifier.weight(1f),
                bottomBar = {
                    if (showNav && !expanded) {
                        NavigationBar {
                            tabs.forEach { t ->
                                NavigationBarItem(
                                    selected = dest?.hierarchy?.any { it.hasRoute(t.cls) } == true,
                                    onClick = { nav.tab(t.route) },
                                    icon = { Icon(t.icon, contentDescription = t.label) },
                                    label = { Text(t.label) },
                                )
                            }
                        }
                    }
                },
            ) { padding ->
                Column(Modifier.padding(bottom = padding.calculateBottomPadding()).consumeWindowInsets(padding)) {
                    if (showNav) OfflineBanner(!online)
                    if (showNav && isGuest) GuestBanner(guestUsage) { nav.go(Route.UpgradeAccount) }
                    AppNavHost(controller, nav, startRoute, isGuest)
                }
            }
        }
    }
}

@Composable
private fun AppNavHost(controller: NavHostController, nav: Nav, start: Route, isGuest: Boolean) {
    NavHost(
        navController = controller,
        startDestination = start,
        enterTransition = { slideIntoContainer(AnimatedContentTransitionScope.SlideDirection.Start, tween(260)) + fadeIn(tween(200)) },
        exitTransition = { fadeOut(tween(160)) },
        popEnterTransition = { fadeIn(tween(200)) },
        popExitTransition = { slideOutOfContainer(AnimatedContentTransitionScope.SlideDirection.End, tween(240)) + fadeOut(tween(200)) },
    ) {
        composable<Route.Onboarding> { OnboardingScreen(nav) }
        composable<Route.Login> { LoginScreen(nav) }
        composable<Route.Register> { RegisterScreen(nav) }
        composable<Route.UpgradeAccount> { UpgradeAccountScreen(nav) }

        composable<Route.Dashboard> { DashboardScreen(nav) }
        // The server refuses these for guests too; this only avoids showing screens that would fail.
        composable<Route.Library> { if (isGuest) GuestLockedScreen("Library", nav) else LibraryScreen(nav) }
        composable<Route.Exams> { if (isGuest) GuestLockedScreen("School exams", nav) else ExamsScreen(nav) }
        composable<Route.History> { HistoryScreen(nav) }
        composable<Route.Profile> { ProfileScreen(nav) }

        composable<Route.Camera> { e -> val r = e.toRoute<Route.Camera>(); CameraScannerScreen(nav, r.purpose, r.examId) }
        composable<Route.ScanReview> { ScanReviewScreen(nav) }
        composable<Route.PageEdit> { e -> PageEditScreen(nav, e.toRoute<Route.PageEdit>().pageId) }
        composable<Route.Import> { e -> val r = e.toRoute<Route.Import>(); ImportScreen(nav, r.purpose, r.examId) }
        composable<Route.OcrSetup> { OcrSetupScreen(nav) }
        composable<Route.Languages> { LanguageScreen(nav) }
        composable<Route.Processing> { e -> ProcessingScreen(nav, e.toRoute<Route.Processing>().localId) }
        composable<Route.OnDeviceResult> { e -> OnDeviceResultScreen(nav, e.toRoute<Route.OnDeviceResult>().id) }

        composable<Route.DocumentDetail> { e -> DocumentDetailScreen(nav, e.toRoute<Route.DocumentDetail>().docId) }
        composable<Route.TextEditor> { e -> val r = e.toRoute<Route.TextEditor>(); TextEditorScreen(nav, r.docId, r.page) }
        composable<Route.Handwriting> { e -> HandwritingScreen(nav, e.toRoute<Route.Handwriting>().docId) }
        composable<Route.DocumentPreview> { e -> val r = e.toRoute<Route.DocumentPreview>(); DocumentPreviewScreen(nav, r.docId, r.page) }

        composable<Route.BookDetail> { e -> BookDetailScreen(nav, e.toRoute<Route.BookDetail>().bookId) }

        composable<Route.CreateExam> { if (isGuest) GuestLockedScreen("School exams", nav) else CreateExamScreen(nav) }
        composable<Route.ExamDetail> { e -> ExamDetailScreen(nav, e.toRoute<Route.ExamDetail>().examId) }
        composable<Route.SheetReview> { e -> SheetReviewScreen(nav, e.toRoute<Route.SheetReview>().sheetId) }
        composable<Route.MarksVerification> { e -> MarksVerificationScreen(nav, e.toRoute<Route.MarksVerification>().examId) }

        composable<Route.ExportStudio> { e -> ExportStudioScreen(nav, e.toRoute<Route.ExportStudio>().docId) }
        composable<Route.ExportPreview> { e -> ExportPreviewScreen(nav, e.toRoute<Route.ExportPreview>().downloadId) }
        composable<Route.Downloads> { DownloadsScreen(nav) }

        composable<Route.Subscription> { SubscriptionScreen(nav) }
        composable<Route.Settings> { SettingsScreen(nav) }
    }
}

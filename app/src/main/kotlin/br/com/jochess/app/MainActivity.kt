package br.com.jochess.app

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.createGraph
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import br.com.jochess.app.data.AppContainer
import br.com.jochess.app.ui.*
import br.com.jochess.app.ui.session.SessionScreen

val LocalContainer = staticCompositionLocalOf<AppContainer> { error("sem container") }
val LocalNav = staticCompositionLocalOf<NavHostController> { error("sem navegação") }

/** Route helpers; content ids contain slashes and must be encoded. */
object Routes {
    const val HOME = "home"
    const val LIBRARY = "library"
    const val PROGRESS = "progress"
    const val COACH = "coach"
    const val GAMES = "games"
    const val SETTINGS = "settings"
    const val IMPORT = "import"
    const val DIAGRAM = "diagram"
    fun book(id: String) = "book/${Uri.encode(id)}"
    fun chapter(id: String) = "chapter/${Uri.encode(id)}"
    fun section(id: String) = "section/${Uri.encode(id)}"
    fun concept(id: String) = "concept/${Uri.encode(id)}"
    fun session(id: String) = "session/${Uri.encode(id)}"
    fun report(id: String) = "report/${Uri.encode(id)}"
    fun analysis(fen: String = "", pgn: String = "") = "analysis?fen=${Uri.encode(fen)}&pgn=${Uri.encode(pgn)}"
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as JochessApp).container
        setContent {
            JochessTheme {
                CompositionLocalProvider(LocalContainer provides container) { App() }
            }
        }
    }
}

private fun NavBackStackEntry.arg(name: String) = arguments?.getString(name).orEmpty()

private data class Tab(val route: String, val label: Int, val icon: androidx.compose.ui.graphics.vector.ImageVector)

@Composable
private fun App() {
    val nav = rememberNavController()
    val tabs = listOf(
        Tab(Routes.HOME, R.string.nav_home, Icons.Outlined.Home),
        Tab(Routes.LIBRARY, R.string.nav_library, Icons.AutoMirrored.Outlined.MenuBook),
        Tab(Routes.GAMES, R.string.nav_games, Icons.Outlined.SportsEsports),
        Tab(Routes.PROGRESS, R.string.nav_progress, Icons.Outlined.Insights),
        Tab(Routes.COACH, R.string.nav_coach, Icons.Outlined.School),
    )
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    // Built once: the bottom bar changes the padding, which must not rebuild the navigation graph.
    val graph = remember(nav) {
        nav.createGraph(Routes.HOME) {
            composable(Routes.HOME) { HomeScreen() }
            composable(Routes.LIBRARY) { LibraryScreen() }
            composable(Routes.GAMES) { GamesScreen() }
            composable(Routes.PROGRESS) { ProgressScreen() }
            composable(Routes.COACH) { CoachScreen() }
            composable(Routes.SETTINGS) { SettingsScreen() }
            composable(Routes.IMPORT) { ImportScreen() }
            composable(Routes.DIAGRAM) { DiagramScreen() }
            composable("book/{id}") { BookScreen(it.arg("id")) }
            composable("chapter/{id}") { ChapterScreen(it.arg("id")) }
            composable("section/{id}") { SectionScreen(it.arg("id")) }
            composable("concept/{id}") { ConceptScreen(it.arg("id")) }
            composable("session/{id}") { SessionScreen(it.arg("id")) }
            composable("report/{id}") { ReportScreen(it.arg("id")) }
            composable("analysis?fen={fen}&pgn={pgn}") { AnalysisScreen(it.arg("fen"), it.arg("pgn")) }
        }
    }
    CompositionLocalProvider(LocalNav provides nav) {
        Scaffold(
            bottomBar = {
                if (tabs.any { it.route == route }) {
                    NavigationBar {
                        tabs.forEach { tab ->
                            NavigationBarItem(
                                selected = tab.route == route,
                                onClick = {
                                    nav.navigate(tab.route) {
                                        popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = { Icon(tab.icon, null) },
                                label = { Text(stringResource(tab.label), maxLines = 1) },
                            )
                        }
                    }
                }
            },
        ) { padding ->
            NavHost(nav, graph, Modifier.padding(padding).consumeWindowInsets(padding))
        }
    }
}

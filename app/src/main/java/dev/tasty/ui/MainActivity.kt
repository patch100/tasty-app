package dev.tasty.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import dev.tasty.ui.library.AddItemScreen
import dev.tasty.ui.library.ItemDetailScreen
import dev.tasty.ui.library.LibraryScreen
import dev.tasty.ui.session.HistoryDetailScreen
import dev.tasty.ui.session.HistoryScreen
import dev.tasty.ui.session.SessionScreen
import dev.tasty.ui.settings.SettingsScreen
import dev.tasty.ui.theme.TastyTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { TastyTheme { TastyNav() } }
    }
}

@Composable
private fun TastyNav() {
    val nav = rememberNavController()
    NavHost(nav, startDestination = "library") {
        composable("library") {
            LibraryScreen(
                onOpenItem = { nav.navigate("item/$it") },
                onAdd = { nav.navigate("add") },
                onStartSession = { nav.navigate("session") },
                onHistory = { nav.navigate("history") },
                onSettings = { nav.navigate("settings") },
            )
        }
        composable("item/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { entry ->
            ItemDetailScreen(entry.arguments!!.getLong("id"), onBack = { nav.popBackStack() })
        }
        composable("add") { AddItemScreen(onDone = { nav.popBackStack() }) }
        composable("session") { SessionScreen(onExit = { nav.popBackStack() }) }
        composable("history") { HistoryScreen(onOpen = { nav.navigate("history/$it") }, onBack = { nav.popBackStack() }) }
        composable("history/{id}") { entry ->
            HistoryDetailScreen(entry.arguments!!.getString("id")!!, onBack = { nav.popBackStack() })
        }
        composable("settings") { SettingsScreen(onBack = { nav.popBackStack() }) }
    }
}

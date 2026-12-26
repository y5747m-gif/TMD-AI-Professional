package com.handmotion.ai.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.handmotion.ai.ui.library.LibraryScreen
import com.handmotion.ai.ui.sequences.SequencesScreen
import com.handmotion.ai.ui.settings.SettingsScreen
import com.handmotion.ai.ui.studio.StudioScreen
import com.handmotion.ai.ui.testing.TestingLabScreen
import com.handmotion.ai.ui.theme.HandMotionTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            HandMotionTheme {
                HandMotionRoot()
            }
        }
    }
}

private enum class Dest(val route: String, val label: String, val icon: ImageVector) {
    Studio("studio", "Studio", Icons.Filled.CameraAlt),
    Library("library", "Library", Icons.Filled.List),
    Sequences("sequences", "Sequences", Icons.Filled.Timeline),
    Lab("lab", "Lab", Icons.Filled.Science),
    Settings("settings", "Settings", Icons.Filled.Settings)
}

@Composable
private fun HandMotionRoot() {
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route
    Scaffold(
        bottomBar = {
            NavigationBar {
                Dest.entries.forEach { dest ->
                    NavigationBarItem(
                        selected = route == dest.route,
                        onClick = {
                            nav.navigate(dest.route) {
                                popUpTo(nav.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Icon(dest.icon, contentDescription = dest.label) },
                        label = { Text(dest.label) }
                    )
                }
            }
        }
    ) { padding ->
        NavHost(
            navController = nav,
            startDestination = Dest.Studio.route,
            modifier = Modifier.padding(padding)
        ) {
            composable(Dest.Studio.route) {
                StudioScreen(
                    onOpenLibrary = { nav.navigate(Dest.Library.route) },
                    onOpenLab = { nav.navigate(Dest.Lab.route) }
                )
            }
            composable(Dest.Library.route) { LibraryScreen() }
            composable(Dest.Sequences.route) { SequencesScreen() }
            composable(Dest.Lab.route) { TestingLabScreen() }
            composable(Dest.Settings.route) { SettingsScreen() }
        }
    }
}

package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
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
import com.example.auth.signOutUser
import com.example.data.FamilyCameraRepository
import com.example.data.LocalPreferences
import com.example.service.CameraServiceState
import com.example.service.CameraStreamService
import com.example.ui.screens.AccessHistoryScreen
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.CameraHostScreen
import com.example.ui.screens.HomeModeScreen
import com.example.ui.screens.MiuiGuideScreen
import com.example.ui.screens.ViewerListScreen
import com.example.ui.screens.ViewerPlayerScreen
import com.example.ui.theme.FamilyCameraTheme
import com.example.viewmodel.MainViewModel
import com.example.viewmodel.ViewerSessionViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore

private object Routes {
    const val HOME = "home"
    const val CAMERA_HOST = "camera_host"
    const val VIEWER_LIST = "viewer_list"
    const val VIEWER_PLAYER = "viewer_player/{cameraId}"
    const val ACCESS_HISTORY = "access_history"
    const val MIUI_GUIDE = "miui_guide"

    fun viewerPlayer(cameraId: String): String = "viewer_player/$cameraId"
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        CameraStreamService.createNotificationChannel(this)
        setContent {
            FamilyCameraTheme {
                FamilyCameraApp()
            }
        }
    }
}

@Composable
private fun FamilyCameraApp() {
    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }

    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            currentUser = auth.currentUser
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }

    val user = currentUser
    if (user == null) {
        AuthScreen(onAuthSuccess = { currentUser = Firebase.auth.currentUser })
    } else {
        key(user.uid) {
            AuthenticatedNavGraph(
                currentUserId = user.uid,
                userEmail = user.email.orEmpty(),
                userDisplayName = user.displayName.orEmpty()
            )
        }
    }
}

@Composable
private fun AuthenticatedNavGraph(
    currentUserId: String,
    userEmail: String,
    userDisplayName: String
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }
    val navController = rememberNavController()

    val mainViewModel: MainViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                MainViewModel(
                    repository = FamilyCameraRepository(db),
                    localPrefs = LocalPreferences(app),
                    currentUserId = currentUserId
                )
            }
        }
    )

    val localSettings by mainViewModel.localSettings.collectAsStateWithLifecycle()
    val devicesState by mainViewModel.devicesState.collectAsStateWithLifecycle()
    val logsState by mainViewModel.accessLogsState.collectAsStateWithLifecycle()
    val feedbackMessage by mainViewModel.feedbackMessage.collectAsStateWithLifecycle()
    val hostSnapshot by CameraServiceState.state.collectAsStateWithLifecycle()

    NavHost(
        navController = navController,
        startDestination = Routes.HOME
    ) {
        composable(Routes.HOME) {
            HomeModeScreen(
                userEmail = userEmail,
                userDisplayName = userDisplayName,
                localSettings = localSettings,
                devicesState = devicesState,
                hostSnapshot = hostSnapshot,
                feedbackMessage = feedbackMessage,
                onClearFeedback = mainViewModel::clearFeedback,
                onOpenCameraMode = { navController.navigate(Routes.CAMERA_HOST) },
                onOpenViewerMode = {
                    mainViewModel.registerAsViewer()
                    navController.navigate(Routes.VIEWER_LIST)
                },
                onOpenHistory = { navController.navigate(Routes.ACCESS_HISTORY) },
                onOpenMiuiGuide = { navController.navigate(Routes.MIUI_GUIDE) },
                onRenameDevice = mainViewModel::renameLocalDevice,
                onSignOut = {
                    if (hostSnapshot.isRunning) {
                        CameraStreamService.stop(context)
                    }
                    signOutUser(
                        credentialManager = credentialManager,
                        scope = scope,
                        onBeforeSignOut = { mainViewModel.prepareForSignOut() }
                    )
                }
            )
        }

        composable(Routes.CAMERA_HOST) {
            CameraHostScreen(
                localSettings = localSettings,
                hostSnapshot = hostSnapshot,
                onBack = { navController.popBackStack() },
                onOpenMiuiGuide = { navController.navigate(Routes.MIUI_GUIDE) },
                onRegenerateCode = mainViewModel::regeneratePairingCode
            )
        }

        composable(Routes.VIEWER_LIST) {
            ViewerListScreen(
                localDeviceId = localSettings.deviceId,
                trustedCameraPairs = localSettings.trustedCameraPairs,
                devicesState = devicesState,
                feedbackMessage = feedbackMessage,
                onClearFeedback = mainViewModel::clearFeedback,
                onBack = { navController.popBackStack() },
                onWatchCamera = { cameraId ->
                    navController.navigate(Routes.viewerPlayer(cameraId))
                },
                onTrustCamera = mainViewModel::trustCamera,
                onUntrustCamera = mainViewModel::untrustCamera,
                onToggleAuthorization = mainViewModel::toggleDeviceAuthorization,
                onDeleteDevice = mainViewModel::deleteDevice
            )
        }

        composable(
            route = Routes.VIEWER_PLAYER,
            arguments = listOf(navArgument("cameraId") { type = NavType.StringType })
        ) { backStackEntry ->
            val cameraId = backStackEntry.arguments?.getString("cameraId").orEmpty()
            val viewerVm: ViewerSessionViewModel = viewModel(
                key = "${currentUserId}_$cameraId",
                factory = viewModelFactory {
                    initializer {
                        val app = checkNotNull(this[APPLICATION_KEY])
                        val databaseId = app.getString(R.string.firestore_database_id)
                        val db = FirebaseFirestore.getInstance(databaseId)
                        ViewerSessionViewModel(
                            appContext = app,
                            repository = FamilyCameraRepository(db),
                            localPrefs = LocalPreferences(app),
                            currentUserId = currentUserId,
                            cameraDeviceId = cameraId
                        )
                    }
                }
            )
            ViewerPlayerScreen(
                viewModel = viewerVm,
                onExit = { navController.popBackStack() }
            )
        }

        composable(Routes.ACCESS_HISTORY) {
            AccessHistoryScreen(
                logsState = logsState,
                onBack = { navController.popBackStack() },
                onClearAll = mainViewModel::clearAccessHistory
            )
        }

        composable(Routes.MIUI_GUIDE) {
            MiuiGuideScreen(
                onBack = { navController.popBackStack() }
            )
        }
    }
}

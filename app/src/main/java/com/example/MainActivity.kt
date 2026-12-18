package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.ai.AiRouterRepository
import com.example.auth.attemptAutoSignIn
import com.example.auth.authStateFlow
import com.example.auth.configureAppCheck
import com.example.data.local.ProviderVault
import com.example.data.repository.FirestoreRepository
import com.example.ui.SvdAppViewModel
import com.example.ui.SvdSuperAppRoot
import com.example.ui.screens.AuthScreen
import com.example.ui.theme.AppThemeMode
import com.example.ui.theme.SvdAiTheme
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Configure Firebase App Check with launch intent BEFORE any UI or ViewModels
        configureAppCheck(this, intent)

        enableEdgeToEdge()
        setContent {
            AppNavigation()
        }
    }
}

@Composable
fun AppNavigation(auth: FirebaseAuth = Firebase.auth) {
    val context = LocalContext.current
    val credentialManager = remember(context) { CredentialManager.create(context) }
    val currentUser by auth.authStateFlow().collectAsStateWithLifecycle(initialValue = auth.currentUser)

    LaunchedEffect(Unit) {
        if (auth.currentUser == null) {
            attemptAutoSignIn(
                context = context,
                credentialManager = credentialManager,
                onAuthSuccess = {},
                onUnauthenticated = {},
                scope = this
            )
        }
    }

    val user = currentUser
    if (user == null) {
        SvdAiTheme(themeMode = AppThemeMode.DARK) {
            Surface(modifier = Modifier.fillMaxSize()) {
                AuthScreen(onAuthSuccess = {})
            }
        }
    } else {
        val uid = user.uid
        key(uid) {
            val appViewModel: SvdAppViewModel = viewModel(
                key = uid,
                factory = viewModelFactory {
                    initializer {
                        val app = checkNotNull(this[APPLICATION_KEY]) {
                            "APPLICATION_KEY missing from CreationExtras"
                        }
                        val databaseId = app.getString(R.string.firestore_database_id)
                        val db = FirebaseFirestore.getInstance(databaseId)
                        SvdAppViewModel(
                            firestoreRepository = FirestoreRepository(db),
                            aiRouter = AiRouterRepository(),
                            providerVault = ProviderVault(app.applicationContext),
                            currentUserId = uid,
                            currentUserEmail = user.email.orEmpty(),
                            currentUserName = user.displayName ?: user.email?.substringBefore('@') ?: "SVD User"
                        )
                    }
                }
            )
            val themeMode by appViewModel.themeMode.collectAsStateWithLifecycle()
            SvdAiTheme(themeMode = themeMode) {
                SvdSuperAppRoot(viewModel = appViewModel)
            }
        }
    }
}

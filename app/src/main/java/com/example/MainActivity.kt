package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.IntegrationPreferencesManager
import com.example.firebase.configureAppCheck
import com.example.ui.AegisAppShell
import com.example.ui.screens.AuthScreen
import com.example.ui.theme.MyApplicationTheme
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // CRITICAL: Initialize Firebase App Check BEFORE setContent, ViewModels, or Firebase reads
        configureAppCheck(this, intent)

        enableEdgeToEdge()

        setContent {
            val prefsManager = remember { IntegrationPreferencesManager(applicationContext) }
            val isDarkTheme by prefsManager.darkThemeFlow.collectAsStateWithLifecycle(initialValue = true)

            MyApplicationTheme(darkTheme = isDarkTheme) {
                val credentialManager = remember { CredentialManager.create(this@MainActivity) }
                var currentUserId by remember { mutableStateOf(Firebase.auth.currentUser?.uid) }
                var currentUserEmail by remember {
                    mutableStateOf(Firebase.auth.currentUser?.email.orEmpty())
                }

                DisposableEffect(Unit) {
                    val listener = FirebaseAuth.AuthStateListener { firebaseAuth ->
                        currentUserId = firebaseAuth.currentUser?.uid
                        currentUserEmail = firebaseAuth.currentUser?.email.orEmpty()
                    }
                    Firebase.auth.addAuthStateListener(listener)
                    onDispose {
                        Firebase.auth.removeAuthStateListener(listener)
                    }
                }

                val uid = currentUserId
                if (uid == null) {
                    AuthScreen(
                        credentialManager = credentialManager,
                        onAuthenticated = {
                            currentUserId = Firebase.auth.currentUser?.uid
                            currentUserEmail = Firebase.auth.currentUser?.email.orEmpty()
                        }
                    )
                } else {
                    key(uid) {
                        AegisAppShell(
                            currentUserId = uid,
                            currentUserEmail = currentUserEmail.ifBlank { uid },
                            credentialManager = credentialManager
                        )
                    }
                }
            }
        }
    }
}

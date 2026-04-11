package com.syncplay.ui.auth

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.ApiException
import coil.load
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.UserProfileChangeRequest
import com.syncplay.R
import com.syncplay.databinding.ActivitySignupBinding
import com.syncplay.ui.home.MainActivity
import com.syncplay.data.repository.FirebaseStorageRepository
import android.net.Uri
import kotlinx.coroutines.launch

class SignupActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySignupBinding
    private val viewModel: AuthViewModel by viewModels()
    private val auth = FirebaseAuth.getInstance()
    private val storageRepository = FirebaseStorageRepository()

    private var selectedAvatarUri: Uri? = null

    private val avatarPicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let {
            selectedAvatarUri = it
            binding.avatarPicker.load(it) { crossfade(true) }
        }
    }

    private val googleSignInLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val task = GoogleSignIn.getSignedInAccountFromIntent(result.data)
            try {
                val account = task.getResult(ApiException::class.java)
                firebaseAuthWithGoogle(account.idToken!!)
            } catch (e: Exception) {
                viewModel.setError("Google sign in failed: ${e.localizedMessage}")
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySignupBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupClicks()
        observeState()
    }

    private fun setupClicks() {
        binding.backButton.setOnClickListener {
            finish()
        }

        binding.avatarPicker.setOnClickListener {
            avatarPicker.launch("image/*")
        }

        binding.createAccountButton.setOnClickListener {
            val name = binding.nameInput.text.toString().trim()
            val email = binding.emailInput.text.toString().trim()
            val password = binding.passwordInput.text.toString()

            if (name.isNotEmpty() && email.isNotEmpty() && password.isNotEmpty()) {
                signupWithEmail(name, email, password)
            } else {
                viewModel.setError("All fields are required")
            }
        }

        binding.googleSignupButton.setOnClickListener {
            signInWithGoogle()
        }
    }

    private fun signupWithEmail(name: String, email: String, password: String) {
        viewModel.setLoading(true)
        auth.createUserWithEmailAndPassword(email, password)
            .addOnCompleteListener(this) { task ->
                if (task.isSuccessful) {
                    val user = task.result?.user
                    if (user != null) {
                        lifecycleScope.launch {
                            val photoUrl = selectedAvatarUri?.let {
                                try {
                                    storageRepository.uploadAvatar(user.uid, it)
                                } catch (e: Exception) {
                                    null
                                }
                            }

                            // Update profile with Display Name and optionally Photo URL
                            val profileUpdates = UserProfileChangeRequest.Builder()
                                .setDisplayName(name)
                                .apply {
                                    photoUrl?.let { setPhotoUri(Uri.parse(it)) }
                                }
                                .build()
                            
                            user.updateProfile(profileUpdates).addOnCompleteListener {
                                // Save to database and navigate
                                viewModel.saveUserData(user)
                            }
                        }
                    }
                } else {
                    viewModel.setError("Signup failed: ${task.exception?.message}")
                }
            }
    }

    private fun signInWithGoogle() {
        val gso = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestIdToken(getString(R.string.default_web_client_id))
            .requestEmail()
            .build()

        val googleSignInClient = GoogleSignIn.getClient(this, gso)
        // Force the account picker by signing out first
        googleSignInClient.signOut().addOnCompleteListener {
            googleSignInLauncher.launch(googleSignInClient.signInIntent)
        }
    }

    private fun firebaseAuthWithGoogle(idToken: String) {
        viewModel.setLoading(true)
        val credential = GoogleAuthProvider.getCredential(idToken, null)
        auth.signInWithCredential(credential)
            .addOnCompleteListener(this) { task ->
                if (task.isSuccessful) {
                    val user = task.result?.user
                    if (user != null) {
                        viewModel.saveUserData(user)
                    }
                } else {
                    viewModel.setError("Google auth failed: ${task.exception?.message}")
                }
            }
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state ->
                    binding.progressBar.visibility =
                        if (state.isLoading) android.view.View.VISIBLE else android.view.View.GONE

                    state.error?.let {
                        Toast.makeText(this@SignupActivity, it, Toast.LENGTH_SHORT).show()
                        viewModel.clearError()
                    }

                    if (state.isSuccess) {
                        val intent = Intent(this@SignupActivity, MainActivity::class.java)
                        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                        startActivity(intent)
                        finish()
                    }
                }
            }
        }
    }
}

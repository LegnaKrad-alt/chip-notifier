package com.chip.notifier

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.UserProfileChangeRequest
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.messaging.FirebaseMessaging

class MainActivity : AppCompatActivity() {

    private val dbUrl = "https://chip-fcd53-default-rtdb.europe-west1.firebasedatabase.app"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        requestNotificationPermission()

        val prefs = getSharedPreferences("chip_notifier_prefs", MODE_PRIVATE)
        val statusText = findViewById<TextView>(R.id.statusText)
        val usernameInput = findViewById<EditText>(R.id.usernameInput)
        val passwordInput = findViewById<EditText>(R.id.passwordInput)
        val activateBtn = findViewById<Button>(R.id.activateBtn)
        val testBtn = findViewById<Button>(R.id.testNotificationBtn)

        val savedUser = prefs.getString("username", "") ?: ""
        usernameInput.setText(savedUser)
        if (savedUser.isNotEmpty()) {
            statusText.text = "Aktif Kullanıcı: $savedUser\n(Uygulamayı kapatabilirsiniz)"
        }

        testBtn.setOnClickListener {
            CallMessagingService.showPromoCallNotification(this)
        }

        activateBtn.setOnClickListener {
            val user = usernameInput.text.toString().trim()
            val pass = passwordInput.text.toString()

            if (user.isEmpty() || pass.isEmpty()) {
                Toast.makeText(this, "Kullanıcı adı ve şifre girin.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            activateBtn.isEnabled = false
            statusText.text = "Bağlanıyor..."

            val database = FirebaseDatabase.getInstance(dbUrl)
            database.getReference("users/$user").get().addOnSuccessListener { snap ->
                val dbPass = snap.child("pass").value?.toString()
                if (!snap.exists() || dbPass != pass) {
                    activateBtn.isEnabled = true
                    statusText.text = "Hatalı kullanıcı adı veya şifre."
                    return@addOnSuccessListener
                }

                FirebaseAuth.getInstance().signInAnonymously().addOnSuccessListener { authRes ->
                    val firebaseUser = authRes.user
                    if (firebaseUser == null) {
                        activateBtn.isEnabled = true
                        statusText.text = "Oturum açılamadı."
                        return@addOnSuccessListener
                    }

                    val profileUpdates = UserProfileChangeRequest.Builder()
                        .setDisplayName(user)
                        .build()

                    firebaseUser.updateProfile(profileUpdates).addOnSuccessListener {
                        firebaseUser.getIdToken(true).addOnSuccessListener {
                            FirebaseMessaging.getInstance().token.addOnSuccessListener { fcmToken ->
                                database.getReference("fcmTokens/$user").setValue(fcmToken)
                                    .addOnSuccessListener {
                                        prefs.edit()
                                            .putString("username", user)
                                            .apply()

                                        activateBtn.isEnabled = true
                                        statusText.text = "Aktif Kullanıcı: $user\nArka plan bildirimleri hazır!"
                                        Toast.makeText(this, "Kurulum tamamlandı.", Toast.LENGTH_SHORT).show()
                                    }
                                    .addOnFailureListener { e ->
                                        activateBtn.isEnabled = true
                                        statusText.text = "Token kayıt hatası: ${e.message}"
                                    }
                            }.addOnFailureListener { e ->
                                activateBtn.isEnabled = true
                                statusText.text = "FCM token alınamadı: ${e.message}"
                            }
                        }
                    }
                }.addOnFailureListener { e ->
                    activateBtn.isEnabled = true
                    statusText.text = "Auth hatası: ${e.message}"
                }
            }.addOnFailureListener { e ->
                activateBtn.isEnabled = true
                statusText.text = "Bağlantı hatası: ${e.message}"
            }
        }
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    1001
                )
            }
        }
    }
}

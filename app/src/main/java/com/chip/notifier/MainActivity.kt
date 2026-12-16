package com.chip.notifier

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.UserProfileChangeRequest
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.messaging.FirebaseMessaging

class MainActivity : AppCompatActivity() {

    private val dbUrl = "https://chip-fcd53-default-rtdb.europe-west1.firebasedatabase.app"

    private lateinit var notifPermStatusIcon: TextView
    private lateinit var batteryPermStatusIcon: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val prefs = getSharedPreferences("chip_notifier_prefs", MODE_PRIVATE)
        val statusText = findViewById<TextView>(R.id.statusText)
        val usernameInput = findViewById<EditText>(R.id.usernameInput)
        val passwordInput = findViewById<EditText>(R.id.passwordInput)
        val activateBtn = findViewById<Button>(R.id.activateBtn)

        val notifPermRow = findViewById<LinearLayout>(R.id.notifPermRow)
        val batteryPermRow = findViewById<LinearLayout>(R.id.batteryPermRow)
        val autostartRow = findViewById<LinearLayout>(R.id.autostartRow)
        notifPermStatusIcon = findViewById(R.id.notifPermStatusIcon)
        batteryPermStatusIcon = findViewById(R.id.batteryPermStatusIcon)

        val savedUser = prefs.getString("username", "") ?: ""
        usernameInput.setText(savedUser)
        if (savedUser.isNotEmpty()) {
            statusText.text = "Arka plan bildirimleri hazır!"
            statusText.setTextColor(Color.parseColor("#2E7D32"))
        }

        notifPermRow.setOnClickListener {
            requestOrOpenNotificationSettings()
        }

        batteryPermRow.setOnClickListener {
            requestIgnoreBatteryOptimizations()
        }

        if (isXiaomiDevice()) {
            autostartRow.visibility = View.VISIBLE
            autostartRow.setOnClickListener {
                openXiaomiAutostartSettings()
            }
        }

        updatePermissionIndicators()

        activateBtn.setOnClickListener {
            val user = usernameInput.text.toString().trim()
            val pass = passwordInput.text.toString()

            if (user.isEmpty() || pass.isEmpty()) {
                Toast.makeText(this, "Kullanıcı adı ve şifre girin.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            activateBtn.isEnabled = false
            statusText.setTextColor(Color.parseColor("#444444"))
            statusText.text = "Bağlanıyor..."

            val database = FirebaseDatabase.getInstance(dbUrl)
            database.getReference("users/$user").get().addOnSuccessListener { snap ->
                val dbPass = snap.child("pass").value?.toString()
                if (!snap.exists() || dbPass != pass) {
                    activateBtn.isEnabled = true
                    statusText.setTextColor(Color.parseColor("#D32F2F"))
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
                                        statusText.setTextColor(Color.parseColor("#2E7D32"))
                                        statusText.text = "Arka plan bildirimleri hazır!"
                                        Toast.makeText(this, "Kurulum tamamlandı.", Toast.LENGTH_SHORT).show()
                                    }
                                    .addOnFailureListener { e ->
                                        activateBtn.isEnabled = true
                                        statusText.setTextColor(Color.parseColor("#D32F2F"))
                                        statusText.text = "Token kayıt hatası: ${e.message}"
                                    }
                            }.addOnFailureListener { e ->
                                activateBtn.isEnabled = true
                                statusText.setTextColor(Color.parseColor("#D32F2F"))
                                statusText.text = "FCM token alınamadı: ${e.message}"
                            }
                        }
                    }
                }.addOnFailureListener { e ->
                    activateBtn.isEnabled = true
                    statusText.setTextColor(Color.parseColor("#D32F2F"))
                    statusText.text = "Auth hatası: ${e.message}"
                }
            }.addOnFailureListener { e ->
                activateBtn.isEnabled = true
                statusText.setTextColor(Color.parseColor("#D32F2F"))
                statusText.text = "Bağlantı hatası: ${e.message}"
            }
        }
    }

    override fun onResume() {
        super.onResume()
        updatePermissionIndicators()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        updatePermissionIndicators()
    }

    private fun updatePermissionIndicators() {
        val notifGranted = isNotificationPermissionGranted()
        if (notifGranted) {
            notifPermStatusIcon.text = "✓"
            notifPermStatusIcon.setTextColor(Color.parseColor("#2E7D32"))
        } else {
            notifPermStatusIcon.text = "!"
            notifPermStatusIcon.setTextColor(Color.parseColor("#D32F2F"))
        }

        val batteryUnrestricted = isBatteryOptimizationIgnored()
        if (batteryUnrestricted) {
            batteryPermStatusIcon.text = "✓"
            batteryPermStatusIcon.setTextColor(Color.parseColor("#2E7D32"))
        } else {
            batteryPermStatusIcon.text = "!"
            batteryPermStatusIcon.setTextColor(Color.parseColor("#D32F2F"))
        }
    }

    private fun isNotificationPermissionGranted(): Boolean {
        val channelEnabled = NotificationManagerCompat.from(this).areNotificationsEnabled()
        if (!channelEnabled) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        }
        return true
    }

    private fun isBatteryOptimizationIgnored(): Boolean {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(packageName)
    }

    private fun requestOrOpenNotificationSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                1001
            )
            return
        }

        try {
            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            }
            startActivity(intent)
        } catch (e: Exception) {
            openAppDetailsSettings()
        }
    }

    @SuppressLint("BatteryLife")
    private fun requestIgnoreBatteryOptimizations() {
        if (isBatteryOptimizationIgnored()) {
            Toast.makeText(this, "Pil kısıtlaması zaten kaldırılmış.", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        } catch (e: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (ex: Exception) {
                openAppDetailsSettings()
            }
        }
    }

    private fun isXiaomiDevice(): Boolean {
        val m = Build.MANUFACTURER.lowercase()
        return m.contains("xiaomi") || m.contains("redmi") || m.contains("poco")
    }

    private fun openXiaomiAutostartSettings() {
        try {
            val intent = Intent().apply {
                component = ComponentName(
                    "com.miui.securitycenter",
                    "com.miui.permcenter.autostart.AutoStartManagementActivity"
                )
            }
            startActivity(intent)
        } catch (e: Exception) {
            openAppDetailsSettings()
        }
    }

    private fun openAppDetailsSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:$packageName")
        }
        startActivity(intent)
    }
}

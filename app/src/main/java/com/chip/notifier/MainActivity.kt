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
import android.widget.ScrollView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.UserProfileChangeRequest
import com.google.firebase.database.ChildEventListener
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.messaging.FirebaseMessaging
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : AppCompatActivity() {

    private val dbUrl = "https://chip-fcd53-default-rtdb.europe-west1.firebasedatabase.app"
    private val prefsName = "chip_notifier_prefs"

    private val reqBatchInitial = 1000
    private val reqNotif = 1001
    private val reqMic = 1002
    private val reqCamera = 1003
	private val reqBtConnect = 1004

    private lateinit var notifPermStatusIcon: TextView
    private lateinit var batteryPermStatusIcon: TextView
    private lateinit var micPermStatusIcon: TextView
    private lateinit var cameraPermStatusIcon: TextView
    private lateinit var usernameInput: EditText
    private lateinit var passwordInput: EditText

    private var activeCallsRef: DatabaseReference? = null
    private var activeCallsListener: ChildEventListener? = null
    private var isLaunchingCall = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val rootScroll = findViewById<ScrollView>(R.id.mainRootScroll)
        ViewCompat.setOnApplyWindowInsetsListener(rootScroll) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        val prefs = getSharedPreferences(prefsName, MODE_PRIVATE)
        val statusText = findViewById<TextView>(R.id.statusText)
        usernameInput = findViewById(R.id.usernameInput)
        passwordInput = findViewById(R.id.passwordInput)
        val activateBtn = findViewById<Button>(R.id.activateBtn)

        val notifPermRow = findViewById<LinearLayout>(R.id.notifPermRow)
        val batteryPermRow = findViewById<LinearLayout>(R.id.batteryPermRow)
        val micPermRow = findViewById<LinearLayout>(R.id.micPermRow)
        val cameraPermRow = findViewById<LinearLayout>(R.id.cameraPermRow)
        val autostartRow = findViewById<LinearLayout>(R.id.autostartRow)

        notifPermStatusIcon = findViewById(R.id.notifPermStatusIcon)
        batteryPermStatusIcon = findViewById(R.id.batteryPermStatusIcon)
        micPermStatusIcon = findViewById(R.id.micPermStatusIcon)
        cameraPermStatusIcon = findViewById(R.id.cameraPermStatusIcon)

        // Kullanıcı adı ve şifre alanları her zaman boş başlar
        usernameInput.setText("")
        passwordInput.setText("")

        val savedUser = prefs.getString("username", "") ?: ""
        if (savedUser.isNotEmpty()) {
            statusText.text = "Anlık indirimler cebinizde!"
            statusText.setTextColor(Color.parseColor("#2E7D32"))
            syncFcmTokenSilently(savedUser)
        }

        notifPermRow.setOnClickListener {
            requestOrOpenNotificationSettings()
        }

        batteryPermRow.setOnClickListener {
            requestIgnoreBatteryOptimizations()
        }

        micPermRow.setOnClickListener {
            requestSingleRuntimePermission(Manifest.permission.RECORD_AUDIO, reqMic, "mic_asked")
        }

        cameraPermRow.setOnClickListener {
            requestSingleRuntimePermission(Manifest.permission.CAMERA, reqCamera, "cam_asked")
        }

        if (isXiaomiDevice()) {
            autostartRow.visibility = View.VISIBLE
            autostartRow.setOnClickListener {
                openXiaomiAutostartSettings()
            }
        }

        updatePermissionIndicators()
        requestInitialPermissionsIfNeeded()
		updatePermissionIndicators()
        requestInitialPermissionsIfNeeded()
        checkForAppUpdate()
		val appVersionText = findViewById<TextView>(R.id.appVersionText)
        val versionName = try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: ""
        } catch (_: Exception) {
            ""
        }
        appVersionText.text = versionName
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

                ensureAuthenticatedForUser(user, onReady = {
                    FirebaseMessaging.getInstance().token.addOnSuccessListener { fcmToken ->
                        database.getReference("fcmTokens/$user").setValue(fcmToken)
                            .addOnSuccessListener {
                                prefs.edit()
                                    .putString("username", user)
                                    .apply()

                                usernameInput.setText("")
                                passwordInput.setText("")
                                usernameInput.clearFocus()
                                passwordInput.clearFocus()

                                activateBtn.isEnabled = true
                                statusText.setTextColor(Color.parseColor("#2E7D32"))
                                statusText.text = "Anlık indirimler cebinizde!"
                                Toast.makeText(this, "Kurulum tamamlandı.", Toast.LENGTH_SHORT).show()

                                startActiveCallListener()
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
                }, onError = { errMsg ->
                    activateBtn.isEnabled = true
                    statusText.setTextColor(Color.parseColor("#D32F2F"))
                    statusText.text = "Auth hatası: $errMsg"
                })
            }.addOnFailureListener { e ->
                activateBtn.isEnabled = true
                statusText.setTextColor(Color.parseColor("#D32F2F"))
                statusText.text = "Bağlantı hatası: ${e.message}"
            }
        }
    }

    override fun onResume() {
        super.onResume()
        isLaunchingCall = false
        usernameInput.setText("")
        passwordInput.setText("")
        updatePermissionIndicators()
        startActiveCallListener()
    }

    override fun onPause() {
        super.onPause()
        stopActiveCallListener()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        updatePermissionIndicators()

        if (requestCode == reqBatchInitial) {
            val prefs = getSharedPreferences(prefsName, MODE_PRIVATE)
            if (!prefs.getBoolean("initial_battery_prompted", false) && !isBatteryOptimizationIgnored()) {
                prefs.edit().putBoolean("initial_battery_prompted", true).apply()
                requestIgnoreBatteryOptimizations()
            }
        }
    }

    private fun ensureAuthenticatedForUser(
        username: String,
        onReady: () -> Unit,
        onError: (String) -> Unit
    ) {
        val auth = FirebaseAuth.getInstance()
        val finishWithProfile = {
            val current = auth.currentUser
            if (current == null) {
                onError("Oturum açılamadı.")
            } else if (current.displayName == username) {
                current.getIdToken(false)
                    .addOnSuccessListener { onReady() }
                    .addOnFailureListener { e -> onError(e.message ?: "Token hatası") }
            } else {
                val updates = UserProfileChangeRequest.Builder()
                    .setDisplayName(username)
                    .build()
                current.updateProfile(updates).addOnSuccessListener {
                    current.getIdToken(true)
                        .addOnSuccessListener { onReady() }
                        .addOnFailureListener { e -> onError(e.message ?: "Token yenileme hatası") }
                }.addOnFailureListener { e ->
                    onError(e.message ?: "Profil güncellenemedi.")
                }
            }
        }

        if (auth.currentUser != null) {
            finishWithProfile()
        } else {
            auth.signInAnonymously()
                .addOnSuccessListener { finishWithProfile() }
                .addOnFailureListener { e -> onError(e.message ?: "Anonim giriş başarısız.") }
        }
    }

    private fun syncFcmTokenSilently(username: String) {
        ensureAuthenticatedForUser(username, onReady = {
            FirebaseMessaging.getInstance().token.addOnSuccessListener { token ->
                FirebaseDatabase.getInstance(dbUrl)
                    .getReference("fcmTokens/$username")
                    .setValue(token)
            }
        }, onError = {})
    }

    private fun startActiveCallListener() {
        stopActiveCallListener()
        val prefs = getSharedPreferences(prefsName, MODE_PRIVATE)
        val savedUser = prefs.getString("username", "") ?: ""
        if (savedUser.isEmpty()) return

        ensureAuthenticatedForUser(savedUser, onReady = {
            if (isFinishing || isDestroyed || isLaunchingCall) return@ensureAuthenticatedForUser

            val ref = FirebaseDatabase.getInstance(dbUrl).getReference("calls")
            val listener = object : ChildEventListener {
                override fun onChildAdded(snapshot: DataSnapshot, previousChildName: String?) {
                    handlePotentialActiveCall(snapshot, savedUser)
                }

                override fun onChildChanged(snapshot: DataSnapshot, previousChildName: String?) {
                    handlePotentialActiveCall(snapshot, savedUser)
                }

                override fun onChildRemoved(snapshot: DataSnapshot) {}
                override fun onChildMoved(snapshot: DataSnapshot, previousChildName: String?) {}
                override fun onCancelled(error: DatabaseError) {}
            }
            activeCallsRef = ref
            activeCallsListener = listener
            ref.addChildEventListener(listener)
        }, onError = {})
    }

    private fun stopActiveCallListener() {
        val ref = activeCallsRef
        val listener = activeCallsListener
        if (ref != null && listener != null) {
            ref.removeEventListener(listener)
        }
        activeCallsRef = null
        activeCallsListener = null
    }

    private fun handlePotentialActiveCall(snapshot: DataSnapshot, savedUser: String) {
        if (isLaunchingCall || isFinishing || isDestroyed) return
        val callId = snapshot.key ?: return
        val caller = snapshot.child("caller").value?.toString() ?: return
        val target = snapshot.child("target").value?.toString() ?: return
        val callType = snapshot.child("type").value?.toString() ?: "audio"
        val status = snapshot.child("status").value?.toString() ?: ""
        val createdAt = (snapshot.child("createdAt").value as? Number)?.toLong()

        if (status != "offered" && status != "ringing") return

        val ageMs = if (createdAt != null && createdAt > 0L) {
            System.currentTimeMillis() - createdAt
        } else {
            val inferred = callId.removePrefix("call_").toLongOrNull()
            if (inferred != null) System.currentTimeMillis() - inferred else 0L
        }
        if (ageMs > 90_000L) return

        val role: String
        val partner: String
        when {
            target == savedUser -> {
                role = "callee"
                partner = caller
            }
            caller == savedUser -> {
                role = "caller"
                partner = target
            }
            else -> return
        }

        isLaunchingCall = true
        stopActiveCallListener()
        CallMessagingService.cancelIncomingCallNotification(this)

        val intent = Intent(this, CallActivity::class.java).apply {
            putExtra(CallActivity.EXTRA_CALL_ID, callId)
            putExtra(CallActivity.EXTRA_CALL_TYPE, callType)
            putExtra(CallActivity.EXTRA_ROLE, role)
            putExtra(CallActivity.EXTRA_PARTNER, partner)
        }
        startActivity(intent)
    }

    private fun requestInitialPermissionsIfNeeded() {
        val prefs = getSharedPreferences(prefsName, MODE_PRIVATE)
        if (prefs.getBoolean("initial_perms_requested", false)) {
            requestBluetoothPermissionIfNeeded()
            return
        }

        val needed = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !isRuntimePermissionGranted(Manifest.permission.POST_NOTIFICATIONS)
        ) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (!isRuntimePermissionGranted(Manifest.permission.RECORD_AUDIO)) {
            needed.add(Manifest.permission.RECORD_AUDIO)
        }
        if (!isRuntimePermissionGranted(Manifest.permission.CAMERA)) {
            needed.add(Manifest.permission.CAMERA)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            !isRuntimePermissionGranted(Manifest.permission.BLUETOOTH_CONNECT)
        ) {
            needed.add(Manifest.permission.BLUETOOTH_CONNECT)
        }

        prefs.edit()
            .putBoolean("initial_perms_requested", true)
            .putBoolean("mic_asked", true)
            .putBoolean("cam_asked", true)
            .putBoolean("notif_asked", true)
            .putBoolean("bt_connect_asked", true)
            .apply()

        if (needed.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, needed.toTypedArray(), reqBatchInitial)
        } else if (!prefs.getBoolean("initial_battery_prompted", false) && !isBatteryOptimizationIgnored()) {
            prefs.edit().putBoolean("initial_battery_prompted", true).apply()
            requestIgnoreBatteryOptimizations()
        }
    }

    private fun requestBluetoothPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        if (isRuntimePermissionGranted(Manifest.permission.BLUETOOTH_CONNECT)) return
        val prefs = getSharedPreferences(prefsName, MODE_PRIVATE)
        if (prefs.getBoolean("bt_connect_asked", false)) return
        prefs.edit().putBoolean("bt_connect_asked", true).apply()
        ActivityCompat.requestPermissions(
            this,
            arrayOf(Manifest.permission.BLUETOOTH_CONNECT),
            reqBtConnect
        )
    }

    private fun updatePermissionIndicators() {
        setStatusIcon(notifPermStatusIcon, isNotificationPermissionGranted())
        setStatusIcon(batteryPermStatusIcon, isBatteryOptimizationIgnored())
        setStatusIcon(micPermStatusIcon, isRuntimePermissionGranted(Manifest.permission.RECORD_AUDIO))
        setStatusIcon(cameraPermStatusIcon, isRuntimePermissionGranted(Manifest.permission.CAMERA))
    }

    private fun setStatusIcon(iconView: TextView, granted: Boolean) {
        if (granted) {
            iconView.text = "✓"
            iconView.setTextColor(Color.parseColor("#2E7D32"))
        } else {
            iconView.text = "!"
            iconView.setTextColor(Color.parseColor("#D32F2F"))
        }
    }

    private fun isRuntimePermissionGranted(permission: String): Boolean {
        return ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
    }

    private fun isNotificationPermissionGranted(): Boolean {
        val channelEnabled = NotificationManagerCompat.from(this).areNotificationsEnabled()
        if (!channelEnabled) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return isRuntimePermissionGranted(Manifest.permission.POST_NOTIFICATIONS)
        }
        return true
    }

    private fun isBatteryOptimizationIgnored(): Boolean {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(packageName)
    }

    private fun requestOrOpenNotificationSettings() {
        val prefs = getSharedPreferences(prefsName, MODE_PRIVATE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !isRuntimePermissionGranted(Manifest.permission.POST_NOTIFICATIONS)
        ) {
            val askedBefore = prefs.getBoolean("notif_asked", false)
            if (!askedBefore || ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.POST_NOTIFICATIONS)) {
                prefs.edit().putBoolean("notif_asked", true).apply()
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), reqNotif)
                return
            }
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

    private fun requestSingleRuntimePermission(permission: String, requestCode: Int, askedPrefKey: String) {
        if (isRuntimePermissionGranted(permission)) {
            return
        }

        val prefs = getSharedPreferences(prefsName, MODE_PRIVATE)
        val askedBefore = prefs.getBoolean(askedPrefKey, false)
        if (!askedBefore || ActivityCompat.shouldShowRequestPermissionRationale(this, permission)) {
            prefs.edit().putBoolean(askedPrefKey, true).apply()
            ActivityCompat.requestPermissions(this, arrayOf(permission), requestCode)
        } else {
            openAppDetailsSettings()
        }
    }

    @SuppressLint("BatteryLife")
    private fun requestIgnoreBatteryOptimizations() {
        if (isBatteryOptimizationIgnored()) {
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
	
	private fun checkForAppUpdate() {
        val currentVersionCode = try {
            val info = packageManager.getPackageInfo(packageName, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                info.versionCode.toLong()
            }
        } catch (_: Exception) {
            return
        }

        FirebaseDatabase.getInstance(dbUrl).getReference("appUpdate").get()
            .addOnSuccessListener { snap ->
                val latestCode = (snap.child("versionCode").value as? Number)?.toLong() ?: return@addOnSuccessListener
                val latestName = snap.child("versionName").value?.toString() ?: ""
                val apkUrl = snap.child("apkUrl").value?.toString() ?: return@addOnSuccessListener

                if (latestCode > currentVersionCode && apkUrl.isNotEmpty() && !isFinishing && !isDestroyed) {
                    val label = if (latestName.isNotEmpty()) "Yeni sürüm ($latestName) mevcut." else "Yeni bir sürüm mevcut."
                    AlertDialog.Builder(this)
                        .setTitle("Güncelleme Mevcut")
                        .setMessage("$label Güncellemek ister misiniz?")
                        .setPositiveButton("Güncelle") { _, _ ->
                            downloadAndInstallApk(apkUrl)
                        }
                        .setNegativeButton("Sonra", null)
                        .show()
                }
            }
    }

    private fun downloadAndInstallApk(apkUrl: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
            Toast.makeText(this, "Lütfen bu kaynaktan uygulama yüklemeye izin verin.", Toast.LENGTH_LONG).show()
            val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
            return
        }

        Toast.makeText(this, "Güncelleme indiriliyor...", Toast.LENGTH_SHORT).show()

        Thread {
            try {
                val updatesDir = File(cacheDir, "updates").apply { mkdirs() }
                val apkFile = File(updatesDir, "update.apk")

                val connection = URL(apkUrl).openConnection() as HttpURLConnection
                connection.instanceFollowRedirects = true
                connection.connectTimeout = 15000
                connection.readTimeout = 30000
                connection.connect()

                if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                    throw Exception("HTTP ${connection.responseCode}")
                }

                connection.inputStream.use { input ->
                    apkFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
                connection.disconnect()

                runOnUiThread {
                    installApkFile(apkFile)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "İndirme hatası: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun installApkFile(apkFile: File) {
        try {
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", apkFile)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(this, "Kurulum başlatılamadı: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }
}

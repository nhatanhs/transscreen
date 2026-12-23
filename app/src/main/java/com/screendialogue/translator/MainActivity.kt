package com.screendialogue.translator

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import com.screendialogue.translator.core.OcrLanguage
import com.screendialogue.translator.core.ReadingOrder
import com.screendialogue.translator.service.FloatingTranslateService
import com.screendialogue.translator.translate.OfflineTranslator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var settings: AppSettings
    private lateinit var overlayStatus: TextView
    private lateinit var overlayButton: Button
    private lateinit var toggleButton: Button
    private lateinit var requestCounter: TextView

    private val projectionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val data = result.data
            if (result.resultCode == Activity.RESULT_OK && data != null) {
                ContextCompat.startForegroundService(
                    this,
                    FloatingTranslateService.startIntent(this, result.resultCode, data)
                )
                showRunning(true)
                // Đưa app xuống nền để thấy nút nổi và màn hình cần dịch.
                moveTaskToBack(true)
            } else {
                toast(getString(R.string.toast_capture_denied))
            }
        }

    // Không có quyền thông báo thì service vẫn chạy, chỉ không hiện thông báo.
    private val notificationLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { requestCapture() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        settings = AppSettings(this)
        applyInsets()

        overlayStatus = findViewById(R.id.overlayStatus)
        overlayButton = findViewById(R.id.overlayButton)
        toggleButton = findViewById(R.id.toggleButton)
        requestCounter = findViewById(R.id.requestCounter)

        overlayButton.setOnClickListener { openOverlaySettings() }
        toggleButton.setOnClickListener { toggleService() }

        bindSpinner(
            findViewById(R.id.languageSpinner),
            OcrLanguage.entries.map { it.displayName },
            settings.ocrLanguage.ordinal
        ) { settings.ocrLanguage = OcrLanguage.entries[it] }

        bindSpinner(
            findViewById(R.id.orderSpinner),
            ReadingOrder.entries.map { it.displayName },
            settings.readingOrder.ordinal
        ) { settings.readingOrder = ReadingOrder.entries[it] }

        bindSpinner(
            findViewById(R.id.modelSpinner),
            AppSettings.MODELS,
            AppSettings.MODELS.indexOf(settings.selectedModel)
        ) { settings.selectedModel = AppSettings.MODELS[it] }

        bindInterval()

        val apiKeys = findViewById<EditText>(R.id.apiKeysInput)
        apiKeys.setText(settings.apiKeysText)
        apiKeys.doAfterTextChanged { settings.apiKeysText = it?.toString().orEmpty() }

        val customModel = findViewById<EditText>(R.id.customModelInput)
        customModel.setText(settings.customModel)
        customModel.doAfterTextChanged { settings.customModel = it?.toString().orEmpty() }

        val offline = findViewById<SwitchCompat>(R.id.offlineSwitch)
        offline.isChecked = settings.offlineMode
        offline.setOnCheckedChangeListener { _, checked -> settings.offlineMode = checked }

        val download = findViewById<Button>(R.id.downloadModelButton)
        download.setOnClickListener { downloadOfflineModel(download) }
    }

    override fun onResume() {
        super.onResume()
        val canDraw = Settings.canDrawOverlays(this)
        overlayStatus.setText(if (canDraw) R.string.overlay_granted else R.string.overlay_missing)
        overlayButton.isEnabled = !canDraw
        requestCounter.text = getString(R.string.requests_today, settings.requestsToday())
        showRunning(FloatingTranslateService.isRunning)
    }

    private fun toggleService() {
        if (FloatingTranslateService.isRunning) {
            stopService(Intent(this, FloatingTranslateService::class.java))
            showRunning(false)
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            toast(getString(R.string.overlay_missing))
            openOverlaySettings()
            return
        }
        val needsNotificationPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (needsNotificationPermission) {
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            requestCapture()
        }
    }

    private fun requestCapture() {
        val manager = getSystemService(MediaProjectionManager::class.java)
        // Android 14+: buộc chia sẻ cả màn hình, nếu chỉ chia sẻ một app thì tọa độ sẽ lệch.
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            manager.createScreenCaptureIntent()
        }
        projectionLauncher.launch(intent)
    }

    private fun openOverlaySettings() {
        startActivity(
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
        )
    }

    private fun showRunning(running: Boolean) {
        toggleButton.setText(if (running) R.string.stop_service else R.string.start_service)
    }

    private fun bindSpinner(
        spinner: Spinner,
        labels: List<String>,
        selected: Int,
        onSelect: (Int) -> Unit
    ) {
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, labels).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        spinner.setSelection(selected.coerceAtLeast(0))
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                onSelect(position)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    private fun bindInterval() {
        val label = findViewById<TextView>(R.id.intervalLabel)
        val seekBar = findViewById<SeekBar>(R.id.intervalSeekBar)
        seekBar.max = ((MAX_INTERVAL_MS - MIN_INTERVAL_MS) / INTERVAL_STEP_MS).toInt()
        seekBar.progress = ((settings.scanIntervalMs - MIN_INTERVAL_MS) / INTERVAL_STEP_MS).toInt()
        label.text = getString(R.string.scan_interval, settings.scanIntervalMs.toInt())
        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                val value = MIN_INTERVAL_MS + progress * INTERVAL_STEP_MS
                label.text = getString(R.string.scan_interval, value.toInt())
                if (fromUser) settings.scanIntervalMs = value
            }

            override fun onStartTrackingTouch(bar: SeekBar) = Unit

            override fun onStopTrackingTouch(bar: SeekBar) = Unit
        })
    }

    private fun downloadOfflineModel(button: Button) {
        button.isEnabled = false
        toast(getString(R.string.toast_downloading))
        lifecycleScope.launch {
            val translator = OfflineTranslator()
            try {
                translator.ensureModel(settings.ocrLanguage, timeoutMs = 180_000L)
                toast(getString(R.string.toast_downloaded))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(getString(R.string.toast_download_failed, e.message.orEmpty()))
            } finally {
                translator.close()
                button.isEnabled = true
            }
        }
    }

    /** targetSdk 35 vẽ tràn viền nên phải tự chừa chỗ cho thanh hệ thống và bàn phím. */
    private fun applyInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root)) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private companion object {
        const val MIN_INTERVAL_MS = 500L
        const val MAX_INTERVAL_MS = 5_000L
        const val INTERVAL_STEP_MS = 100L
    }
}

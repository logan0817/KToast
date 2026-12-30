package com.logan.ktoastapp

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.LayoutInflater
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.toColorInt
import com.logan.ktoast.*
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Duration.Companion.milliseconds
import com.logan.ktoastapp.databinding.ActivityMainBinding
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {
    companion object {
        val TAG = "MainActivityTAG"
        private const val REQUEST_CODE_NOTIFICATIONS = 101
        private const val BACKGROUND_DEMO_DELAY_MS = 2000L
    }

    private var _binding: ActivityMainBinding? = null
    private val binding get() = _binding!!
    private var debugEnabled = false
    private val demoHandler = Handler(Looper.getMainLooper())

    // 模拟延时任务的句柄，用于测试取消
    private var delayedTask: ToastHandle? = null
    private var delayedCancelCallback: Runnable? = null
    private lateinit var pageToastScope: ToastScope

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pageToastScope = ToastScope.create(this)
        _binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.switchDebug.isChecked = debugEnabled
        setupInsets()
        setListeners()
        refreshDashboard()
    }

    override fun onResume() {
        super.onResume()
        refreshDashboard()
    }

    private fun setupInsets() {
        DemoPage.configureWindow(this, binding.root, binding.toolbar)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.title = getString(R.string.demo_toolbar_title)
    }

    private fun setListeners() {
        binding.btnStyleDemo.setOnClickListener {
            startActivity(Intent(this, StyleDemoActivity::class.java))
        }
        binding.btnComposeDemo.setOnClickListener {
            startActivity(Intent(this, ComposeToastActivity::class.java))
        }
        binding.btnLifecycleDemo.setOnClickListener {
            startActivity(Intent(this, LifecycleDemoActivity::class.java))
        }
        binding.btnBasic.setOnClickListener {
            pageToastScope.show(getString(R.string.demo_toast_basic))
            recordAction(R.string.demo_basic_toast, R.string.demo_guide_try_style)
        }

        binding.btnLong.setOnClickListener {
            pageToastScope.show(R.string.demo_toast_long) { duration = 3500.milliseconds }
            recordAction(R.string.demo_long_toast, R.string.demo_guide_try_style)
        }

        binding.btnColor.setOnClickListener {
            pageToastScope.show(R.string.demo_toast_color) {
                style { backgroundColor = 0xFF1259A2.toInt(); textColor = Color.WHITE; cornerRadiusDp = 50f }
            }
            recordAction(R.string.demo_change_color, R.string.demo_guide_try_behavior)
        }

        binding.btnIcon.setOnClickListener {
            pageToastScope.warning(R.string.demo_toast_icon) { style { icon = R.drawable.ktoast_ic_warning; iconSizeDp = 28f } }
            recordAction(R.string.demo_icon_toast, R.string.demo_guide_try_behavior)
        }

        binding.btnShape.setOnClickListener {
            pageToastScope.show(R.string.demo_toast_shape) {
                style { cornerRadiusDp = 0f; paddingHorizontalDp = 40f; paddingVerticalDp = 20f }
            }
            recordAction(R.string.demo_shape_toast, R.string.demo_guide_try_behavior)
        }

        binding.btnGravityTop.setOnClickListener {
            pageToastScope.info(R.string.demo_toast_top) { position = ToastPosition.TOP }
            recordAction(R.string.demo_top_toast, R.string.demo_guide_try_behavior)
        }

        binding.btnGravityCenter.setOnClickListener {
            pageToastScope.show(R.string.demo_toast_center) { position = ToastPosition.CENTER }
            recordAction(R.string.demo_center_toast, R.string.demo_guide_try_behavior)
        }

        binding.btnOffset.setOnClickListener {
            pageToastScope.show(R.string.demo_toast_offset) { offsetYDp = 80f; avoidIme = true }
            recordAction(R.string.demo_offset_toast, R.string.demo_guide_try_behavior)
        }

        binding.btnAnimSlow.setOnClickListener {
            val upload = pageToastScope.loading(R.string.demo_toast_slow_animation)
            for (percent in 10..100 step 10) {
                demoHandler.postDelayed({ upload.progress(percent) }, 300L + percent * 24L)
            }
            demoHandler.postDelayed({ upload.success(R.string.demo_upload_done) }, 3000L)
            recordAction(R.string.demo_slow_animation, R.string.demo_guide_try_system)
        }

        binding.btnInteractive.setOnClickListener {
            val page = pageToastScope
            page.showView(getString(R.string.demo_toast_interactive), {
                interactive = true
                group = "dismiss"
                duration = 5.seconds
            }) { context ->
                android.widget.Button(context).apply {
                    setText(R.string.demo_toast_interactive)
                    setOnClickListener { page.cancelGroup("dismiss") }
                }
            }
            recordAction(R.string.demo_interactive_toast, R.string.demo_guide_try_system)
        }

        binding.btnThread.setOnClickListener {
            val page = pageToastScope
            thread { page.info(R.string.demo_toast_thread) { delay = 500.milliseconds } }
            recordAction(R.string.demo_thread_toast, R.string.demo_guide_try_system)
        }

        binding.btnQueueMode.setOnClickListener {
            listOf(R.string.demo_toast_queue_1, R.string.demo_toast_queue_2, R.string.demo_toast_queue_3)
                .forEach { pageToastScope.show(it) { delivery = Delivery.Queue; group = "queue-demo" } }
            recordAction(R.string.demo_queue_mode, R.string.demo_guide_try_system)
        }

        binding.btnIgnoreDuplicate.setOnClickListener {
            repeat(3) {
                pageToastScope.show(R.string.demo_toast_ignore_duplicate) { delivery = Delivery.Dedupe(1500.milliseconds) }
            }
            recordAction(R.string.demo_ignore_duplicate, R.string.demo_guide_try_system)
        }

        binding.btnCustomFactory.setOnClickListener {
            showCodeContentFactoryToast()
            recordAction(R.string.demo_custom_factory_code, R.string.demo_guide_try_behavior)
        }

        binding.btnCustomFactoryXml.setOnClickListener {
            showXmlContentFactoryToast()
            recordAction(R.string.demo_custom_factory_xml, R.string.demo_guide_try_behavior)
        }

        binding.btnCancelGroup.setOnClickListener {
            val page = pageToastScope
            listOf(R.string.demo_toast_upload_queue_1, R.string.demo_toast_upload_queue_2, R.string.demo_toast_upload_queue_3)
                .forEach { page.show(it) { delivery = Delivery.Queue; group = "upload" } }
            demoHandler.postDelayed({
                page.cancelGroup("upload")
                page.info(R.string.demo_toast_cancel_group_result)
            }, 1000L)
            recordAction(R.string.demo_cancel_group, R.string.demo_guide_try_behavior)
        }

        binding.btnRequestPermission.setOnClickListener {
            if (areNotificationsEnabled()) {
                getString(R.string.demo_toast_permission_on).toast()
                recordAction(R.string.demo_action_permission_checked, R.string.demo_background_toast)
            } else {
                requestNotificationPermission(this)
                recordAction(R.string.demo_action_permission_checked, R.string.demo_guide_try_system)
            }
        }
        binding.btnBackgrounStatus.setOnClickListener {
            if (areNotificationsEnabled()) {
                pageToastScope.warning(R.string.demo_toast_background_warning)
                demoHandler.postDelayed({
                    moveTaskToBack(true)
                    demoHandler.postDelayed({
                        getString(R.string.demo_toast_background_system).toast()
                    }, BACKGROUND_DEMO_DELAY_MS)
                }, BACKGROUND_DEMO_DELAY_MS)
                recordAction(R.string.demo_action_background_demo, R.string.demo_guide_try_wrapper)
            } else {
                pageToastScope.error(R.string.demo_toast_background_permission_off)
                recordAction(R.string.demo_action_permission_checked, R.string.demo_guide_try_system)
            }
        }

        binding.btnDelayed.setOnClickListener {
            pageToastScope.show(R.string.demo_toast_delayed) { delay = 2.seconds }
            recordAction(R.string.demo_delayed_toast, R.string.demo_cancel_group)
        }

        binding.btnDelayedCancel.setOnClickListener {
            clearDelayedCancelDemo()
            val task = pageToastScope.show(R.string.demo_toast_delayed_cancel_pending) { delay = 3.seconds }
            delayedTask = task

            val callback = Runnable {
                if (delayedTask !== task) return@Runnable
                if (!task.cancel()) return@Runnable
                delayedTask = null
                delayedCancelCallback = null
                pageToastScope.success(R.string.demo_toast_delayed_cancel_success)
                recordAction(R.string.demo_delayed_cancel, R.string.demo_guide_try_system)
            }
            delayedCancelCallback = callback
            demoHandler.postDelayed(callback, 1000L)
        }

        binding.switchDebug.setOnCheckedChangeListener { _, isChecked ->
            debugEnabled = isChecked
            recordAction(
                if (isChecked) R.string.demo_action_debug_toggle_on else R.string.demo_action_debug_toggle_off,
                if (areNotificationsEnabled()) R.string.demo_guide_try_wrapper else R.string.demo_guide_try_system
            )
        }

        binding.btnDebugShow.setOnClickListener {
            if (debugEnabled) pageToastScope.info(R.string.demo_toast_debug)
            recordAction(R.string.demo_debug_show, R.string.demo_guide_try_wrapper)
        }

        binding.btnJava.setOnClickListener {
            JavaDemo.show(pageToastScope)
            recordAction(R.string.demo_java_usage, R.string.demo_guide_try_wrapper)
        }

        binding.btnAppExtSuccess.setOnClickListener {
            pageToastScope.success(R.string.demo_toast_app_success)
            recordAction(R.string.demo_app_success, R.string.demo_guide_try_wrapper)
        }
        binding.btnAppExtError.setOnClickListener {
            pageToastScope.error(R.string.demo_toast_app_error)
            recordAction(R.string.demo_app_error, R.string.demo_guide_try_wrapper)
        }
        binding.btnAppExtWarning.setOnClickListener {
            pageToastScope.warning(R.string.demo_toast_app_warning)
            recordAction(R.string.demo_app_warning, R.string.demo_guide_try_wrapper)
        }
        binding.btnCancelAll.setOnClickListener {
            clearDelayedCancelDemo()
            pageToastScope.cancelAll()
            KToast.cancelAll()
            demoHandler.removeCallbacksAndMessages(null)
            recordAction(R.string.demo_action_cancel_all, R.string.demo_guide_try_smoke)
        }
    }

    override fun onDestroy() {
        pageToastScope.close()
        clearDelayedCancelDemo()
        demoHandler.removeCallbacksAndMessages(null)
        _binding = null
        super.onDestroy()
    }

    private fun clearDelayedCancelDemo() {
        delayedCancelCallback?.let(demoHandler::removeCallbacks)
        delayedCancelCallback = null
        delayedTask?.cancel()
        delayedTask = null
    }

    private fun showCodeContentFactoryToast() {
        val message = getString(R.string.demo_toast_custom_factory_code)
        pageToastScope.showView(getString(R.string.demo_toast_custom_factory_code_desc)) { context ->
            val density = context.resources.displayMetrics.density
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = GradientDrawable().apply {
                    setColor(0xFF232B38.toInt())
                    cornerRadius = 20f * density
                    setStroke(density.toInt(), Color.WHITE)
                }
                setPadding(
                    (20 * density).toInt(),
                    (14 * density).toInt(),
                    (20 * density).toInt(),
                    (14 * density).toInt()
                )
                addView(TextView(context).apply {
                    text = context.getString(R.string.demo_toast_custom_factory_code_title)
                    textSize = 12f
                    setTextColor("#FFE082".toColorInt())
                })
                addView(TextView(context).apply {
                    text = message
                    textSize = 15f
                    setTextColor(Color.WHITE)
                })
            }
        }
    }

    private fun showXmlContentFactoryToast() {
        val message = getString(R.string.demo_toast_custom_factory_xml)
        pageToastScope.showView(getString(R.string.demo_toast_custom_factory_xml_desc)) { context ->
            LayoutInflater.from(context)
                .inflate(R.layout.view_demo_toast_content, FrameLayout(context), false)
                .apply {
                    backgroundTintList = ColorStateList.valueOf(0xFF232B38.toInt())
                    findViewById<TextView>(R.id.tvToastTitle).apply {
                        text = context.getString(R.string.demo_toast_custom_factory_xml_title)
                    }
                    findViewById<TextView>(R.id.tvToastMessage).apply {
                        text = message
                        textSize = 15f
                        setTextColor(Color.WHITE)
                    }
                }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_CODE_NOTIFICATIONS) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                getString(R.string.demo_toast_permission_granted).toast()
                recordAction(R.string.demo_action_permission_checked, R.string.demo_background_toast)
            } else {
                getString(R.string.demo_toast_permission_denied).toast()
                recordAction(R.string.demo_action_permission_checked, R.string.demo_guide_try_system)
            }
        }
    }

    /**
     * 检查通知权限是否开启
     */
    private fun areNotificationsEnabled(): Boolean {
        val manager = NotificationManagerCompat.from(this)
        return manager.areNotificationsEnabled()
    }

    /**
     * 申请通知权限
     * @param activity 上下文
     * @param requestCode 请求码
     */
    private fun requestNotificationPermission(
        activity: Activity,
        requestCode: Int = REQUEST_CODE_NOTIFICATIONS
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Android 13+ 运行时权限申请
            if (ContextCompat.checkSelfPermission(activity, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(
                    activity,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    requestCode
                )
            }
        } else {
            // Android 13 以下，如果权限被关了，只能引导用户去设置页开启
            if (!areNotificationsEnabled()) {
                openNotificationSettings(activity)
            }
        }
    }

    /**
     * 引导用户跳转到系统设置里的通知开关页面
     */
    private fun openNotificationSettings(context: Context) {
        val intent = Intent().apply {
            when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.O -> {
                    action = Settings.ACTION_APP_NOTIFICATION_SETTINGS
                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                }
                else -> {
                    action = "android.settings.APP_NOTIFICATION_SETTINGS"
                    putExtra("app_package", context.packageName)
                    putExtra("app_uid", context.applicationInfo.uid)
                }
            }
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        context.startActivity(intent)
    }

    private fun refreshDashboard() {
        val permissionEnabled = areNotificationsEnabled()
        renderDashboard(
            permissionEnabled = permissionEnabled,
            debugEnabled = debugEnabled,
            lastActionRes = R.string.demo_status_idle,
            guideRes = if (permissionEnabled) R.string.demo_status_guide_default else R.string.demo_guide_try_system
        )
    }

    private fun recordAction(actionRes: Int, guideRes: Int) {
        renderDashboard(
            permissionEnabled = areNotificationsEnabled(),
            debugEnabled = debugEnabled,
            lastActionRes = actionRes,
            guideRes = guideRes
        )
    }

    private fun renderDashboard(
        permissionEnabled: Boolean,
        debugEnabled: Boolean,
        lastActionRes: Int,
        guideRes: Int
    ) {
        binding.homeHero.tvStatusPermission.text = getString(
            R.string.demo_status_permission_template,
            getString(if (permissionEnabled) R.string.demo_status_permission_on else R.string.demo_status_permission_off)
        )
        binding.homeHero.tvStatusDebug.text = getString(
            R.string.demo_status_debug_template,
            getString(if (debugEnabled) R.string.demo_status_debug_on else R.string.demo_status_debug_off)
        )
        binding.homeHero.tvLastAction.text = getString(
            R.string.demo_status_action_template,
            getString(lastActionRes)
        )
        binding.homeHero.tvStatusGuide.text = getString(
            R.string.demo_status_guide_template,
            getString(guideRes)
        )
        tintStatusChip(
            binding.homeHero.tvStatusPermission,
            if (permissionEnabled) R.color.demo_success else R.color.demo_warning
        )
        tintStatusChip(
            binding.homeHero.tvStatusDebug,
            if (debugEnabled) R.color.demo_primary_action else R.color.demo_status_neutral
        )
    }

    private fun tintStatusChip(view: TextView, colorRes: Int) {
        view.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, colorRes))
    }
}

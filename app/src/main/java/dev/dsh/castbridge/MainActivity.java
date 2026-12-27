package dev.dsh.castbridge;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.PackageInfo;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.drawable.GradientDrawable;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputFilter;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

public final class MainActivity extends Activity {
    private static final int REQ_PROJECTION = 1001;
    private static final int REQ_PERMISSIONS = 1002;

    private static final int COLOR_BG = 0xFF0E1318;
    private static final int COLOR_PANEL = 0xFF151F28;
    private static final int COLOR_TEXT = 0xFFFFFFFF;
    private static final int COLOR_MUTED = 0xFF9FB3C8;
    private static final int COLOR_ACCENT = 0xFF38D6B0;

    private boolean isTv;
    private Handler ui;
    private SharedPreferences prefs;
    private TextView statusView;
    private TextView detailView;
    private TextView addressView;
    private ProgressBar levelView;
    private Button primaryButton;
    private Button tvExitButton;
    private EditText hostEdit;
    private EditText portEdit;
    private CheckBox rootModeBox;
    private CheckBox autoStartBox;
    private RadioGroup audioScopeGroup;
    private RadioButton audioMediaButton;
    private RadioButton audioAllButton;
    private boolean syncingOptions;
    private boolean autoRootChecking;
    private boolean rootStartChecking;
    private boolean pendingStart;
    private int ticks;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            updateUi();
            ui.postDelayed(this, 250);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ui = new Handler(Looper.getMainLooper());
        prefs = getSharedPreferences("settings", MODE_PRIVATE);

        int mode = getResources().getConfiguration().uiMode & Configuration.UI_MODE_TYPE_MASK;
        isTv = mode == Configuration.UI_MODE_TYPE_TELEVISION
                || getPackageManager().hasSystemFeature("android.hardware.type.television");
        if (getIntent() != null) {
            // Debug/testing escape hatch for TV boxes that do not report television UI mode.
            isTv = isTv || getIntent().getBooleanExtra("force_tv", false);
        }

        getWindow().setStatusBarColor(COLOR_BG);
        getWindow().setNavigationBarColor(COLOR_BG);
        if (isTv) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }

        setContentView(buildUi());
        if (!isTv) initPhoneOptions();
        if (isTv) {
            if (tvExitButton != null) tvExitButton.requestFocus();
            if (!BridgeState.receiverRunning) startReceiver();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!isTv) {
            syncPhoneOptions();
            ensureMonitorStarted();
        }
        ui.removeCallbacks(ticker);
        updateUi();
        ui.postDelayed(ticker, 250);
    }

    @Override
    protected void onPause() {
        ui.removeCallbacks(ticker);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacks(ticker);
        super.onDestroy();
    }

    private View buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(COLOR_BG);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int horizontal = dp(isTv ? 96 : 28);
        root.setPadding(horizontal, dp(isTv ? 34 : 28), horizontal, dp(28));
        scroll.addView(root, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(text("投屏补音", isTv ? 34 : 27, COLOR_TEXT, true));
        TextView versionView = text((isTv ? "电视端" : "手机端")
                        + " · v" + versionLabel(),
                isTv ? 16 : 13, COLOR_MUTED, false);
        addView(root, versionView, 2);

        String intro = isTv
                ? "在电视端播放手机声音，画面仍走系统投屏。"
                : "把手机声音送到电视，画面仍走系统投屏。\n"
                + "手机和电视需在同一 Wi-Fi。";
        TextView introView = text(intro, isTv ? 17 : 15, COLOR_MUTED, false);
        introView.setLineSpacing(0, 1.15f);
        addView(root, introView, 10);

        statusView = text("准备中…", isTv ? 24 : 20, COLOR_ACCENT, true);
        addView(root, statusView, 20);

        levelView = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        levelView.setMax(1000);
        levelView.setProgressTintList(ColorStateList.valueOf(COLOR_ACCENT));
        levelView.setProgressBackgroundTintList(ColorStateList.valueOf(0xFF243441));
        levelView.setFocusable(false);
        LinearLayout.LayoutParams levelLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(12));
        levelLp.topMargin = dp(10);
        root.addView(levelView, levelLp);

        detailView = text("", isTv ? 15 : 13, COLOR_MUTED, false);
        detailView.setLineSpacing(0, 1.12f);
        addView(root, detailView, 8);

        if (isTv) {
            addressView = text("", isTv ? 15 : 13, COLOR_MUTED, false);
            addressView.setLineSpacing(0, 1.12f);
            GradientDrawable panel = new GradientDrawable();
            panel.setColor(COLOR_PANEL);
            panel.setCornerRadius(dp(14));
            addressView.setBackground(panel);
            addressView.setPadding(dp(16), dp(14), dp(16), dp(14));
            addView(root, addressView, 16);

            tvExitButton = button("后台接收，返回投屏");
            tvExitButton.setOnClickListener(v -> {
                if (!BridgeState.receiverRunning) startReceiver();
                finish();
            });
            addView(root, tvExitButton, 18);

            Button toneButton = button("测试电视喇叭");
            toneButton.setOnClickListener(v -> ToneTest.play(this));
            addView(root, toneButton, 10);

            primaryButton = button("开始接收");
            primaryButton.setOnClickListener(v -> toggleReceiver());
            addView(root, primaryButton, 10);

            TextView note = text(
                    "先开始接收，再在手机端补音；按 Home 后仍继续接收。\n"
                            + "只补声音，画面由系统投屏显示；开机/更新后会自动接收，"
                            + "若未启动，打开一次本 App 即可。",
                    isTv ? 14 : 13, COLOR_MUTED, false);
            note.setLineSpacing(0, 1.15f);
            addView(root, note, 16);
        } else {
            TextView hostLabel = text("电视 IP", 12, COLOR_MUTED, false);
            TextView portLabel = text("端口", 12, COLOR_MUTED, false);
            hostEdit = editText(prefs.getString("host", "192.168.4.123"), "例如 192.168.4.123",
                    InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI
                            | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, 64);
            portEdit = editText(String.valueOf(prefs.getInt("port", Protocol.DEFAULT_PORT)),
                    String.valueOf(Protocol.DEFAULT_PORT), InputType.TYPE_CLASS_NUMBER, 5);

            LinearLayout fields = new LinearLayout(this);
            fields.setOrientation(LinearLayout.HORIZONTAL);

            LinearLayout hostCol = new LinearLayout(this);
            hostCol.setOrientation(LinearLayout.VERTICAL);
            hostCol.addView(hostLabel);
            hostCol.addView(hostEdit, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            fields.addView(hostCol,
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            LinearLayout portCol = new LinearLayout(this);
            portCol.setOrientation(LinearLayout.VERTICAL);
            portCol.addView(portLabel);
            portCol.addView(portEdit, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout.LayoutParams portLp = new LinearLayout.LayoutParams(dp(92),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            portLp.leftMargin = dp(12);
            fields.addView(portCol, portLp);

            addView(root, fields, 16);

            primaryButton = button("开始补音");
            primaryButton.setOnClickListener(v -> toggleSender());
            addView(root, primaryButton, 18);

            TextView scopeTitle = text("声音范围", 14, COLOR_ACCENT, true);
            addView(root, scopeTitle, 18);
            audioMediaButton = radioButton("只推视频/媒体声音");
            audioMediaButton.setId(View.generateViewId());
            audioAllButton = radioButton("推送全部声音（含通知、闹钟、提示音等）");
            audioAllButton.setId(View.generateViewId());
            audioScopeGroup = new RadioGroup(this);
            audioScopeGroup.setOrientation(RadioGroup.VERTICAL);
            audioScopeGroup.addView(audioMediaButton);
            audioScopeGroup.addView(audioAllButton);
            addView(root, audioScopeGroup, 4);
            TextView scopeNote = text(
                    "视频：只推媒体/游戏声；全部：再包含通知、闹钟、提示音等。\n"
                            + "切换后需重新开始补音；通话等受系统限制的音频无法采集。",
                    13, COLOR_MUTED, false);
            scopeNote.setLineSpacing(0, 1.12f);
            addView(root, scopeNote, 4);

            TextView optionTitle = text("自动化（手机端）", 14, COLOR_ACCENT, true);
            addView(root, optionTitle, 18);
            rootModeBox = checkBox("Root 模式：有 root 绕过授权，无 root 用普通模式");
            addView(root, rootModeBox, 8);
            autoStartBox = checkBox("投屏后自动补音（需 Root 可用）");
            addView(root, autoStartBox, 8);
            TextView optionNote = text(
                    "Root 可用时点“开始补音”会走直采，不弹授权；无 root 自动走普通模式。\n"
                            + "自动补音需 Root 且 App 保持后台运行；投屏断开后自动停止。",
                    13, COLOR_MUTED, false);
            optionNote.setLineSpacing(0, 1.12f);
            addView(root, optionNote, 8);

            TextView note = text(
                    "先投屏，再开始补音；先补音再投屏会被系统停掉。\n"
                            + "普通模式需允许录音和录制/投射（只采集声音，画面仍走系统投屏）；"
                            + "部分 App 禁止内录或受 DRM 保护时无声。",
                    13, COLOR_MUTED, false);
            note.setLineSpacing(0, 1.15f);
            addView(root, note, 16);

            TextView tip = text(
                    "电视 IP 以电视端界面显示为准；优先填写 wlan0 地址。",
                    13, COLOR_MUTED, false);
            tip.setLineSpacing(0, 1.15f);
            addView(root, tip, 12);
        }
        return scroll;
    }

    private void initPhoneOptions() {
        audioScopeGroup.setOnCheckedChangeListener((group, checkedId) -> {
            if (syncingOptions) return;
            boolean all = checkedId == audioAllButton.getId();
            prefs.edit().putBoolean("audio_all_sounds", all).apply();
            BridgeState.message = all
                    ? "声音范围：推送全部声音" : "声音范围：只推视频/媒体声音";
            if (BridgeState.senderRunning) {
                android.widget.Toast.makeText(this,
                        "声音范围已保存，重新开始补音后生效",
                        android.widget.Toast.LENGTH_SHORT).show();
            }
            updateUi();
        });
        rootModeBox.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (syncingOptions) return;
            boolean current = prefs.getBoolean("root_mode", false);
            if (isChecked == current) return;
            prefs.edit().putBoolean("root_mode", isChecked).apply();
            if (!isChecked) {
                autoStartBox.setEnabled(false);
                if (autoStartBox.isChecked()) autoStartBox.setChecked(false);
                if (BridgeState.rootSenderRunning) {
                    startService(new Intent(this, BridgeService.class)
                            .setAction(BridgeService.ACTION_STOP));
                }
                BridgeState.error = "";
                BridgeState.message = "Root 模式已关闭：使用普通 MediaProjection 模式";
            } else {
                autoStartBox.setEnabled(true);
                BridgeState.error = "";
                BridgeState.message =
                        "Root 模式已开启：有 root 时绕过录制/投射授权，无 root 时自动普通模式";
            }
            updateUi();
        });
        autoStartBox.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (syncingOptions) return;
            boolean current = prefs.getBoolean("auto_start_on_cast", false);
            if (isChecked == current) return;
            if (isChecked) {
                if (!prefs.getBoolean("root_mode", false)) {
                    syncPhoneOptions();
                    markError("请先开启 Root 模式；投屏后自动补音依赖 root 采集");
                    return;
                }
                if (autoRootChecking) return;
                autoRootChecking = true;
                autoStartBox.setEnabled(false);
                BridgeState.error = "";
                BridgeState.message = "正在检查 root 是否可用于自动补音…";
                updateUi();
                final String pkg = getPackageName();
                new Thread(() -> {
                    boolean ok = RootHelper.isRootUsable();
                    if (ok) RootHelper.grantNotificationPermission(pkg);
                    runOnUiThread(() -> {
                        autoRootChecking = false;
                        if (isFinishing() || isDestroyed()) return;
                        boolean rootPref = prefs.getBoolean("root_mode", false);
                        if (!rootPref) {
                            syncPhoneOptions();
                            updateUi();
                            return;
                        }
                        if (ok && autoStartBox.isChecked()) {
                            prefs.edit().putBoolean("auto_start_on_cast", true).apply();
                            BridgeState.error = "";
                            BridgeState.message = "投屏自动补音已开启（检测到 root）";
                            if (!ensureMonitorStarted()) {
                                prefs.edit().putBoolean("auto_start_on_cast", false).apply();
                                markError("无法启动投屏监听前台服务");
                            }
                        } else {
                            prefs.edit().putBoolean("auto_start_on_cast", false).apply();
                            markError("未检测到可用 root：投屏自动补音需要 root；"
                                    + "无 root 请手动点“开始补音”（普通模式）");
                        }
                        syncPhoneOptions();
                        updateUi();
                    });
                }, "CastBridge-AutoRootCheck").start();
                return;
            } else {
                prefs.edit().putBoolean("auto_start_on_cast", false).apply();
                stopService(new Intent(this, CastMonitorService.class));
                BridgeState.message = "已关闭投屏自动补音";
            }
            updateUi();
        });
        syncPhoneOptions();
    }

    private void syncPhoneOptions() {
        if (rootModeBox == null || autoStartBox == null || syncingOptions) return;
        syncingOptions = true;
        boolean root = prefs.getBoolean("root_mode", false);
        boolean auto = prefs.getBoolean("auto_start_on_cast", false);
        if (auto && !root) {
            prefs.edit().putBoolean("auto_start_on_cast", false).apply();
            stopService(new Intent(this, CastMonitorService.class));
            auto = false;
        }
        rootModeBox.setChecked(root);
        rootModeBox.setEnabled(true);
        if (!autoRootChecking) {
            autoStartBox.setChecked(auto);
            autoStartBox.setEnabled(root);
        }
        if (audioScopeGroup != null) {
            boolean all = prefs.getBoolean("audio_all_sounds", false);
            audioScopeGroup.check(all ? audioAllButton.getId() : audioMediaButton.getId());
        }
        syncingOptions = false;
    }

    private boolean ensureMonitorStarted() {
        if (isTv) return true;
        if (!prefs.getBoolean("auto_start_on_cast", false)
                || !prefs.getBoolean("root_mode", false)) {
            return true;
        }
        if (BridgeState.monitorRunning) return true;
        try {
            Intent monitor = new Intent(this, CastMonitorService.class)
                    .setAction(CastMonitorService.ACTION_START_MONITOR);
            startForegroundService(monitor);
            return true;
        } catch (Exception e) {
            BridgeState.error = "无法启动投屏监听前台服务: " + e.getClass().getSimpleName();
            BridgeState.message = BridgeState.error;
            android.util.Log.w("CastBridge", "cast monitor start failed", e);
            return false;
        }
    }

    private void toggleSender() {
        if (BridgeState.senderRunning) {
            stopBridge();
            return;
        }
        if (rootStartChecking) return;
        String host = hostEdit.getText().toString().trim();
        int port;
        try {
            port = Integer.parseInt(portEdit.getText().toString().trim());
        } catch (Exception e) {
            port = -1;
        }
        if (host.isEmpty() || host.contains(" ") || port < 1 || port > 65535) {
            markError("请填写正确的电视 IP 和端口");
            updateUi();
            return;
        }
        prefs.edit().putString("host", host).putInt("port", port).apply();

        if (!prefs.getBoolean("root_mode", false)) {
            startNormalSenderFlow();
            return;
        }

        rootStartChecking = true;
        BridgeState.error = "";
        BridgeState.message = "正在检测 root…";
        updateUi();
        final String targetHost = host;
        final int targetPort = port;
        final String pkg = getPackageName();
        new Thread(() -> {
            boolean ok = RootHelper.isRootUsable();
            if (ok) RootHelper.grantNotificationPermission(pkg);
            runOnUiThread(() -> {
                rootStartChecking = false;
                if (isFinishing() || isDestroyed()) return;
                if (ok && prefs.getBoolean("root_mode", false)) {
                    startRootSender(targetHost, targetPort);
                } else {
                    BridgeState.error = "";
                    BridgeState.message = ok
                            ? "Root 模式已关闭，使用普通 MediaProjection 模式"
                            : "未检测到 root，自动改用普通 MediaProjection 模式";
                    startNormalSenderFlow();
                }
                updateUi();
            });
        }, "CastBridge-StartRootCheck").start();
    }

    private void startRootSender(String host, int port) {
        Intent service = new Intent(this, BridgeService.class)
                .setAction(BridgeService.ACTION_START_ROOT_SENDER)
                .putExtra(BridgeService.EXTRA_HOST, host)
                .putExtra(BridgeService.EXTRA_PORT, port);
        try {
            startForegroundService(service);
            BridgeState.error = "";
            BridgeState.message = "Root 模式：正在启动采集…";
        } catch (Exception e) {
            markError("无法启动 Root 采集: " + e.getClass().getSimpleName());
        }
    }

    private void startNormalSenderFlow() {
        List<String> missing = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.RECORD_AUDIO);
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (!missing.isEmpty()) {
            pendingStart = true;
            requestPermissions(missing.toArray(new String[0]), REQ_PERMISSIONS);
            return;
        }
        launchProjection();
    }

    private void launchProjection() {
        try {
            MediaProjectionManager manager =
                    (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
            startActivityForResult(manager.createScreenCaptureIntent(), REQ_PROJECTION);
        } catch (Exception e) {
            markError("无法打开系统录制授权: " + e.getClass().getSimpleName());
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_PERMISSIONS || !pendingStart) return;
        pendingStart = false;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED) {
            launchProjection();
        } else {
            markError("没有录音权限，无法采集手机媒体声音");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_PROJECTION) return;
        if (resultCode != RESULT_OK || data == null) {
            markError("已取消屏幕录制授权");
            return;
        }
        int port;
        try {
            port = Integer.parseInt(portEdit.getText().toString().trim());
        } catch (Exception e) {
            markError("端口不正确");
            return;
        }
        String host = hostEdit.getText().toString().trim();
        prefs.edit().putString("host", host).putInt("port", port).apply();
        Intent service = new Intent(this, BridgeService.class)
                .setAction(BridgeService.ACTION_START_SENDER)
                .putExtra(BridgeService.EXTRA_RESULT_CODE, resultCode)
                .putExtra(BridgeService.EXTRA_RESULT_DATA, data)
                .putExtra(BridgeService.EXTRA_HOST, host)
                .putExtra(BridgeService.EXTRA_PORT, port);
        startForegroundService(service);
        BridgeState.error = "";
        BridgeState.message = "正在启动补音…";
        updateUi();
    }

    private void toggleReceiver() {
        if (BridgeState.receiverRunning) {
            stopBridge();
        } else {
            startReceiver();
        }
    }

    private void startReceiver() {
        if (BridgeState.receiverRunning) return;
        Intent service = new Intent(this, BridgeService.class)
                .setAction(BridgeService.ACTION_START_RECEIVER)
                .putExtra(BridgeService.EXTRA_PORT, Protocol.DEFAULT_PORT);
        startForegroundService(service);
    }

    private void stopBridge() {
        BridgeState.error = "";
        BridgeState.message = "正在停止…";
        startService(new Intent(this, BridgeService.class)
                .setAction(BridgeService.ACTION_STOP));
        updateUi();
    }

    private void markError(String message) {
        BridgeState.error = message;
        BridgeState.message = message;
    }

    private void updateUi() {
        if (statusView == null) return;
        int level = Math.round(BridgeState.level * 1000f);
        levelView.setProgress(Math.max(0, Math.min(1000, level)));

        if (isTv) {
            boolean running = BridgeState.receiverRunning;
            boolean playing = BridgeState.receiverPlaying;
            primaryButton.setText(running ? "停止接收" : "开始接收");
            if (running && playing) {
                statusView.setText("正在播放手机声音");
            } else if (running) {
                statusView.setText("等待手机发送");
            } else {
                String error = BridgeState.error;
                statusView.setText(error != null && !error.isEmpty()
                        ? "状态：" + error
                        : (BridgeState.message == null || BridgeState.message.isEmpty()
                        ? "未运行" : "状态：" + BridgeState.message));
            }
            StringBuilder details = new StringBuilder();
            details.append("监听端口 ").append(Protocol.DEFAULT_PORT)
                    .append(" · 已收包 ").append(BridgeState.receivedPackets)
                    .append(" · 丢失/缺口 ").append(BridgeState.lostPackets);
            if (BridgeState.sampleRate > 0) {
                details.append("\n采集 ").append(BridgeState.sampleRate).append(" Hz / ")
                        .append(BridgeState.channels).append(" 声道");
            }
            detailView.setText(details.toString());

            if ((ticks++ % 8) == 0 || addressView.getText().length() == 0) {
                addressView.setText("手机端填写的电视 IP（优先 wlan0）：\n"
                        + NetUtils.localIpv4Summary()
                        + "\n端口：" + Protocol.DEFAULT_PORT);
            }
        } else {
            boolean running = BridgeState.senderRunning;
            primaryButton.setText(running ? "停止补音" : "开始补音");
            if (running) {
                statusView.setText(BridgeState.rootSenderRunning
                        ? "Root 模式正在把手机声音送到电视"
                        : "正在把手机声音送到电视");
            } else {
                String error = BridgeState.error;
                if (rootStartChecking) {
                    statusView.setText("正在检测 root…");
                } else if (autoRootChecking) {
                    statusView.setText("正在检查 root 是否可用于自动补音…");
                } else if (error != null && !error.isEmpty()) {
                    statusView.setText("状态：" + error);
                } else if (prefs.getBoolean("auto_start_on_cast", false)
                        && BridgeState.monitorRunning) {
                    statusView.setText("等待投屏连接，连上后自动开始补音");
                } else if (prefs.getBoolean("auto_start_on_cast", false)) {
                    statusView.setText("自动补音监听启动中…");
                } else {
                    statusView.setText(BridgeState.message == null
                            || BridgeState.message.isEmpty()
                            ? "未开始补音" : "状态：" + BridgeState.message);
                }
            }
            if (running) {
                double mb = BridgeState.sentBytes / (1024.0 * 1024.0);
                detailView.setText("目标 " + BridgeState.senderTarget
                        + "\n已发送 " + BridgeState.sentPackets + " 包 / "
                        + String.format(java.util.Locale.US, "%.2f", mb) + " MB"
                        + (BridgeState.sampleRate > 0
                        ? " · 采集 " + BridgeState.sampleRate + " Hz" : ""));
            } else {
                boolean root = prefs.getBoolean("root_mode", false);
                boolean armed = prefs.getBoolean("auto_start_on_cast", false);
                boolean allSounds = prefs.getBoolean("audio_all_sounds", false);
                detailView.setText("Root 模式：" + (root ? "开" : "关")
                        + " · 声音范围：" + (allSounds ? "全部声音" : "视频/媒体")
                        + " · 投屏自动补音：" + (armed
                        ? (BridgeState.monitorRunning ? "监听中" : "启动中") : "关"));
            }
        }
    }

    private String versionLabel() {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            return info.versionName + " (" + info.getLongVersionCode() + ")";
        } catch (Exception e) {
            return "?";
        }
    }

    private TextView text(String value, float sp, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        view.setTextColor(color);
        if (bold) view.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        return view;
    }

    private EditText editText(String value, String hint, int inputType, int maxLength) {
        EditText view = new EditText(this);
        view.setSingleLine(true);
        view.setInputType(inputType);
        view.setFilters(new InputFilter[]{new InputFilter.LengthFilter(maxLength)});
        view.setHint(hint);
        view.setText(value);
        view.setHintTextColor(COLOR_MUTED);
        view.setTextColor(COLOR_TEXT);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, isTv ? 18 : 17);
        view.setPadding(0, dp(8), 0, dp(8));
        return view;
    }

    private Button button(String label) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, isTv ? 19 : 17);
        button.setMinHeight(dp(isTv ? 58 : 52));
        button.setGravity(Gravity.CENTER);
        return button;
    }

    private CheckBox checkBox(String label) {
        CheckBox box = new CheckBox(this);
        box.setText(label);
        box.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        box.setTextColor(COLOR_TEXT);
        box.setButtonTintList(ColorStateList.valueOf(COLOR_ACCENT));
        box.setPadding(0, dp(2), 0, dp(2));
        return box;
    }

    private RadioButton radioButton(String label) {
        RadioButton button = new RadioButton(this);
        button.setText(label);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        button.setTextColor(COLOR_TEXT);
        button.setButtonTintList(ColorStateList.valueOf(COLOR_ACCENT));
        button.setPadding(0, dp(2), 0, dp(2));
        return button;
    }

    private void addView(LinearLayout parent, View child, int topMarginDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(topMarginDp);
        parent.addView(child, lp);
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                getResources().getDisplayMetrics()));
    }
}

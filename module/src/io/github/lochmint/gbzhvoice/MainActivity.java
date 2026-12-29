package io.github.lochmint.gbzhvoice;

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 模块状态页和 Gboard 测试输入框。 */
public final class MainActivity extends Activity {

    private static final String GBOARD = "com.google.android.inputmethod.latin";
    private static final String CACHE_FILE_NAME = "gboard_profile_cache.properties";

    // 状态卡片配色：浅底深字，不随系统浅色/深色主题变化，保证对比度。
    private static final int ERROR_BG = Color.parseColor("#FDECEA");
    private static final int ERROR_BORDER = Color.parseColor("#D93025");
    private static final int ERROR_TEXT = Color.parseColor("#7A1712");
    private static final int OK_BG = Color.parseColor("#E6F4EA");
    private static final int OK_BORDER = Color.parseColor("#1E8E3E");
    private static final int OK_TEXT = Color.parseColor("#135224");
    private static final int INFO_BG = Color.parseColor("#E8F0FE");
    private static final int INFO_BORDER = Color.parseColor("#1A73E8");
    private static final int INFO_TEXT = Color.parseColor("#174EA6");

    private final ExecutorService resolverExecutor = Executors.newSingleThreadExecutor();
    private int scanGeneration = 0;

    private TextView versionWarning;
    private TextView status;
    private Button permissionButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // 软键盘弹出时缩小窗口，配合 ScrollView 保证内容可滚动查看
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(56, 96, 56, 56);

        TextView title = new TextView(this);
        title.setText("Gboard 增强");
        title.setTextSize(22);
        root.addView(title);

        versionWarning = new TextView(this);
        versionWarning.setTextSize(14);
        versionWarning.setLineSpacing(0, 1.15f);
        int pad = dp(14);
        versionWarning.setPadding(pad, dp(12), pad, dp(12));
        versionWarning.setVisibility(View.GONE);
        LinearLayout.LayoutParams warningLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        warningLp.topMargin = dp(16);
        root.addView(versionWarning, warningLp);

        status = new TextView(this);
        status.setTextSize(14);
        status.setPadding(0, 24, 0, 32);
        root.addView(status);

        // 方便在真机上直接验证输入法效果
        android.widget.EditText box = new android.widget.EditText(this);
        box.setHint("在这里试打字 / 试语音");
        box.setTextSize(16);
        root.addView(box, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        box.requestFocus();
        final android.widget.EditText boxRef = box;
        box.postDelayed(new Runnable() {
            @Override
            public void run() {
                try {
                    android.view.inputmethod.InputMethodManager imm =
                            (android.view.inputmethod.InputMethodManager)
                                    getSystemService(INPUT_METHOD_SERVICE);
                    imm.showSoftInput(boxRef, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
                } catch (Throwable ignored) {
                }
            }
        }, 300);

        permissionButton = button("授予 Gboard 麦克风权限", view -> requestGboardMicPermission());
        root.addView(permissionButton);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        setContentView(scroll);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    @Override
    protected void onDestroy() {
        resolverExecutor.shutdownNow();
        super.onDestroy();
    }

    /** 返回 Gboard 的 PackageInfo；未安装或查询失败时返回 null。 */
    private PackageInfo getGboardPackageInfo() {
        try {
            return getPackageManager().getPackageInfo(GBOARD, 0);
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    @SuppressWarnings("deprecation")
    private static long getVersionCode(PackageInfo info) {
        if (Build.VERSION.SDK_INT >= 28) {
            return info.getLongVersionCode();
        }
        return info.versionCode;
    }

    private boolean hasGboardMic() {
        return getPackageManager().checkPermission(Manifest.permission.RECORD_AUDIO, GBOARD)
                == PackageManager.PERMISSION_GRANTED;
    }

    private Button button(String text, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        b.setOnClickListener(l);
        return b;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void requestGboardMicPermission() {
        Intent intent = new Intent(GboardTweaks.ACTION_REQUEST_MIC);
        intent.setPackage(GBOARD);
        try {
            sendOrderedBroadcast(intent, null, new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent resultIntent) {
                    if (getResultCode() == Activity.RESULT_OK) {
                        return;
                    }
                    openGboardPermissionFallback();
                }
            }, null, Activity.RESULT_CANCELED, null, null);
        } catch (RuntimeException e) {
            openGboardPermissionFallback();
        }
    }

    private void openGboardPermissionFallback() {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        Toast.makeText(this, "请先在 LSPosed 中启用本模块并重启 Gboard",
                Toast.LENGTH_LONG).show();
        try {
            Intent miui = new Intent("miui.intent.action.APP_PERM_EDITOR");
            miui.putExtra("extra_pkgname", GBOARD);
            startActivity(miui);
            return;
        } catch (RuntimeException ignored) {
        }
        try {
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + GBOARD));
            startActivity(intent);
        } catch (RuntimeException e) {
            Toast.makeText(this, "无法打开 Gboard 设置，请手动前往系统设置授予麦克风权限",
                    Toast.LENGTH_LONG).show();
        }
    }

    private void showCard(String text, int bg, int border, int fg) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setCornerRadius(dp(12));
        d.setColor(bg);
        d.setStroke(dp(2), border);
        versionWarning.setBackground(d);
        versionWarning.setTextColor(fg);
        versionWarning.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        versionWarning.setText(text);
        versionWarning.setVisibility(View.VISIBLE);
    }

    private void updateStatusText(String currentLine, boolean installed, boolean mic) {
        permissionButton.setVisibility((installed && !mic) ? View.VISIBLE : View.GONE);
        String micState = !installed ? "未检测到 Gboard" : (mic ? "已授予" : "未授予");
        status.setText("适配机制：内置已验证版本 + 动态特征自动适配"
                + "\n当前 Gboard 版本：" + currentLine
                + "\nGboard 麦克风权限：" + micState
                + "\n语音模式：Gboard 进程内直连（重启即用，无需后台进程）"
                + "\n\n录音与搜狗识别直接在 Gboard 进程内执行，需确保 Gboard 已授予麦克风与联网权限。"
                + "快捷按钮的位置可在 Gboard 工具栏的编辑页调整。");
    }

    private void refresh() {
        final int gen = ++scanGeneration;
        final PackageInfo info = getGboardPackageInfo();
        final boolean installed = info != null;
        final boolean mic = installed && hasGboardMic();

        if (!installed) {
            showCard("⚠ 未检测到 Gboard\n请先安装 Gboard 后再启用本模块。",
                    ERROR_BG, ERROR_BORDER, ERROR_TEXT);
            updateStatusText("未检测到 Gboard", false, false);
            return;
        }

        final String versionName = info.versionName != null ? info.versionName : "未知";
        final long versionCode = getVersionCode(info);
        final long lastUpdateTime = info.lastUpdateTime;
        final String sourceDir = info.applicationInfo != null ? info.applicationInfo.sourceDir : null;
        final File cacheFile = new File(getFilesDir(), CACHE_FILE_NAME);

        // 先快速判断：内置已验证版本直接立等可出，无需等待后台扫描
        GboardProfile builtIn = GboardProfile.findBuiltIn(versionName);
        if (builtIn != null) {
            versionWarning.setVisibility(View.GONE);
            updateStatusText(versionName + "（已内置适配）", true, mic);
            return;
        }

        if (sourceDir == null || !new File(sourceDir).isFile()) {
            showCard("⚠ 无法读取当前 Gboard 安装包\n当前版本：" + versionName
                            + "\n请检查系统权限或重启后重试。",
                    ERROR_BG, ERROR_BORDER, ERROR_TEXT);
            updateStatusText(versionName + "（检测失败）", true, mic);
            return;
        }

        // 若本地已有当前版本缓存，直接读取展示；否则提示正在分析
        File apkFile = new File(sourceDir);
        GboardProfile cached = GboardProfile.loadFromFile(cacheFile);
        if (cached != null && cached.matchesVersion(versionName, versionCode, lastUpdateTime,
                apkFile.length(), apkFile.lastModified())) {
            applyResolvedProfile(cached, versionName, mic);
            return;
        }

        showCard("正在分析当前 Gboard 版本…\n首次检测该版本需扫描安装包特征，完成后将自动缓存。",
                INFO_BG, INFO_BORDER, INFO_TEXT);
        updateStatusText(versionName + "（正在分析…）", true, mic);

        resolverExecutor.execute(new Runnable() {
            @Override
            public void run() {
                GboardProfile resolved = null;
                Throwable err = null;
                try {
                    resolved = GboardResolver.resolve(apkFile, versionName, versionCode, lastUpdateTime, cacheFile);
                } catch (Throwable t) {
                    err = t;
                }
                final GboardProfile finalProfile = resolved;
                final Throwable finalErr = err;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (gen != scanGeneration || isFinishing() || isDestroyed()) {
                            return;
                        }
                        boolean curMic = hasGboardMic();
                        if (finalProfile == null) {
                            String msg = finalErr != null ? String.valueOf(finalErr.getMessage()) : "未知错误";
                            showCard("⚠ 自动适配分析失败\n当前版本：" + versionName + "\n原因：" + msg,
                                    ERROR_BG, ERROR_BORDER, ERROR_TEXT);
                            updateStatusText(versionName + "（解析失败）", true, curMic);
                            return;
                        }
                        applyResolvedProfile(finalProfile, versionName, curMic);
                    }
                });
            }
        });
    }

    private void applyResolvedProfile(GboardProfile p, String versionName, boolean mic) {
        if (GboardProfile.SOURCE_BUILTIN.equals(p.source)) {
            versionWarning.setVisibility(View.GONE);
            updateStatusText(versionName + "（已内置适配）", true, mic);
            return;
        }

        List<String> missing = p.missingFields();
        if (missing.isEmpty()) {
            String timing = p.resolveTimeMs > 0 ? "（耗时 " + p.resolveTimeMs + " ms，已缓存）" : "（已缓存）";
            showCard("✓ 已自动动态适配当前 Gboard 版本\n"
                            + "当前版本：" + versionName + "\n"
                            + "全部核心特征（繁简切换、快捷入口与排序、搜狗语音）已自动解析命中" + timing + "，无需等待模块更新。",
                    OK_BG, OK_BORDER, OK_TEXT);
            updateStatusText(versionName + "（已自动动态适配）", true, mic);
            return;
        }

        List<String> affected = new ArrayList<>();
        if (!p.supportsTraditional()) affected.add("繁简切换");
        if (!p.supportsAccessPoints()) affected.add("快捷入口");
        else if (!p.supportsAccessPointsOrder()) affected.add("快捷入口默认排序");
        if (!p.supportsVoice()) affected.add("搜狗语音");

        StringBuilder sb = new StringBuilder();
        sb.append("⚠ 当前 Gboard 版本仅部分特征命中，可能不兼容\n");
        sb.append("当前版本：").append(versionName).append("\n");
        if (!affected.isEmpty()) {
            sb.append("可能失效的功能：").append(joinStrings(affected, "、")).append("\n");
        }
        sb.append("未能自动匹配的特征项（").append(missing.size()).append(" 项）：\n");
        sb.append(joinStrings(missing, ", "));
        showCard(sb.toString(), ERROR_BG, ERROR_BORDER, ERROR_TEXT);
        updateStatusText(versionName + "（部分特征缺失）", true, mic);
    }

    private static String joinStrings(List<String> items, String sep) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append(sep);
            sb.append(items.get(i));
        }
        return sb.toString();
    }
}

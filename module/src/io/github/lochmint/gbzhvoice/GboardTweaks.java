package io.github.lochmint.gbzhvoice;

import android.Manifest;
import android.app.Activity;
import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Icon;
import android.inputmethodservice.InputMethodService;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.inputmethod.InputConnection;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import io.github.lochmint.gbzhvoice.sogouvoice.SogouVoiceSession;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;
import java.io.File;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;

public final class GboardTweaks implements IXposedHookLoadPackage {
    static final String ACTION_REQUEST_MIC = "io.github.lochmint.gbzhvoice.REQUEST_MIC";
    private static final String ACTION_STATUS = "io.github.lochmint.gbzhvoice.STATUS";
    private static final String ACTION_TOGGLE = "io.github.lochmint.gbzhvoice.TOGGLE";
    private static final String ACTION_VOICE_OFF = "io.github.lochmint.gbzhvoice.VOICE_OFF";
    private static final String ACTION_VOICE_ON = "io.github.lochmint.gbzhvoice.VOICE_ON";
    private static final String EXTRA_REQUEST_MIC = "io.github.lochmint.gbzhvoice.EXTRA_REQUEST_MIC";
    private static final int REQ_CODE_MIC = 0x6762;
    private static final String ACTION_ANDROID_REQUEST_PERMISSIONS =
            "android.content.pm.action.REQUEST_PERMISSIONS";
    private static final String LAUNCHER_ACTIVITY =
            "com.google.android.libraries.inputmethod.launcher.LauncherActivity";
    private static final String GB = "com.google.android.inputmethod.latin";
    private static final String ACCESS_POINTS_BAR = GboardResolver.ACCESS_POINTS_BAR;
    private static final String ACCESS_POINTS_PANEL_V2 = GboardResolver.ACCESS_POINTS_PANEL_V2;
    private static final String DECODER_CLASS = GboardResolver.DECODER_CLASS;
    private static final String ITEM_TRAD = "traditional_input";
    private static final String ITEM_VOICE = "sogou_voice";
    private static final String KEY_TRAD = "trad";
    private static final String KEY_VOICE = "voice";
    private static final String PREF = "gbtweak";
    private static final String PROFILE_CACHE_NAME = "gbtweak_profile.properties";
    private static final String TAG = "GBTweak";

    private static volatile GboardProfile activeProfile = null;
    private static volatile Context appCtx = null;
    private static volatile SogouVoiceSession activeSession = null;
    private static volatile InputConnection connection = null;
    private static volatile Object[] decoderArgs = null;
    private static volatile Object decoderProc = null;
    private static volatile Object imeSvc = null;
    private static volatile boolean itemInjected = false;
    private static volatile long lastCommitAt = 0;
    private static volatile String lastCommitted = null;
    private static volatile long lastPartialAt = 0;
    private static volatile boolean menuAtTop = true;
    private static volatile boolean ownFeed = false;
    private static volatile Object panelBox = null;
    private static volatile TextView panelText = null;
    private static volatile Object panelToolbar = null;
    private static final java.util.List<View> hiddenSiblings = new java.util.ArrayList<>();
    private static volatile View accessPointsPanel;
    private static volatile Object accessPointsManager;
    private static Runnable pendingToolbarStart;
    private static volatile boolean pendingRecord = false;
    private static volatile boolean receiverRegistered = false;
    private static volatile ClassLoader targetCl = null;
    private static volatile boolean trad = false;
    private static volatile boolean voice = true;
    private static volatile Object voiceController = null;
    private static volatile long voicePanelAt = 0;
    private static volatile boolean voiceSession = false;
    private static final Set<Activity> activePermHosts =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<Activity, Boolean>()));
    private static final Set<Activity> requestedPermHosts =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<Activity, Boolean>()));
    private static final Set<Class<?>> hookedPermResultClasses =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<Class<?>, Boolean>()));
    private static final ThreadLocal<Boolean> launchingPermDialog = new ThreadLocal<>();
    private static volatile long lastPermRequestAt = 0;
    private static volatile boolean permActivityHooked = false;
    private static volatile XC_MethodHook permResultHook = null;

    public static final class Control extends BroadcastReceiver {
        @Override // android.content.BroadcastReceiver
        public void onReceive(Context context, Intent intent) {
            String action = intent == null ? null : intent.getAction();
            if (action == null) {
                return;
            }
            GboardTweaks.log("broadcast: " + action);
            if (GboardTweaks.ACTION_REQUEST_MIC.equals(action)) {
                if (GboardTweaks.appCtx == null && context != null) {
                    GboardTweaks.appCtx = context.getApplicationContext();
                }
                if (isOrderedBroadcast()) {
                    setResultCode(Activity.RESULT_OK);
                }
                GboardTweaks.requestMicPermission();
                return;
            }
            if (GboardTweaks.ACTION_TOGGLE.equals(action)) {
                GboardTweaks.toggleTraditional();
                return;
            }
            if (GboardTweaks.ACTION_VOICE_ON.equals(action)) {
                GboardTweaks.voice = true;
                GboardTweaks.saveState();
                GboardTweaks.syncAccessPoints();
                GboardTweaks.toast("语音劫持：开");
                return;
            }
            if (GboardTweaks.ACTION_VOICE_OFF.equals(action)) {
                GboardTweaks.voice = false;
                GboardTweaks.saveState();
                GboardTweaks.syncAccessPoints();
                GboardTweaks.toast("语音劫持：关");
                return;
            }
            if (!ACTION_STATUS.equals(action)) {
                return;
            }
            StringBuilder sb = new StringBuilder("繁體=");
            sb.append(GboardTweaks.trad);
            sb.append(" 語音=");
            sb.append(GboardTweaks.voice);
            sb.append(" 菜單=");
            sb.append(GboardTweaks.itemInjected);
            GboardTweaks.toast(sb.toString());
            GboardProfile p = activeProfile;
            GboardTweaks.log("status: trad=" + GboardTweaks.trad + " voice=" + GboardTweaks.voice
                    + " injected=" + GboardTweaks.itemInjected
                    + (p != null ? " profile=[" + p.summary() + "]" : ""));
        }
    }

    private static void applyNativePref(final boolean z) {
        final Context context = appCtx;
        final GboardProfile p = activeProfile;
        if (context == null) {
            log("applyNativePref: 还没有 Context");
            return;
        }
        if (p == null || !GboardProfile.has(p.prefManagerClass)
                || !GboardProfile.has(p.prefManagerGetMethod)
                || !GboardProfile.has(p.prefManagerSetBoolMethod)) {
            log("applyNativePref: 缺少偏好写入符号，跳过");
            return;
        }
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override
            public void run() {
                try {
                    Object mgr = XposedHelpers.callStaticMethod(
                            XposedHelpers.findClass(p.prefManagerClass, GboardTweaks.targetCl),
                            p.prefManagerGetMethod, new Object[]{context});
                    XposedHelpers.callMethod(mgr, p.prefManagerSetBoolMethod,
                            new Object[]{"enable_sc_tc_conversion", Boolean.valueOf(z)});
                    GboardTweaks.log("applyNativePref: enable_sc_tc_conversion=" + z);
                } catch (Throwable th) {
                    GboardTweaks.log("applyNativePref 失败: " + th);
                }
            }
        });
    }

    private static Context voiceContext() {
        Object service = imeSvc;
        if (service instanceof Context) {
            return (Context) service;
        }
        return appCtx;
    }

    private static boolean hasMicPermission() {
        Context ctx = voiceContext();
        return ctx != null
                && ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    private static boolean isActivityEnabled(PackageManager pm, ActivityInfo ai) {
        if (ai == null || ai.name == null) {
            return false;
        }
        try {
            int state = pm.getComponentEnabledSetting(new ComponentName(GB, ai.name));
            if (state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                return true;
            }
            if (state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                    || state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
                    || state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED) {
                return false;
            }
        } catch (Throwable ignored) {
        }
        return ai.enabled;
    }

    private static String findPermissionHostActivity(Context ctx) {
        try {
            PackageManager pm = ctx.getPackageManager();
            PackageInfo info = pm.getPackageInfo(GB, PackageManager.GET_ACTIVITIES);
            if (info == null || info.activities == null) {
                return null;
            }
            String permMatch = null;
            String launcherMatch = null;
            String firstEnabled = null;
            for (ActivityInfo ai : info.activities) {
                if (!isActivityEnabled(pm, ai)) {
                    continue;
                }
                if (firstEnabled == null) {
                    firstEnabled = ai.name;
                }
                if (permMatch == null && ai.name.contains("Permission")) {
                    permMatch = ai.name;
                }
                if (launcherMatch == null && LAUNCHER_ACTIVITY.equals(ai.name)) {
                    launcherMatch = ai.name;
                }
            }
            if (permMatch != null) {
                return permMatch;
            }
            if (launcherMatch != null) {
                return launcherMatch;
            }
            return firstEnabled;
        } catch (Throwable t) {
            log("findPermissionHostActivity 失败: " + t);
            return null;
        }
    }

    private static void openPermissionSettingsFallback(Context ctx) {
        if (ctx == null) {
            return;
        }
        try {
            Intent miui = new Intent("miui.intent.action.APP_PERM_EDITOR");
            miui.putExtra("extra_pkgname", GB);
            miui.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(miui);
            log("已打开小米应用权限页");
            return;
        } catch (Throwable ignored) {
        }
        try {
            Intent details = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + GB));
            details.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(details);
            log("已打开系统应用详情页");
        } catch (Throwable t) {
            log("打开权限设置页失败: " + t);
            toast("请手动在系统设置中授予 Gboard 麦克风权限");
        }
    }

    public static void requestMicPermission() {
        Handler main = new Handler(Looper.getMainLooper());
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post(GboardTweaks::requestMicPermission);
            return;
        }
        Context ctx = voiceContext();
        if (ctx == null) {
            log("requestMicPermission: 还没有 Context");
            return;
        }
        if (hasMicPermission()) {
            log("requestMicPermission: 已有 RECORD_AUDIO 权限");
            toast("Gboard 已拥有麦克风权限");
            return;
        }
        long now = SystemClock.uptimeMillis();
        if (now - lastPermRequestAt < 1500) {
            log("requestMicPermission: 1.5s 防抖忽略");
            return;
        }
        lastPermRequestAt = now;

        String targetActivity = findPermissionHostActivity(ctx);
        if (targetActivity == null) {
            log("requestMicPermission: 未找到可用宿主 Activity，回退系统权限页");
            openPermissionSettingsFallback(ctx);
            return;
        }
        try {
            Intent intent = new Intent();
            intent.setClassName(GB, targetActivity);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
            intent.putExtra(EXTRA_REQUEST_MIC, true);
            ctx.startActivity(intent);
            log("requestMicPermission: 已拉起宿主 Activity=" + targetActivity);
        } catch (Throwable t) {
            log("requestMicPermission: 启动宿主 Activity 失败 (" + targetActivity + "): " + t);
            openPermissionSettingsFallback(ctx);
        }
    }

    private static boolean isRequestPermissionsIntent(Object[] args) {
        if (args == null) {
            return false;
        }
        for (Object arg : args) {
            if (arg instanceof Intent) {
                return ACTION_ANDROID_REQUEST_PERMISSIONS.equals(((Intent) arg).getAction());
            }
        }
        return false;
    }

    private static void ensurePermResultHooked(Class<?> activityClass) {
        if (activityClass == null || permResultHook == null) {
            return;
        }
        try {
            Method m = activityClass.getMethod("onRequestPermissionsResult",
                    int.class, String[].class, int[].class);
            Class<?> declaring = m.getDeclaringClass();
            if (declaring != Activity.class && hookedPermResultClasses.add(declaring)) {
                XposedBridge.hookAllMethods(declaring, "onRequestPermissionsResult", permResultHook);
                log("hook " + declaring.getName() + ".onRequestPermissionsResult ok");
            }
        } catch (Throwable ignored) {
        }
    }

    private void hookPermissionActivity() {
        if (permActivityHooked) {
            return;
        }
        permActivityHooked = true;
        try {
            permResultHook = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args == null || param.args.length < 3) {
                        return;
                    }
                    if (!(param.args[0] instanceof Integer)
                            || ((Integer) param.args[0]).intValue() != REQ_CODE_MIC) {
                        return;
                    }
                    Activity act = (Activity) param.thisObject;
                    if (!activePermHosts.remove(act)) {
                        return;
                    }
                    requestedPermHosts.remove(act);
                    param.setResult(null);

                    int[] grantResults = (param.args[2] instanceof int[]) ? (int[]) param.args[2] : null;
                    boolean granted = grantResults != null && grantResults.length > 0
                            && grantResults[0] == PackageManager.PERMISSION_GRANTED;
                    if (granted) {
                        log("hookPermissionActivity: RECORD_AUDIO 已授予");
                        toast("Gboard 麦克风权限已授予，请再次点击语音输入");
                    } else {
                        log("hookPermissionActivity: RECORD_AUDIO 被拒绝");
                        boolean permanentlyDenied = false;
                        try {
                            permanentlyDenied = !act.shouldShowRequestPermissionRationale(
                                    Manifest.permission.RECORD_AUDIO);
                        } catch (Throwable ignored) {
                        }
                        if (permanentlyDenied) {
                            log("hookPermissionActivity: 权限不再询问，尝试跳转权限设置页");
                            openPermissionSettingsFallback(act);
                        }
                    }
                    try {
                        act.finish();
                        act.overridePendingTransition(0, 0);
                    } catch (Throwable ignored) {
                    }
                }
            };

            XposedBridge.hookAllMethods(Activity.class, "onCreate", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    Activity act = (Activity) param.thisObject;
                    Intent intent = act.getIntent();
                    if (intent != null && intent.getBooleanExtra(EXTRA_REQUEST_MIC, false)) {
                        activePermHosts.add(act);
                        try {
                            intent.removeExtra(EXTRA_REQUEST_MIC);
                        } catch (Throwable ignored) {
                        }
                        ensurePermResultHooked(act.getClass());
                        log("hookPermissionActivity: 接管宿主 Activity=" + act.getClass().getName());
                    }
                }

                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    Activity act = (Activity) param.thisObject;
                    if (!activePermHosts.contains(act) || !requestedPermHosts.add(act)) {
                        return;
                    }
                    launchingPermDialog.set(Boolean.TRUE);
                    try {
                        act.requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_CODE_MIC);
                        log("hookPermissionActivity: 已发起系统 RECORD_AUDIO 权限弹窗");
                    } catch (Throwable t) {
                        log("hookPermissionActivity: requestPermissions 失败: " + t);
                        activePermHosts.remove(act);
                        requestedPermHosts.remove(act);
                        openPermissionSettingsFallback(act);
                        try {
                            act.finish();
                            act.overridePendingTransition(0, 0);
                        } catch (Throwable ignored) {
                        }
                    } finally {
                        launchingPermDialog.set(Boolean.FALSE);
                    }
                }
            });

            XC_MethodHook blockFinish = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (activePermHosts.contains(param.thisObject)) {
                        param.setResult(null);
                    }
                }
            };
            XposedBridge.hookAllMethods(Activity.class, "finish", blockFinish);
            XposedBridge.hookAllMethods(Activity.class, "finishAffinity", blockFinish);

            XC_MethodHook blockStartActivity = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (!activePermHosts.contains(param.thisObject)) {
                        return;
                    }
                    if (Boolean.TRUE.equals(launchingPermDialog.get())
                            || isRequestPermissionsIntent(param.args)) {
                        return;
                    }
                    param.setResult(null);
                }
            };
            XposedBridge.hookAllMethods(Activity.class, "startActivity", blockStartActivity);
            XposedBridge.hookAllMethods(Activity.class, "startActivityForResult", blockStartActivity);

            XposedBridge.hookAllMethods(Activity.class, "onRequestPermissionsResult", permResultHook);
            XposedBridge.hookAllMethods(Activity.class, "onDestroy", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    Activity act = (Activity) param.thisObject;
                    activePermHosts.remove(act);
                    requestedPermHosts.remove(act);
                }
            });
            log("hook Activity 权限代理 ok");
        } catch (Throwable t) {
            log("hookPermissionActivity 失败: " + t);
        }
    }

    private void hookApplicationContext(final String processName) {
        if (!GB.equals(processName)) {
            return;
        }
        try {
            XposedBridge.hookAllMethods(Application.class, "onCreate", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        if (appCtx == null && param.thisObject instanceof Context) {
                            Context ctx = ((Context) param.thisObject).getApplicationContext();
                            appCtx = ctx != null ? ctx : (Context) param.thisObject;
                            loadState();
                        }
                        registerReceiver();
                    } catch (Throwable ignored) {
                    }
                }
            });
        } catch (Throwable t) {
            log("hook Application.onCreate 失败: " + t);
        }
    }

    private static void finishVoiceSession() {
        pendingToolbarStart = null;
        pendingRecord = false;
        voiceSession = false;
        SogouVoiceSession session = activeSession;
        activeSession = null;
        if (session != null) {
            session.cancel();
            log("已结束进程内语音会话");
        }
        hidePanel();
    }

    private static View buildBarV2(Context ctx, float d) {
        int circle = (int) (40 * d);
        int pad = (int) (8 * d);

        LinearLayout bar = new LinearLayout(ctx);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(16);
        bar.setBackgroundColor(-921102);           // 0xFFF1F3F4
        bar.setPadding(pad, 0, pad, 0);

        TextView back = circleButton(ctx, "\u2190", -14540254, -1, 20.0f);
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                GboardTweaks.stopVoice();
            }
        });
        bar.addView(back, new LinearLayout.LayoutParams(circle, circle));

        TextView tv = new TextView(ctx);
        tv.setTextColor(-14606047);                // 0xFF212121
        tv.setTextSize(18.0f);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        tv.setGravity(17);
        tv.setText("\u6b63\u5728\u542c\u53d6\u2026");
        bar.addView(tv, new LinearLayout.LayoutParams(0, -1, 1.0f));

        android.widget.ImageView collapse = new android.widget.ImageView(ctx);
        collapse.setImageDrawable(chevronIcon());
        collapse.setBackground(oval(-1));
        int cp = (int) (11 * d);
        collapse.setPadding(cp, cp, cp, cp);
        collapse.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                GboardTweaks.stopVoice();
            }
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(circle, circle);
        clp.rightMargin = (int) (8 * d);
        bar.addView(collapse, clp);

        android.widget.ImageView mic = new android.widget.ImageView(ctx);
        mic.setImageDrawable(micIcon());
        mic.setBackground(oval(-9265987));         // 0xFFCEDFF9
        int mp = (int) (9 * d);
        mic.setPadding(mp, mp, mp, mp);
        mic.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                GboardTweaks.stopVoice();
            }
        });
        bar.addView(mic, new LinearLayout.LayoutParams(circle, circle));

        panelText = tv;
        return bar;
    }

    private static TextView circleButton(Context ctx, String text, int textColor,
                                         int bgColor, float size) {
        TextView v = new TextView(ctx);
        v.setText(text);
        v.setTextColor(textColor);
        v.setTextSize(size);
        v.setGravity(17);
        v.setBackground(oval(bgColor));
        return v;
    }

    private static GradientDrawable oval(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        return g;
    }

    /** 手画双下箭头（收起），比字符 v 更像原生。 */
    private static android.graphics.drawable.Drawable chevronIcon() {
        return new android.graphics.drawable.Drawable() {
            private final android.graphics.Paint p =
                    new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);

            @Override
            public void draw(android.graphics.Canvas c) {
                android.graphics.Rect b = getBounds();
                float w = b.width();
                float h = b.height();
                p.setColor(-14606047);
                p.setStyle(android.graphics.Paint.Style.STROKE);
                p.setStrokeWidth(w * 0.09f);
                p.setStrokeCap(android.graphics.Paint.Cap.ROUND);
                for (int i = 0; i < 2; i++) {
                    float y = h * (0.34f + 0.26f * i);
                    android.graphics.Path path = new android.graphics.Path();
                    path.moveTo(w * 0.22f, y - h * 0.09f);
                    path.lineTo(w * 0.50f, y + h * 0.09f);
                    path.lineTo(w * 0.78f, y - h * 0.09f);
                    c.drawPath(path, p);
                }
            }

            @Override
            public void setAlpha(int alpha) {
            }

            @Override
            public void setColorFilter(android.graphics.ColorFilter cf) {
            }

            @Override
            public int getOpacity() {
                return android.graphics.PixelFormat.TRANSLUCENT;
            }
        };
    }

    /** 手画麦克风（头 + 半圆底座 + 竖线）。 */
    private static android.graphics.drawable.Drawable micIcon() {
        return new android.graphics.drawable.Drawable() {
            private final android.graphics.Paint p =
                    new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);

            @Override
            public void draw(android.graphics.Canvas c) {
                android.graphics.Rect b = getBounds();
                float w = b.width();
                float h = b.height();
                float cx = w / 2.0f;
                p.setColor(-14606047);
                p.setStyle(android.graphics.Paint.Style.FILL);
                android.graphics.RectF head = new android.graphics.RectF(
                        cx - w * 0.11f, h * 0.16f, cx + w * 0.11f, h * 0.55f);
                c.drawRoundRect(head, w * 0.11f, w * 0.11f, p);
                p.setStyle(android.graphics.Paint.Style.STROKE);
                p.setStrokeWidth(w * 0.07f);
                android.graphics.RectF base = new android.graphics.RectF(
                        cx - w * 0.22f, h * 0.34f, cx + w * 0.22f, h * 0.72f);
                c.drawArc(base, 0.0f, 180.0f, false, p);
                c.drawLine(cx, h * 0.70f, cx, h * 0.86f, p);
            }

            @Override
            public void setAlpha(int alpha) {
            }

            @Override
            public void setColorFilter(android.graphics.ColorFilter cf) {
            }

            @Override
            public int getOpacity() {
                return android.graphics.PixelFormat.TRANSLUCENT;
            }
        };
    }

    private static Object buildItem(String id, int label, Runnable action) {
        GboardProfile p = activeProfile;
        Object builder = XposedHelpers.callStaticMethod(
                XposedHelpers.findClass(p.apItemClass, targetCl), p.apItemNewBuilderMethod);
        XposedHelpers.callMethod(builder, p.apBuilderSetIdMethod, id);
        XposedHelpers.setObjectField(builder, p.apBuilderIconField, shortcutIcon(id));
        XposedHelpers.callMethod(builder, p.apBuilderSetLabelMethod, label);
        XposedHelpers.callMethod(builder, p.apBuilderSetActionMethod, action);
        if (ITEM_VOICE.equals(id) && GboardProfile.has(p.apBuilderPutExtraMethod)) {
            // The voice action closes the active grid itself before waiting for the toolbar.
            XposedHelpers.callMethod(builder, p.apBuilderPutExtraMethod, "not_close_more_access_points", true);
        }
        return XposedHelpers.callMethod(builder, p.apBuilderBuildMethod);
    }

    private static Icon shortcutIcon(String id) {
        android.util.DisplayMetrics metrics = appCtx.getResources().getDisplayMetrics();
        int size = Math.round(24 * metrics.density);
        Bitmap bitmap = Bitmap.createBitmap(metrics, size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        if (ITEM_VOICE.equals(id)) {
            Drawable mic = micIcon();
            mic.setBounds(0, 0, size, size);
            mic.draw(canvas);
        } else {
            String glyph = "繁";
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setTypeface(Typeface.DEFAULT_BOLD);
            paint.setTextSize(size * 0.86f);
            paint.setColor(0xff212121);
            Rect bounds = new Rect();
            paint.getTextBounds(glyph, 0, glyph.length(), bounds);
            canvas.drawText(glyph, size / 2.0f - bounds.exactCenterX(),
                    size / 2.0f - bounds.exactCenterY(), paint);
        }
        return Icon.createWithBitmap(bitmap);
    }

    private static void startVoiceFromShortcut() {
        log("菜单点击: 语音");
        try {
            startBridge();
        } catch (Throwable t) {
            log("startBridge 失败: " + t);
            toast("搜狗语音启动失败");
        }
    }

    public static void commitText(String str) {
        if (str == null || str.length() == 0) {
            log("commit: 空文本，忽略");
            return;
        }
        long jCurrentTimeMillis = System.currentTimeMillis();
        if (str.equals(lastCommitted) && jCurrentTimeMillis - lastCommitAt < 3000) {
            log("commit: 重复结果，忽略");
            return;
        }
        pendingRecord = false;
        voiceSession = false;
        InputConnection inputConnectionCurrentConnection = currentConnection();
        if (inputConnectionCurrentConnection == null) {
            log("commit: 没有 InputConnection，文字未上屏");
            hidePanel();
            toast("没有输入框，文字未上屏");
            return;
        }
        try {
            inputConnectionCurrentConnection.finishComposingText();
        } catch (Throwable unused) {
        }
        hidePanel();
        try {
            inputConnectionCurrentConnection.commitText(str, 1);
            lastCommitted = str;
            lastCommitAt = jCurrentTimeMillis;
            log("commit: 已上屏 " + str.length() + " 字");
        } catch (Throwable th) {
            log("commit 失败: " + th);
        }
    }

    private static InputConnection currentConnection() {
        Object obj = imeSvc;
        InputConnection currentInputConnection = null;
        if (obj instanceof InputMethodService) {
            try {
                currentInputConnection = ((InputMethodService) obj).getCurrentInputConnection();
            } catch (Throwable unused) {
            }
        }
        return currentInputConnection != null ? currentInputConnection : connection;
    }

    private static void feedPanel(String str) {
        Object obj = voiceController;
        GboardProfile p = activeProfile;
        if (obj == null || p == null || str == null || str.isEmpty()
                || !GboardProfile.has(p.voiceFeedModeClass)
                || !GboardProfile.has(p.voiceFeedModeField)
                || !GboardProfile.has(p.voiceControllerFeedMethod)) {
            return;
        }
        try {
            Object staticObjectField = XposedHelpers.getStaticObjectField(
                    XposedHelpers.findClass(p.voiceFeedModeClass, targetCl), p.voiceFeedModeField);
            ownFeed = true;
            try {
                XposedHelpers.callMethod(obj, p.voiceControllerFeedMethod,
                        new Object[]{str, staticObjectField, Boolean.TRUE});
            } finally {
                ownFeed = false;
            }
        } catch (Throwable th) {
            log("feedPanel 失败: " + th);
        }
    }

    private static void hidePanel() {
        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                if (panelBox instanceof View) {
                    View bar = (View) panelBox;
                    if (bar.getParent() instanceof ViewGroup) {
                        ((ViewGroup) bar.getParent()).removeView(bar);
                    }
                }
            } catch (RuntimeException e) {
                log("移除语音条失败: " + e);
            } finally {
                panelBox = null;
                panelText = null;
                restorePanelHost();
            }
        });
    }

    private void hookBarContext(ClassLoader classLoader) {
        try {
            XposedBridge.hookAllConstructors(XposedHelpers.findClass(ACCESS_POINTS_BAR, classLoader), new XC_MethodHook() {
                protected void afterHookedMethod(XC_MethodHook.MethodHookParam methodHookParam) {
                    try {
                        if (GboardTweaks.appCtx == null && methodHookParam.args != null && methodHookParam.args.length != 0 && (methodHookParam.args[0] instanceof Context)) {
                            GboardTweaks.appCtx = (Context) methodHookParam.args[0];
                            GboardTweaks.loadState();
                            GboardTweaks.log("context captured, trad=" + GboardTweaks.trad + " voice=" + GboardTweaks.voice);
                        }
                        // 每次工具条重建都试一次注册（内部有 receiverRegistered 去重），
                        // 否则 appCtx 已被别处赋值时会漏注册，广播就永远收不到。
                        GboardTweaks.registerReceiver();
                    } catch (Throwable th) {
                        GboardTweaks.log("capture context 失败: " + th);
                    }
                }
            });
            log("hook AccessPointsBar.<init> ok");
        } catch (Throwable th) {
            log("hook AccessPointsBar.<init> 失败: " + th);
        }
    }

    private void hookAccessPoints(ClassLoader classLoader, final GboardProfile p) {
        if (!p.supportsAccessPoints()) {
            log("跳过 AccessPoints hook（缺少必要特征）");
            return;
        }
        try {
            Class<?> managerClass = XposedHelpers.findClass(p.apManagerClass, classLoader);
            Class<?> controllerClass = XposedHelpers.findClass(p.apControllerClass, classLoader);
            Class<?> panelClass = XposedHelpers.findClass(ACCESS_POINTS_PANEL_V2, classLoader);
            final int resAccessPointIds = p.resAccessPointIds;

            // The native loader drops any saved IDs absent from this array.
            XposedBridge.hookAllMethods(Resources.class, "getStringArray", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (!Integer.valueOf(resAccessPointIds).equals(param.args[0])
                            || !(param.getResult() instanceof String[])
                            || !GB.equals(((Resources) param.thisObject).getResourcePackageName(resAccessPointIds))) {
                        return;
                    }
                    List<String> ids = new ArrayList<>(Arrays.asList((String[]) param.getResult()));
                    if (!ids.contains(ITEM_TRAD)) {
                        ids.add(ITEM_TRAD);
                    }
                    if (!ids.contains(ITEM_VOICE)) {
                        ids.add(ITEM_VOICE);
                    }
                    param.setResult(ids.toArray(new String[0]));
                }
            });

            XposedBridge.hookAllConstructors(managerClass, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.hasThrowable()) {
                        return;
                    }
                    accessPointsManager = param.thisObject;
                    if (appCtx == null && param.args != null && param.args.length > 0 && param.args[0] != null) {
                        try {
                            Object ctx = XposedHelpers.callMethod(param.args[0], "getApplicationContext");
                            if (ctx instanceof Context) {
                                appCtx = (Context) ctx;
                                loadState();
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                    syncAccessPoints();
                }
            });

            XposedBridge.hookAllMethods(panelClass, p.apPanelSetItemsMethod, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    accessPointsPanel = (View) param.thisObject;
                }
            });

            if (p.supportsAccessPointsOrder()) {
                XposedBridge.hookAllMethods(controllerClass, p.apControllerOpenPanelMethod, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        applyMenuPosition(param.thisObject);
                    }
                });
            } else {
                log("AccessPoints 排序特征不完整，跳过默认排序写入");
            }
            log("hook Gboard 原生快捷入口和排序 (" + p.apManagerClass + "/" + p.apControllerClass + ")");
        } catch (Throwable t) {
            log("hook AccessPoints 失败: " + t);
        }
    }

    private static void syncAccessPoints() {
        Object manager = accessPointsManager;
        GboardProfile p = activeProfile;
        if (manager == null || p == null || !p.supportsAccessPoints()) {
            return;
        }
        try {
            Object controller = XposedHelpers.getObjectField(manager, p.apManagerControllerField);
            Object registry = XposedHelpers.getObjectField(controller, p.apControllerRegistryField);
            if (!Boolean.TRUE.equals(XposedHelpers.callMethod(registry, "containsKey", ITEM_TRAD))) {
                Object item = buildItem(ITEM_TRAD, p.resLabelTrad, GboardTweaks::toggleTraditional);
                XposedHelpers.callMethod(controller, p.apControllerRegisterMethod, item, false);
                log("已注册快捷入口: " + ITEM_TRAD);
            }
            boolean voiceRegistered = Boolean.TRUE.equals(XposedHelpers.callMethod(registry, "containsKey", ITEM_VOICE));
            if (voice && !voiceRegistered) {
                Object item = buildItem(ITEM_VOICE, p.resLabelVoice, GboardTweaks::startVoiceFromShortcut);
                XposedHelpers.callMethod(controller, p.apControllerRegisterMethod, item, false);
                log("已注册快捷入口: " + ITEM_VOICE);
            } else if (!voice && voiceRegistered) {
                // Remove the item model. The native order retains its ID for the next enable.
                XposedHelpers.callMethod(controller, p.apControllerRemoveMethod, ITEM_VOICE);
            }
            itemInjected = true;
        } catch (Throwable t) {
            log("注册快捷入口失败: " + t);
        }
    }

    private static void applyMenuPosition(Object controller) {
        GboardProfile p = activeProfile;
        if (p == null || !p.supportsAccessPointsOrder()) {
            return;
        }
        try {
            Object bar = XposedHelpers.getObjectField(controller, p.apControllerBarField);
            if (bar == null) {
                return;
            }
            Object order = XposedHelpers.getObjectField(controller, p.apControllerOrderField);
            Object prefs = XposedHelpers.getObjectField(order, p.apOrderPrefsField);
            Object deviceMode = XposedHelpers.getObjectField(order, p.apOrderDeviceModeField);
            boolean foldable = (deviceMode instanceof Enum)
                    ? "DEVICE_FOLDABLE".equals(((Enum<?>) deviceMode).name())
                    : "foldable".equals(String.valueOf(deviceMode));
            String saved = (String) XposedHelpers.callMethod(prefs, p.prefReadStringMethod,
                    foldable ? p.resFoldableAccessPointsOrder : p.resAccessPointsOrder, "");
            List<String> savedIds = Arrays.asList(saved.split(";"));
            Object registry = XposedHelpers.getObjectField(controller, p.apControllerRegistryField);
            boolean moveTrad = !savedIds.contains(ITEM_TRAD)
                    && Boolean.TRUE.equals(XposedHelpers.callMethod(registry, "containsKey", ITEM_TRAD));
            boolean moveVoice = !savedIds.contains(ITEM_VOICE)
                    && Boolean.TRUE.equals(XposedHelpers.callMethod(registry, "containsKey", ITEM_VOICE));
            if (moveTrad || moveVoice) {
                List<?> visibleItems = (List<?>) XposedHelpers.callMethod(controller, p.apControllerVisibleItemsMethod);
                int pinned = (Integer) XposedHelpers.callMethod(bar, p.apBarPinnedCountMethod);
                int index = menuAtTop ? 0 : Math.max(0, visibleItems.size() - pinned);
                if (menuAtTop && moveVoice) {
                    XposedHelpers.callMethod(controller, p.apControllerMoveMethod, ITEM_VOICE, index, true);
                }
                if (moveTrad) {
                    XposedHelpers.callMethod(controller, p.apControllerMoveMethod, ITEM_TRAD, index, true);
                }
                if (!menuAtTop && moveVoice) {
                    XposedHelpers.callMethod(controller, p.apControllerMoveMethod, ITEM_VOICE, index, true);
                }
                XposedHelpers.callMethod(controller, p.apControllerUpdateMethod);
            }
        } catch (Throwable t) {
            log("保存快捷入口默认位置失败: " + t);
        }
    }

    private void hookConnectionCapture(ClassLoader classLoader, GboardProfile p) {
        if (!GboardProfile.has(p.inputConnUtilClass) || !GboardProfile.has(p.inputConnCommitMethod)) {
            log("跳过 InputConnection capture hook（缺少特征）");
            return;
        }
        try {
            XposedBridge.hookAllMethods(XposedHelpers.findClass(p.inputConnUtilClass, classLoader), p.inputConnCommitMethod, new XC_MethodHook() {
                protected void beforeHookedMethod(XC_MethodHook.MethodHookParam methodHookParam) {
                    if (methodHookParam.args == null || methodHookParam.args.length < 1 || !(methodHookParam.args[0] instanceof InputConnection)) {
                        return;
                    }
                    GboardTweaks.connection = (InputConnection) methodHookParam.args[0];
                    if (!GboardTweaks.voiceSession || GboardTweaks.ownFeed) {
                        return;
                    }
                    methodHookParam.setResult((Object) null);
                }
            });
            log("hook " + p.inputConnUtilClass + "." + p.inputConnCommitMethod + " (capture InputConnection) ok");
        } catch (Throwable th) {
            log("hook " + p.inputConnUtilClass + "." + p.inputConnCommitMethod + " 失败: " + th);
        }
    }

    private void hookDecoderFlag(ClassLoader classLoader, GboardProfile p) {
        if (!GboardProfile.has(p.decoderFlagMethod)) {
            return;
        }
        try {
            XposedBridge.hookAllMethods(XposedHelpers.findClass(DECODER_CLASS, classLoader), p.decoderFlagMethod, new XC_MethodHook() {
                protected void afterHookedMethod(XC_MethodHook.MethodHookParam methodHookParam) {
                    if (GboardTweaks.trad && (methodHookParam.method instanceof Method)) {
                        Method method = (Method) methodHookParam.method;
                        if (method.getParameterTypes().length == 0 && method.getReturnType() == Boolean.TYPE) {
                            methodHookParam.setResult(Boolean.TRUE);
                        }
                    }
                }
            });
            log("hook decoder." + p.decoderFlagMethod + " ok");
        } catch (Throwable th) {
            log("hook decoder." + p.decoderFlagMethod + " 失败: " + th);
        }
    }

    private void hookDecoderInit(ClassLoader classLoader, GboardProfile p) {
        if (!GboardProfile.has(p.decoderInitMethod)) {
            return;
        }
        try {
            XposedBridge.hookAllMethods(XposedHelpers.findClass(DECODER_CLASS, classLoader), p.decoderInitMethod, new XC_MethodHook() {
                protected void afterHookedMethod(XC_MethodHook.MethodHookParam methodHookParam) {
                    if (methodHookParam.args == null || methodHookParam.args.length != 3) {
                        return;
                    }
                    GboardTweaks.decoderProc = methodHookParam.thisObject;
                    GboardTweaks.decoderArgs = (Object[]) methodHookParam.args.clone();
                    GboardTweaks.log("记住解码器初始化参数 (" + methodHookParam.args[0].getClass().getSimpleName() + ")");
                }
            });
            log("hook decoder." + p.decoderInitMethod + " ok");
        } catch (Throwable th) {
            log("hook decoder." + p.decoderInitMethod + " 失败: " + th);
        }
    }

    private void hookImeService(ClassLoader classLoader, GboardProfile p) {
        if (!GboardProfile.has(p.imeServiceClass)) {
            log("跳过 IME Service hook（缺少特征）");
            return;
        }
        try {
            Class<?> imeClass = XposedHelpers.findClass(p.imeServiceClass, classLoader);
            XposedBridge.hookAllConstructors(imeClass, new XC_MethodHook() {
                protected void afterHookedMethod(XC_MethodHook.MethodHookParam methodHookParam) {
                    if (GboardTweaks.imeSvc != null || methodHookParam.thisObject == null) {
                        return;
                    }
                    GboardTweaks.imeSvc = methodHookParam.thisObject;
                    GboardTweaks.log("抓到 IME 服务实例: " + methodHookParam.thisObject.getClass().getName());
                }
            });
            XposedBridge.hookAllMethods(imeClass, "onWindowHidden", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (activeSession != null || pendingToolbarStart != null) {
                        finishVoiceSession();
                    }
                }
            });
            log("hook " + p.imeServiceClass + ".<init>/onWindowHidden ok");
        } catch (Throwable th) {
            log("hook " + p.imeServiceClass + " 失败: " + th);
        }
    }

    private void hookMicKey(ClassLoader classLoader, GboardProfile p) {
        hookVoiceEvent(classLoader, p);
        if (!GboardProfile.has(p.micKeyClass) || !GboardProfile.has(p.micKeySendMethod)) {
            log("跳过 MicKey hook（缺少特征）");
            return;
        }
        try {
            XposedBridge.hookAllMethods(XposedHelpers.findClass(p.micKeyClass, classLoader), p.micKeySendMethod, new XC_MethodHook() {
                protected void beforeHookedMethod(XC_MethodHook.MethodHookParam methodHookParam) {
                    try {
                        if (GboardTweaks.voice && methodHookParam.args != null
                                && methodHookParam.args.length == 2 && methodHookParam.args[0] instanceof String) {
                            GboardTweaks.startBridge();
                            methodHookParam.setResult(null);
                            GboardTweaks.log("麦克风键(" + p.micKeyClass + "." + p.micKeySendMethod + ") -> 搜狗语音");
                        }
                    } catch (Throwable th) {
                        GboardTweaks.log("劫持麦克风键失败: " + th);
                    }
                }
            });
            log("hook " + p.micKeyClass + "." + p.micKeySendMethod + " ok");
        } catch (Throwable th) {
            log("hook " + p.micKeyClass + "." + p.micKeySendMethod + " 失败: " + th);
        }
    }

    private void hookPrefRead(ClassLoader classLoader, GboardProfile p) {
        if (!GboardProfile.has(p.prefReadClass) || !GboardProfile.has(p.prefReadBoolMethod) || p.resScTc == 0) {
            return;
        }
        final int resScTc = p.resScTc;
        try {
            XposedBridge.hookAllMethods(XposedHelpers.findClass(p.prefReadClass, classLoader), p.prefReadBoolMethod, new XC_MethodHook() {
                protected void afterHookedMethod(XC_MethodHook.MethodHookParam methodHookParam) {
                    if (GboardTweaks.trad && methodHookParam.args != null && methodHookParam.args.length == 2) {
                        Object obj = methodHookParam.args[0];
                        if ((obj instanceof Integer) && ((Integer) obj).intValue() == resScTc) {
                            methodHookParam.setResult(Boolean.TRUE);
                        }
                    }
                }
            });
            log("hook " + p.prefReadClass + "." + p.prefReadBoolMethod + " ok");
        } catch (Throwable th) {
            log("hook " + p.prefReadClass + "." + p.prefReadBoolMethod + " 失败: " + th);
        }
    }

    private static int extractEventKeyCode(Object event, GboardProfile p) {
        Object res = XposedHelpers.callMethod(event, p.voiceEventKeyCodeMethod, new Object[0]);
        if (GboardProfile.has(p.voiceEventKeyCodeField)) {
            return res == null ? 0 : XposedHelpers.getIntField(res, p.voiceEventKeyCodeField);
        }
        return (res instanceof Integer) ? ((Integer) res).intValue() : 0;
    }

    private void hookVoiceEventTarget(ClassLoader classLoader, final String clsName, final String methodName,
                                      final String label, final GboardProfile p) {
        if (!GboardProfile.has(clsName) || !GboardProfile.has(methodName) || !GboardProfile.has(p.voiceEventKeyCodeMethod)) {
            return;
        }
        try {
            XposedBridge.hookAllMethods(XposedHelpers.findClass(clsName, classLoader), methodName, new XC_MethodHook() {
                protected void beforeHookedMethod(XC_MethodHook.MethodHookParam methodHookParam) {
                    try {
                        if (methodHookParam.args == null || methodHookParam.args.length != 1 || methodHookParam.args[0] == null) {
                            return;
                        }
                        int keyCode = extractEventKeyCode(methodHookParam.args[0], p);
                        if (keyCode == -10042 && GboardTweaks.voice) {
                            GboardTweaks.startBridge();
                            methodHookParam.setResult(Boolean.TRUE);
                            GboardTweaks.log("LAUNCH_VOICE_IME(" + label + ") -> 搜狗语音");
                        }
                    } catch (Throwable th) {
                        GboardTweaks.log("语音事件 hook 异常 (" + label + "): " + th);
                    }
                }
            });
            log("hook " + clsName + "." + methodName + "(" + label + ") ok");
        } catch (Throwable th) {
            log("hook " + clsName + "." + methodName + " 失败: " + th);
        }
    }

    private void hookVoiceEvent(ClassLoader classLoader, GboardProfile p) {
        hookVoiceEventTarget(classLoader, p.voiceEventClass, p.voiceEventConsumeMethod,
                "VoiceImeExtension.consumeEvent", p);
        if (GboardProfile.has(p.voiceInputHandlerClass) && GboardProfile.has(p.voiceInputHandlerMethod)
                && !p.voiceInputHandlerClass.equals(p.voiceEventClass)) {
            hookVoiceEventTarget(classLoader, p.voiceInputHandlerClass, p.voiceInputHandlerMethod,
                    "VoiceInputManagerWrapper", p);
        }
    }

    private void hookVoicePanel(ClassLoader classLoader, final GboardProfile p) {
        if (GboardProfile.has(p.voicePanelClass) && p.voicePanelControllerArgIndex >= 0) {
            final int ctrlArgIdx = p.voicePanelControllerArgIndex;
            try {
                XposedBridge.hookAllConstructors(XposedHelpers.findClass(p.voicePanelClass, classLoader), new XC_MethodHook() {
                    protected void afterHookedMethod(XC_MethodHook.MethodHookParam methodHookParam) {
                        try {
                            if (methodHookParam.args == null || methodHookParam.args.length <= ctrlArgIdx
                                    || methodHookParam.args[ctrlArgIdx] == null) {
                                return;
                            }
                            GboardTweaks.voiceController = methodHookParam.args[ctrlArgIdx];
                            GboardTweaks.voicePanelAt = System.currentTimeMillis();
                            GboardTweaks.log("抓到 Gboard 语音控制器: " + methodHookParam.args[ctrlArgIdx].getClass().getName());
                            if (!GboardTweaks.voice || GboardTweaks.voiceSession) {
                                return;
                            }
                            GboardTweaks.log("面板已创建 → 自动开始搜狗语音");
                            new Handler(Looper.getMainLooper()).post(new Runnable() {
                                @Override
                                public void run() {
                                    GboardTweaks.startBridge();
                                }
                            });
                        } catch (Throwable th) {
                            GboardTweaks.log("抓语音控制器失败: " + th);
                        }
                    }
                });
                log("hook " + p.voicePanelClass + ".<init> ok");
            } catch (Throwable th) {
                log("hook " + p.voicePanelClass + " 失败: " + th);
            }
        }
        if (GboardProfile.has(p.voiceControllerClass) && GboardProfile.has(p.voiceControllerFeedMethod)) {
            try {
                XposedBridge.hookAllMethods(XposedHelpers.findClass(p.voiceControllerClass, classLoader), p.voiceControllerFeedMethod, new XC_MethodHook() {
                    protected void beforeHookedMethod(XC_MethodHook.MethodHookParam methodHookParam) {
                        if (GboardTweaks.ownFeed || !GboardTweaks.voiceSession) {
                            return;
                        }
                        methodHookParam.setResult((Object) null);
                    }
                });
                log("hook " + p.voiceControllerClass + "." + p.voiceControllerFeedMethod + " ok");
            } catch (Throwable th2) {
                log("hook " + p.voiceControllerClass + "." + p.voiceControllerFeedMethod + " 失败: " + th2);
            }
        }
    }

    public static void loadState() {
        Context context = appCtx;
        if (context == null) {
            return;
        }
        try {
            SharedPreferences sharedPreferences = context.getSharedPreferences(PREF, 0);
            trad = sharedPreferences.getBoolean(KEY_TRAD, false);
            voice = sharedPreferences.getBoolean(KEY_VOICE, true);
            menuAtTop = sharedPreferences.getBoolean("menu_top", true);
        } catch (Throwable th) {
            log("读状态失败: " + th);
        }
    }

    public static void log(String str) {
        XposedBridge.log(TAG + ": " + str);
    }

    public static void registerReceiver() {
        Context context;
        if (receiverRegistered || (context = appCtx) == null) {
            return;
        }
        try {
            IntentFilter intentFilter = new IntentFilter();
            intentFilter.addAction(ACTION_REQUEST_MIC);
            intentFilter.addAction(ACTION_TOGGLE);
            intentFilter.addAction(ACTION_VOICE_ON);
            intentFilter.addAction(ACTION_VOICE_OFF);
            intentFilter.addAction(ACTION_STATUS);
            if (Build.VERSION.SDK_INT >= 33) {
                // RECEIVER_EXPORTED(2)：这样 adb shell 发的调试广播也能收到
                context.registerReceiver(new Control(), intentFilter, 2);
            } else {
                context.registerReceiver(new Control(), intentFilter);
            }
            receiverRegistered = true;
            log("control receiver registered");
        } catch (Throwable th) {
            log("注册广播失败: " + th);
        }
    }

    private static void reinitDecoder() {
        final Object obj = decoderProc;
        final Object[] objArr = decoderArgs;
        final GboardProfile p = activeProfile;
        if (obj == null || objArr == null) {
            log("reinitDecoder: 还没记录到初始化参数，下次弹键盘才生效");
            return;
        }
        if (p == null || !GboardProfile.has(p.decoderInitMethod)) {
            log("reinitDecoder: 缺少解码器初始化符号，跳过");
            return;
        }
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override
            public void run() {
                try {
                    XposedHelpers.callMethod(obj, p.decoderInitMethod, objArr);
                    GboardTweaks.log("reinitDecoder: 已重建解码参数");
                } catch (Throwable th) {
                    GboardTweaks.log("reinitDecoder 失败: " + th);
                }
            }
        });
    }

    private static boolean isVisible(View view) {
        return view != null && view.isAttachedToWindow() && view.isShown();
    }

    private static boolean closeAccessPanel(View panel) {
        Object manager = accessPointsManager;
        GboardProfile p = activeProfile;
        if (manager == null || p == null || !GboardProfile.has(p.apManagerControllerField)
                || !GboardProfile.has(p.apControllerPanelField)
                || !GboardProfile.has(p.apManagerClosePanelMethod)) {
            log("语音入口: 未找到 Gboard 菜单控制器");
            return false;
        }
        try {
            Object controller = XposedHelpers.getObjectField(manager, p.apManagerControllerField);
            if (XposedHelpers.getObjectField(controller, p.apControllerPanelField) != panel) {
                log("语音入口: Gboard 菜单控制器与当前面板不匹配");
                return false;
            }

            XposedHelpers.callMethod(manager, p.apManagerClosePanelMethod, true, true);
            log("语音入口: 已请求 Gboard 原生收起菜单");
            return true;
        } catch (Throwable t) {
            log("语音入口: 原生收起菜单失败: " + t);
            return false;
        }
    }

    public static void restorePanelHost() {
        try {
            Object obj = panelToolbar;
            if (obj instanceof View) {
                ((View) obj).setVisibility(0);
                log("restorePanelHost: 工具条已恢复");
            }
            for (View v : hiddenSiblings) {
                v.setVisibility(0);
            }
            hiddenSiblings.clear();
        } catch (Throwable th) {
            log("restorePanelHost 失败: " + th);
        }
        panelToolbar = null;
    }

    public static void saveState() {
        Context context = appCtx;
        if (context == null) {
            return;
        }
        try {
            context.getSharedPreferences(PREF, 0).edit().putBoolean(KEY_TRAD, trad).putBoolean(KEY_VOICE, voice).apply();
        } catch (Throwable th) {
            log("写状态失败: " + th);
        }
    }

    // The grid and the ordinary keyboard can each inflate a bar. Select the current window's row.
    private static View findToolbarInWindow(View root) {
        if (!(root instanceof ViewGroup) || !isVisible(root)) {
            return null;
        }
        ViewGroup parent = (ViewGroup) root;
        for (int index = 0; index < parent.getChildCount(); index++) {
            View child = parent.getChildAt(index);
            if (ACCESS_POINTS_BAR.equals(child.getClass().getName())) {
                // Candidate suggestions can hide the bar while its row stays visible.
                if (parent.isLaidOut() && parent.getWidth() > 0 && parent.getHeight() > 0) {
                    return child;
                }
            } else {
                View toolbar = findToolbarInWindow(child);
                if (toolbar != null) {
                    return toolbar;
                }
            }
        }
        return null;
    }

    private static boolean showBarInWindow(boolean allowDecorFallback) {
        try {
            Object obj = imeSvc;
            if (!(obj instanceof InputMethodService)) {
                return false;
            }
            InputMethodService inputMethodService = (InputMethodService) obj;
            Window window = inputMethodService.getWindow() == null ? null : inputMethodService.getWindow().getWindow();
            if (window == null) {
                return false;
            }
            View decorView = window.getDecorView();
            if (!(decorView instanceof ViewGroup)) {
                return false;
            }
            ViewGroup viewGroup = (ViewGroup) decorView;
            final View toolbar = findToolbarInWindow(viewGroup);
            if (toolbar == null && !allowDecorFallback) {
                return false;
            }
            float f = inputMethodService.getResources().getDisplayMetrics().density;
            View viewBuildBar = buildBarV2(inputMethodService, f);
            if (toolbar == null) {
                FrameLayout.LayoutParams layoutParams = new FrameLayout.LayoutParams(-1, (int) (f * 48.0f));
                layoutParams.gravity = 48;
                viewGroup.addView(viewBuildBar, layoutParams);
                panelBox = viewBuildBar;
                log("showBarInWindow: 没拿到工具条，贴窗口顶部");
                return true;
            }
            final ViewGroup barParent = (ViewGroup) toolbar.getParent();
            final boolean toolbarVisible = toolbar.getVisibility() == View.VISIBLE;
            final int height = toolbarVisible && toolbar.getHeight() > 0 ? toolbar.getHeight() : barParent.getHeight();

            // 关键：加在「工具条自己的父容器」里，用 parent 相对坐标 toolbar.getTop()，
            // 而不是窗口坐标 —— 窗口坐标在不同 App（adjustResize / 全屏）下会差一整屏。
            if (barParent instanceof FrameLayout) {
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, height);
                lp.gravity = 48;
                lp.topMargin = toolbarVisible ? Math.max(0, toolbar.getTop()) : 0;
                barParent.addView(viewBuildBar, lp);
            } else {
                barParent.addView(viewBuildBar, new ViewGroup.LayoutParams(-1, height));
            }

            viewBuildBar.post(new Runnable() {
                @Override
                public void run() {
                    try {
                        int top = toolbarVisible ? Math.max(0, toolbar.getTop()) : 0;
                        if (barParent instanceof FrameLayout) {
                            FrameLayout.LayoutParams p2 =
                                    new FrameLayout.LayoutParams(-1, toolbarVisible && toolbar.getHeight() > 0
                                            ? toolbar.getHeight() : height);
                            p2.gravity = 48;
                            p2.topMargin = top;
                            viewBuildBar.setLayoutParams(p2);
                        }
                        log("reposition: parentTop=" + top + " toolbarH=" + toolbar.getHeight()
                                + " parentH=" + barParent.getHeight()
                                + " parent=" + barParent.getClass().getSimpleName());
                    } catch (Throwable th) {
                        log("reposition 失败: " + th);
                    }
                }
            });
            panelToolbar = toolbarVisible ? toolbar : null;
            panelBox = viewBuildBar;
            // 用 INVISIBLE 而不是 GONE：保留这一行的高度，我们的条正好盖住它
            if (toolbarVisible) {
                toolbar.setVisibility(View.INVISIBLE);
            }
            // 同一行两侧还有 Gboard 自己的按钮（九宫格/麦克风），一起藏掉才像原生的整条
            try {
                if (barParent.getParent() instanceof ViewGroup) {
                    ViewGroup gp = (ViewGroup) barParent.getParent();
                    hiddenSiblings.clear();
                    for (int i = 0; i < gp.getChildCount(); i++) {
                        View c = gp.getChildAt(i);
                        if (c != barParent && c.getVisibility() == 0) {
                            c.setVisibility(4);
                            hiddenSiblings.add(c);
                        }
                    }
                    log("showBarInWindow: 同时隐藏了 " + hiddenSiblings.size() + " 个同行按钮");
                }
            } catch (Throwable ignored) {
            }
            log("showBarInWindow: 已插入工具条父容器 (parent="
                    + barParent.getClass().getSimpleName() + " top=" + toolbar.getTop()
                    + " h=" + height + ")");
            return true;
        } catch (Throwable th) {
            log("showBarInWindow 失败: " + th);
            return false;
        }
    }

    public static void showComposing(String str) {
        if (str == null || str.length() == 0) {
            return;
        }
        lastPartialAt = System.currentTimeMillis();
        if (voiceController != null) {
            feedPanel(str);
        } else {
            updatePanel(str);
        }
    }

    private static boolean showPanel() {
        if (voiceController != null && System.currentTimeMillis() - voicePanelAt < 8000) {
            log("使用 Gboard 自带语音面板");
            return true;
        }
        return showBarInWindow(true);
    }

    public static void startBridge() {
        Handler main = new Handler(Looper.getMainLooper());
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post(GboardTweaks::startBridge);
            return;
        }
        if (appCtx == null || voiceSession || pendingToolbarStart != null || activeSession != null) {
            return;
        }
        if (!hasMicPermission()) {
            log("startBridge: 缺少 RECORD_AUDIO 权限，直接调起原生授权弹窗");
            View panel = accessPointsPanel;
            if (isVisible(panel)) {
                closeAccessPanel(panel);
            }
            requestMicPermission();
            return;
        }

        View panel = accessPointsPanel;
        if (isVisible(panel)) {
            if (closeAccessPanel(panel)) {
                waitForVoiceToolbar(main);
            } else {
                toast("无法收起 Gboard 菜单，请关闭菜单后重试");
            }
            return;
        }

        Object service = imeSvc;
        if (service instanceof InputMethodService && !((InputMethodService) service).isInputViewShown()) {
            ((InputMethodService) service).requestShowSelf(0);
            waitForVoiceToolbar(main);
            return;
        }
        if (showPanel()) {
            beginVoiceSession();
        } else {
            waitForVoiceToolbar(main);
        }
    }

    private static void waitForVoiceToolbar(Handler main) {
        long deadline = SystemClock.uptimeMillis() + 2000;
        pendingToolbarStart = new Runnable() {
            @Override
            public void run() {
                if (pendingToolbarStart != this) {
                    return;
                }
                Object service = imeSvc;
                if (service instanceof InputMethodService && ((InputMethodService) service).isInputViewShown()
                        && !isVisible(accessPointsPanel) && showBarInWindow(false)) {
                    pendingToolbarStart = null;
                    log("语音入口: 普通键盘工具条就绪");
                    beginVoiceSession();
                    return;
                }
                if (SystemClock.uptimeMillis() >= deadline) {
                    pendingToolbarStart = null;
                    log("语音入口: 等待普通键盘工具条超时");
                    toast("键盘未就绪，请重试");
                    return;
                }
                main.postDelayed(this, 32);
            }
        };
        main.post(pendingToolbarStart);
    }

    private static void beginVoiceSession() {
        Context ctx = voiceContext();
        if (ctx == null
                || ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            log("Gboard 缺少 RECORD_AUDIO 权限");
            finishVoiceSession();
            toast("请先在系统设置中授予 Gboard 麦克风权限");
            return;
        }
        pendingRecord = true;
        voiceSession = true;
        lastPartialAt = System.currentTimeMillis();
        Handler main = new Handler(Looper.getMainLooper());
        final SogouVoiceSession[] holder = new SogouVoiceSession[1];
        SogouVoiceSession session = new SogouVoiceSession(ctx, new SogouVoiceSession.Callback() {
            @Override
            public void onState(String status) {
                main.post(() -> {
                    if (activeSession != holder[0]) {
                        return;
                    }
                    log("语音状态: " + status);
                    if (status != null && (status.startsWith("识别失败") || status.startsWith("录音异常")
                            || status.startsWith("无法打开麦克风") || status.startsWith("系统已静音"))) {
                        toast(status);
                    }
                });
            }

            @Override
            public void onPartial(String text) {
                main.post(() -> {
                    if (activeSession == holder[0] && voiceSession) {
                        showComposing(text);
                    }
                });
            }

            @Override
            public void onFinal(String text) {
                main.post(() -> {
                    if (activeSession == holder[0]) {
                        commitText(text);
                    }
                });
            }

            @Override
            public void onEnded() {
                main.post(() -> {
                    if (activeSession == holder[0]) {
                        finishVoiceSession();
                    }
                });
            }
        });
        holder[0] = session;
        activeSession = session;
        log("开始 Gboard 进程内搜狗语音会话");
        session.start();
        main.postDelayed(() -> {
            if (activeSession == session && pendingRecord && System.currentTimeMillis() - lastPartialAt >= 15000) {
                log("15 秒没有识别结果，自动停止");
                stopVoice();
            }
        }, 16000);
    }

    public static void stopVoice() {
        pendingToolbarStart = null;
        pendingRecord = false;
        voiceSession = false;
        hidePanel();
        SogouVoiceSession session = activeSession;
        if (session == null) {
            finishVoiceSession();
        } else {
            session.requestStop();
            log("已请求停止录音");
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                if (activeSession == session) {
                    finishVoiceSession();
                }
            }, 2500);
        }
        toast("已停止");
    }

    public static void toast(final String str) {
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override
            public void run() {
                Context context = GboardTweaks.appCtx;
                if (context != null) {
                    Toast.makeText(context, str, 0).show();
                }
            }
        });
    }

    public static void toggleTraditional() {
        trad = !trad;
        saveState();
        applyNativePref(trad);
        toast(trad ? "繁體輸入：開" : "簡體輸入：開");
        log("trad = " + trad + " (已写入 Gboard 原生开关)");
        reinitDecoder();
    }

    private static void updatePanel(final String str) {
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override
            public void run() {
                TextView textView = GboardTweaks.panelText;
                if (textView != null) {
                    textView.setText(str);
                }
            }
        });
    }

    private static File resolveCacheFile(ApplicationInfo appInfo) {
        if (appInfo == null) {
            return null;
        }
        String base = null;
        if (Build.VERSION.SDK_INT >= 24 && GboardProfile.has(appInfo.deviceProtectedDataDir)) {
            base = appInfo.deviceProtectedDataDir;
        }
        if (!GboardProfile.has(base) && GboardProfile.has(appInfo.dataDir)) {
            base = appInfo.dataDir;
        }
        if (!GboardProfile.has(base)) {
            return null;
        }
        return new File(new File(base, "cache"), PROFILE_CACHE_NAME);
    }

    private static GboardProfile resolveProfile(XC_LoadPackage.LoadPackageParam lpparam) {
        ApplicationInfo ai = lpparam.appInfo;
        if (ai == null || !GboardProfile.has(ai.sourceDir)) {
            log("无法获取 Gboard APK 路径 (appInfo.sourceDir 为空)");
            return null;
        }
        File apkFile = new File(ai.sourceDir);
        File cacheFile = resolveCacheFile(ai);
        try {
            GboardProfile p = GboardResolver.resolve(apkFile, "", 0L, 0L, cacheFile);
            log("profile 已解析: " + p.summary());
            List<String> missing = p.missingFields();
            if (!missing.isEmpty()) {
                log("profile 缺失特征 (" + missing.size() + "): " + missing);
            }
            return p;
        } catch (Throwable t) {
            log("解析 Gboard profile 失败: " + t);
            return null;
        }
    }

    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam loadPackageParam) {
        if (!GB.equals(loadPackageParam.packageName)) {
            return;
        }
        try {
            log("loaded into " + loadPackageParam.packageName + " (" + loadPackageParam.processName + ")");
            targetCl = loadPackageParam.classLoader;

            hookPermissionActivity();
            hookApplicationContext(loadPackageParam.processName);

            GboardProfile p = resolveProfile(loadPackageParam);
            activeProfile = p;

            hookBarContext(loadPackageParam.classLoader);
            if (p == null) {
                log("未获得有效 GboardProfile，已安全跳过全部内部 Hook");
                return;
            }

            if (p.supportsTraditional()) {
                hookPrefRead(loadPackageParam.classLoader, p);
                hookDecoderFlag(loadPackageParam.classLoader, p);
                hookDecoderInit(loadPackageParam.classLoader, p);
            } else {
                log("跳过繁简切换 Hook（当前版本特征不完整）");
            }

            hookImeService(loadPackageParam.classLoader, p);
            hookConnectionCapture(loadPackageParam.classLoader, p);
            hookAccessPoints(loadPackageParam.classLoader, p);
            hookVoicePanel(loadPackageParam.classLoader, p);
            hookMicKey(loadPackageParam.classLoader, p);
        } catch (Throwable th) {
            log("handleLoadPackage 异常: " + th);
        }
    }
}

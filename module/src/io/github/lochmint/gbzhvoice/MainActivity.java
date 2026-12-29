package io.github.lochmint.gbzhvoice;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/** 模块状态页和 Gboard 测试输入框。 */
public final class MainActivity extends Activity {

    private static final String GBOARD = "com.google.android.inputmethod.latin";

    private TextView status;
    private Button permissionButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(56, 96, 56, 56);

        TextView title = new TextView(this);
        title.setText("Gboard 增强");
        title.setTextSize(22);
        root.addView(title);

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

        permissionButton = button("前往授予 Gboard 麦克风权限", view -> openGboardSettings());
        root.addView(permissionButton);

        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private boolean isGboardInstalled() {
        try {
            getPackageManager().getPackageInfo(GBOARD, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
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

    private void openGboardSettings() {
        try {
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + GBOARD));
            startActivity(intent);
        } catch (RuntimeException e) {
            Toast.makeText(this, "无法打开 Gboard 设置，请手动前往系统设置授予麦克风权限",
                    Toast.LENGTH_LONG).show();
        }
    }

    private void refresh() {
        boolean installed = isGboardInstalled();
        boolean mic = installed && hasGboardMic();
        permissionButton.setVisibility((installed && !mic) ? View.VISIBLE : View.GONE);
        String micState = !installed ? "未检测到 Gboard" : (mic ? "已授予" : "未授予");
        status.setText("Gboard 麦克风权限：" + micState
                + "\n语音模式：Gboard 进程内直连（重启即用，无需后台进程）"
                + "\n\n录音与搜狗识别直接在 Gboard 进程内执行，需确保 Gboard 已授予麦克风与联网权限。"
                + "快捷按钮的位置可在 Gboard 工具栏的编辑页调整。");
    }
}

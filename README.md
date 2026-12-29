# Gboard_zhVoice

一个第三方 LSPosed 模块，为 Gboard 添加搜狗语音输入，并在工具栏菜单中提供繁简中文快捷切换按钮。

> **版本适配：** 模块内置已完整验证的 Gboard 18.8.4（`18.8.4.1022711984`）配置，并支持对其他 Gboard 版本（如 17.x、18.x 及后续版本）进行**运行时动态特征自动适配与本地缓存**（仅在 Gboard 升级后首次扫描一次）。打开「Gboard 增强」即可实时查看当前已安装 Gboard 版本的适配状态。

- **搜狗语音输入** · 点击「语音输入」后直接在 Gboard 进程内开始录音与识别，识别结果输入当前编辑框。重启后即可直接使用，无需模块后台常驻。
- **繁简中文切换** · 点击「繁体中文」可切换简体与繁体输入。两个按钮都可在 Gboard 的工具栏编辑界面拖放，位置由 Gboard 保存。
- **跨版本自动适配** · 内置快速通道与自动特征解析结合，零第三方依赖、纯 Java 实现，无额外 `.so` 体积开销。若某版本结构变动导致部分特征未命中，模块会自动跳过对应子功能并在状态页提示缺失项，避免影响 Gboard 正常打字。

## 下载

[下载 Gboard_zhVoice-v1.1.0.apk](https://github.com/lochmint/Gboard_zhVoice/releases/download/v1.1.0/Gboard_zhVoice-v1.1.0.apk)

## 维护说明

本仓库按现状分享，作者没有后续维护或更新计划。遇到 Bug、功能失效，或想针对特殊版本扩展适配，欢迎直接 Fork，自行修改和维护。

## 安装与使用

已在 Android 16 上验证 Gboard 18.8.4（内置适配）与 Gboard 17.0.9（动态特征自动适配）。

1. 安装模块 APK，在 LSPosed 启用模块，确认推荐作用域 Gboard（`com.google.android.inputmethod.latin`）已勾选，然后重启 Gboard 进程。
2. 打开「Gboard 增强」，确认当前 Gboard 版本显示「已内置适配」或「已自动动态适配」，并确保已在系统设置中为 Gboard 授予麦克风权限且允许联网。
3. 在 Gboard 的九宫格菜单中选择「语音输入」或「繁体中文」。搜狗语音默认开启。此前已保存的关闭选择会保留。

语音输入会把会话中的录音发送到搜狗语音识别服务。

## 语音模式

- **Gboard 进程内直连** · 录音与搜狗流式识别直接在 Gboard 进程内按需执行，不依赖模块自身后台进程、跨包绑定或开机广播，手机重启后首次点击语音即可直接使用。

## 构建

需要 Python 3、JDK 21、Android SDK Platform 35 和 Build-Tools 35.0.0。设置环境变量 `JAVA_HOME` 和 `ANDROID_SDK_ROOT`（或 `ANDROID_HOME`），再运行下面的命令。

```sh
python tools/build_module.py
```

APK 输出到 `build/GboardTweaks.apk`。首次构建会生成本地调试签名密钥，后续构建会复用它。

如需使用正式签名，构建前设置以下环境变量（密钥库须已存在，脚本不会创建或覆盖它）：

- `GBOARD_KEYSTORE`：密钥库路径
- `GBOARD_KEYSTORE_PASS`：密钥库密码
- `GBOARD_KEY_ALIAS`：密钥别名
- `GBOARD_KEY_PASS`：密钥密码（可选，默认与 `GBOARD_KEYSTORE_PASS` 相同）

### 正式版发布

正式版通过推送 `v*` 标签（如 `git tag v1.0.1 && git push origin v1.0.1`）触发 [`.github/workflows/release.yml`](.github/workflows/release.yml)。GitHub Actions 使用仓库 Secrets 中的固定正式签名密钥（`SIGNING_KEY_BASE64`、`KEYSTORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD`）自动构建、签名、校验并发布 Release。Secrets 缺失时工作流会直接失败，不会改用调试密钥。也可以手动运行该工作流（`workflow_dispatch`），它只构建、签名并上传 Artifact，不发布 Release，适合用来验证密钥和构建流程。

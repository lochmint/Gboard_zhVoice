package io.github.lochmint.gbzhvoice;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Properties;

/**
 * 封装所有随 Gboard 版本变化的资源 ID 与混淆符号（类名、方法名、字段名），
 * 支持内置已验证快速通道与 Properties 本地缓存序列化。
 */
public final class GboardProfile {

    public static final int SCHEMA_VERSION = 1;

    public static final String SOURCE_BUILTIN = "builtin";
    public static final String SOURCE_CACHE = "cache";
    public static final String SOURCE_DYNAMIC = "dynamic";

    public static final String BUILTIN_18_8_4_PREFIX = "18.8.4.1022711984";
    public static final String BUILTIN_18_8_4_FULL = "18.8.4.1022711984-release-arm64-v8a";

    // 元数据
    public int schemaVersion = SCHEMA_VERSION;
    public String versionName = "";
    public long versionCode = 0L;
    public long lastUpdateTime = 0L;
    public long apkSize = 0L;
    public long apkMtime = 0L;
    public String source = SOURCE_DYNAMIC;
    public long resolveTimeMs = 0L;

    // 6 个资源 ID
    public int resScTc = 0;
    public int resAccessPointsOrder = 0;
    public int resFoldableAccessPointsOrder = 0;
    public int resLabelTrad = 0;
    public int resLabelVoice = 0;
    public int resAccessPointIds = 0;

    // 繁简切换（AbstractHmmChineseDecodeProcessor + 偏好读写）
    public String decoderFlagMethod = "";
    public String decoderInitMethod = "";
    public String prefReadClass = "";
    public String prefReadBoolMethod = "";
    public String prefReadStringMethod = "";
    public String prefManagerClass = "";
    public String prefManagerGetMethod = "";
    public String prefManagerSetBoolMethod = "";

    // IME 服务与 InputConnection 工具
    public String imeServiceClass = "";
    public String inputConnUtilClass = "";
    public String inputConnCommitMethod = "";

    // 语音劫持与面板
    public String micKeyClass = "";
    public String micKeySendMethod = "";
    public String voiceEventClass = "";
    public String voiceEventConsumeMethod = "";
    public String voiceEventKeyCodeMethod = "";
    /** 可选：若 voiceEventKeyCodeMethod 返回对象而非 int，则从此 int 字段读取 keyCode。 */
    public String voiceEventKeyCodeField = "";
    /** 可选：VoiceInputManagerWrapper 事件处理类与方法（补全 Google 语音已启用时的拦截）。 */
    public String voiceInputHandlerClass = "";
    public String voiceInputHandlerMethod = "";
    public String voiceFeedModeClass = "";
    public String voiceFeedModeField = "";
    public String voiceControllerClass = "";
    public String voiceControllerFeedMethod = "";
    public String voicePanelClass = "";
    public int voicePanelControllerArgIndex = 1;

    // AccessPoints 快捷入口、面板与排序
    public String apItemClass = "";
    public String apItemNewBuilderMethod = "";
    public String apBuilderSetIdMethod = "";
    public String apBuilderIconField = "";
    public String apBuilderSetLabelMethod = "";
    public String apBuilderSetActionMethod = "";
    public String apBuilderPutExtraMethod = "";
    public String apBuilderBuildMethod = "";
    public String apManagerClass = "";
    public String apManagerControllerField = "";
    public String apManagerClosePanelMethod = "";
    public String apControllerClass = "";
    public String apControllerBarField = "";
    public String apControllerPanelField = "";
    public String apControllerOrderField = "";
    public String apControllerRegistryField = "";
    public String apControllerRegisterMethod = "";
    public String apControllerRemoveMethod = "";
    public String apControllerVisibleItemsMethod = "";
    public String apControllerMoveMethod = "";
    public String apControllerOpenPanelMethod = "";
    public String apControllerUpdateMethod = "";
    public String apOrderPrefsField = "";
    public String apOrderDeviceModeField = "";
    public String apBarPinnedCountMethod = "";
    public String apPanelSetItemsMethod = "";

    public static boolean matchesBuildPrefix(String versionName, String buildPrefix) {
        if (versionName == null || buildPrefix == null || !versionName.startsWith(buildPrefix)) {
            return false;
        }
        int end = buildPrefix.length();
        return versionName.length() == end || !Character.isDigit(versionName.charAt(end));
    }

    /** 命中内置已完整验证的静态 Profile 快速通道；未命中返回 null。 */
    public static GboardProfile findBuiltIn(String versionName) {
        if (matchesBuildPrefix(versionName, BUILTIN_18_8_4_PREFIX)) {
            return createBuiltIn1884(versionName);
        }
        return null;
    }

    public static GboardProfile createBuiltIn1884(String actualVersionName) {
        GboardProfile p = new GboardProfile();
        p.schemaVersion = SCHEMA_VERSION;
        p.versionName = nonNull(actualVersionName).isEmpty() ? BUILTIN_18_8_4_FULL : actualVersionName;
        p.source = SOURCE_BUILTIN;

        p.resAccessPointIds = 0x7f0300d9;
        p.resAccessPointsOrder = 0x7f1408eb;
        p.resFoldableAccessPointsOrder = 0x7f140988;
        p.resLabelTrad = 0x7f140cb7;
        p.resLabelVoice = 0x7f140cc6;
        p.resScTc = 0x7f140963;

        p.decoderFlagMethod = "a";
        p.decoderInitMethod = "af";
        p.prefReadClass = "cgm";
        p.prefReadBoolMethod = "x";
        p.prefReadStringMethod = "o";
        p.prefManagerClass = "qzo";
        p.prefManagerGetMethod = "I";
        p.prefManagerSetBoolMethod = "f";

        p.imeServiceClass = "pkl";
        p.inputConnUtilClass = "pfx";
        p.inputConnCommitMethod = "f";

        p.micKeyClass = "krn";
        p.micKeySendMethod = "g";
        p.voiceEventClass = "kud";
        p.voiceEventConsumeMethod = "m";
        p.voiceEventKeyCodeMethod = "a";
        p.voiceEventKeyCodeField = "";
        p.voiceInputHandlerClass = "";
        p.voiceInputHandlerMethod = "";
        p.voiceFeedModeClass = "pwb";
        p.voiceFeedModeField = "c";
        p.voiceControllerClass = "koa";
        p.voiceControllerFeedMethod = "h";
        p.voicePanelClass = "koh";
        p.voicePanelControllerArgIndex = 1;

        p.apItemClass = "mvf";
        p.apItemNewBuilderMethod = "c";
        p.apBuilderSetIdMethod = "l";
        p.apBuilderIconField = "c";
        p.apBuilderSetLabelMethod = "j";
        p.apBuilderSetActionMethod = "q";
        p.apBuilderPutExtraMethod = "c";
        p.apBuilderBuildMethod = "a";
        p.apManagerClass = "myn";
        p.apManagerControllerField = "r";
        p.apManagerClosePanelMethod = "x";
        p.apControllerClass = "myh";
        p.apControllerBarField = "j";
        p.apControllerPanelField = "v";
        p.apControllerOrderField = "g";
        p.apControllerRegistryField = "h";
        p.apControllerRegisterMethod = "g";
        p.apControllerRemoveMethod = "c";
        p.apControllerVisibleItemsMethod = "w";
        p.apControllerMoveMethod = "x";
        p.apControllerOpenPanelMethod = "F";
        p.apControllerUpdateMethod = "G";
        p.apOrderPrefsField = "h";
        p.apOrderDeviceModeField = "g";
        p.apBarPinnedCountMethod = "c";
        p.apPanelSetItemsMethod = "l";
        return p;
    }

    public boolean supportsTraditional() {
        return resScTc != 0
                && has(decoderFlagMethod)
                && has(decoderInitMethod)
                && has(prefReadClass)
                && has(prefReadBoolMethod)
                && has(prefManagerClass)
                && has(prefManagerGetMethod)
                && has(prefManagerSetBoolMethod);
    }

    public boolean supportsAccessPoints() {
        return resAccessPointIds != 0
                && resLabelTrad != 0
                && resLabelVoice != 0
                && has(apItemClass)
                && has(apItemNewBuilderMethod)
                && has(apBuilderSetIdMethod)
                && has(apBuilderIconField)
                && has(apBuilderSetLabelMethod)
                && has(apBuilderSetActionMethod)
                && has(apBuilderPutExtraMethod)
                && has(apBuilderBuildMethod)
                && has(apManagerClass)
                && has(apManagerControllerField)
                && has(apManagerClosePanelMethod)
                && has(apControllerClass)
                && has(apControllerPanelField)
                && has(apControllerRegistryField)
                && has(apControllerRegisterMethod)
                && has(apControllerRemoveMethod)
                && has(apPanelSetItemsMethod);
    }

    public boolean supportsAccessPointsOrder() {
        return supportsAccessPoints()
                && resAccessPointsOrder != 0
                && resFoldableAccessPointsOrder != 0
                && has(prefReadStringMethod)
                && has(apControllerBarField)
                && has(apControllerOrderField)
                && has(apControllerVisibleItemsMethod)
                && has(apControllerMoveMethod)
                && has(apControllerOpenPanelMethod)
                && has(apControllerUpdateMethod)
                && has(apOrderPrefsField)
                && has(apOrderDeviceModeField)
                && has(apBarPinnedCountMethod);
    }

    public boolean supportsVoice() {
        boolean hasTrigger = (has(micKeyClass) && has(micKeySendMethod))
                || (has(voiceEventClass) && has(voiceEventConsumeMethod) && has(voiceEventKeyCodeMethod))
                || (has(voiceInputHandlerClass) && has(voiceInputHandlerMethod) && has(voiceEventKeyCodeMethod));
        return has(imeServiceClass)
                && has(inputConnUtilClass)
                && has(inputConnCommitMethod)
                && hasTrigger
                && has(voiceFeedModeClass)
                && has(voiceFeedModeField)
                && has(voiceControllerClass)
                && has(voiceControllerFeedMethod)
                && has(voicePanelClass)
                && voicePanelControllerArgIndex >= 0;
    }

    public boolean isComplete() {
        return missingFields().isEmpty();
    }

    public List<String> missingFields() {
        List<String> m = new ArrayList<>();
        if (resScTc == 0) m.add("resScTc");
        if (resAccessPointsOrder == 0) m.add("resAccessPointsOrder");
        if (resFoldableAccessPointsOrder == 0) m.add("resFoldableAccessPointsOrder");
        if (resLabelTrad == 0) m.add("resLabelTrad");
        if (resLabelVoice == 0) m.add("resLabelVoice");
        if (resAccessPointIds == 0) m.add("resAccessPointIds");

        req(m, "decoderFlagMethod", decoderFlagMethod);
        req(m, "decoderInitMethod", decoderInitMethod);
        req(m, "prefReadClass", prefReadClass);
        req(m, "prefReadBoolMethod", prefReadBoolMethod);
        req(m, "prefReadStringMethod", prefReadStringMethod);
        req(m, "prefManagerClass", prefManagerClass);
        req(m, "prefManagerGetMethod", prefManagerGetMethod);
        req(m, "prefManagerSetBoolMethod", prefManagerSetBoolMethod);

        req(m, "imeServiceClass", imeServiceClass);
        req(m, "inputConnUtilClass", inputConnUtilClass);
        req(m, "inputConnCommitMethod", inputConnCommitMethod);

        req(m, "micKeyClass", micKeyClass);
        req(m, "micKeySendMethod", micKeySendMethod);
        req(m, "voiceEventClass", voiceEventClass);
        req(m, "voiceEventConsumeMethod", voiceEventConsumeMethod);
        req(m, "voiceEventKeyCodeMethod", voiceEventKeyCodeMethod);
        req(m, "voiceFeedModeClass", voiceFeedModeClass);
        req(m, "voiceFeedModeField", voiceFeedModeField);
        req(m, "voiceControllerClass", voiceControllerClass);
        req(m, "voiceControllerFeedMethod", voiceControllerFeedMethod);
        req(m, "voicePanelClass", voicePanelClass);

        req(m, "apItemClass", apItemClass);
        req(m, "apItemNewBuilderMethod", apItemNewBuilderMethod);
        req(m, "apBuilderSetIdMethod", apBuilderSetIdMethod);
        req(m, "apBuilderIconField", apBuilderIconField);
        req(m, "apBuilderSetLabelMethod", apBuilderSetLabelMethod);
        req(m, "apBuilderSetActionMethod", apBuilderSetActionMethod);
        req(m, "apBuilderPutExtraMethod", apBuilderPutExtraMethod);
        req(m, "apBuilderBuildMethod", apBuilderBuildMethod);
        req(m, "apManagerClass", apManagerClass);
        req(m, "apManagerControllerField", apManagerControllerField);
        req(m, "apManagerClosePanelMethod", apManagerClosePanelMethod);
        req(m, "apControllerClass", apControllerClass);
        req(m, "apControllerBarField", apControllerBarField);
        req(m, "apControllerPanelField", apControllerPanelField);
        req(m, "apControllerOrderField", apControllerOrderField);
        req(m, "apControllerRegistryField", apControllerRegistryField);
        req(m, "apControllerRegisterMethod", apControllerRegisterMethod);
        req(m, "apControllerRemoveMethod", apControllerRemoveMethod);
        req(m, "apControllerVisibleItemsMethod", apControllerVisibleItemsMethod);
        req(m, "apControllerMoveMethod", apControllerMoveMethod);
        req(m, "apControllerOpenPanelMethod", apControllerOpenPanelMethod);
        req(m, "apControllerUpdateMethod", apControllerUpdateMethod);
        req(m, "apOrderPrefsField", apOrderPrefsField);
        req(m, "apOrderDeviceModeField", apOrderDeviceModeField);
        req(m, "apBarPinnedCountMethod", apBarPinnedCountMethod);
        req(m, "apPanelSetItemsMethod", apPanelSetItemsMethod);
        return Collections.unmodifiableList(m);
    }

    public boolean matchesVersion(String targetVersionName, long targetVersionCode,
                                  long targetLastUpdateTime, long targetApkSize, long targetApkMtime) {
        if (schemaVersion != SCHEMA_VERSION) {
            return false;
        }
        if (has(targetVersionName) && has(versionName) && !targetVersionName.equals(versionName)) {
            return false;
        }
        if (targetVersionCode > 0 && versionCode > 0 && targetVersionCode != versionCode) {
            return false;
        }
        if (targetLastUpdateTime > 0 && lastUpdateTime > 0 && targetLastUpdateTime != lastUpdateTime) {
            return false;
        }
        if (targetApkSize > 0 && apkSize > 0 && targetApkSize != apkSize) {
            return false;
        }
        if (targetApkMtime > 0 && apkMtime > 0 && targetApkMtime != apkMtime) {
            return false;
        }
        // 至少要有版本号或 APK 文件指纹之一参与校验
        return (has(targetVersionName) && has(versionName))
                || (targetApkSize > 0 && apkSize > 0 && targetApkMtime > 0 && apkMtime > 0);
    }

    public Properties toProperties() {
        Properties p = new Properties();
        p.setProperty("schemaVersion", Integer.toString(schemaVersion));
        p.setProperty("versionName", nonNull(versionName));
        p.setProperty("versionCode", Long.toString(versionCode));
        p.setProperty("lastUpdateTime", Long.toString(lastUpdateTime));
        p.setProperty("apkSize", Long.toString(apkSize));
        p.setProperty("apkMtime", Long.toString(apkMtime));
        p.setProperty("source", nonNull(source));
        p.setProperty("resolveTimeMs", Long.toString(resolveTimeMs));

        p.setProperty("resScTc", hex(resScTc));
        p.setProperty("resAccessPointsOrder", hex(resAccessPointsOrder));
        p.setProperty("resFoldableAccessPointsOrder", hex(resFoldableAccessPointsOrder));
        p.setProperty("resLabelTrad", hex(resLabelTrad));
        p.setProperty("resLabelVoice", hex(resLabelVoice));
        p.setProperty("resAccessPointIds", hex(resAccessPointIds));

        p.setProperty("decoderFlagMethod", nonNull(decoderFlagMethod));
        p.setProperty("decoderInitMethod", nonNull(decoderInitMethod));
        p.setProperty("prefReadClass", nonNull(prefReadClass));
        p.setProperty("prefReadBoolMethod", nonNull(prefReadBoolMethod));
        p.setProperty("prefReadStringMethod", nonNull(prefReadStringMethod));
        p.setProperty("prefManagerClass", nonNull(prefManagerClass));
        p.setProperty("prefManagerGetMethod", nonNull(prefManagerGetMethod));
        p.setProperty("prefManagerSetBoolMethod", nonNull(prefManagerSetBoolMethod));

        p.setProperty("imeServiceClass", nonNull(imeServiceClass));
        p.setProperty("inputConnUtilClass", nonNull(inputConnUtilClass));
        p.setProperty("inputConnCommitMethod", nonNull(inputConnCommitMethod));

        p.setProperty("micKeyClass", nonNull(micKeyClass));
        p.setProperty("micKeySendMethod", nonNull(micKeySendMethod));
        p.setProperty("voiceEventClass", nonNull(voiceEventClass));
        p.setProperty("voiceEventConsumeMethod", nonNull(voiceEventConsumeMethod));
        p.setProperty("voiceEventKeyCodeMethod", nonNull(voiceEventKeyCodeMethod));
        p.setProperty("voiceEventKeyCodeField", nonNull(voiceEventKeyCodeField));
        p.setProperty("voiceInputHandlerClass", nonNull(voiceInputHandlerClass));
        p.setProperty("voiceInputHandlerMethod", nonNull(voiceInputHandlerMethod));
        p.setProperty("voiceFeedModeClass", nonNull(voiceFeedModeClass));
        p.setProperty("voiceFeedModeField", nonNull(voiceFeedModeField));
        p.setProperty("voiceControllerClass", nonNull(voiceControllerClass));
        p.setProperty("voiceControllerFeedMethod", nonNull(voiceControllerFeedMethod));
        p.setProperty("voicePanelClass", nonNull(voicePanelClass));
        p.setProperty("voicePanelControllerArgIndex", Integer.toString(voicePanelControllerArgIndex));

        p.setProperty("apItemClass", nonNull(apItemClass));
        p.setProperty("apItemNewBuilderMethod", nonNull(apItemNewBuilderMethod));
        p.setProperty("apBuilderSetIdMethod", nonNull(apBuilderSetIdMethod));
        p.setProperty("apBuilderIconField", nonNull(apBuilderIconField));
        p.setProperty("apBuilderSetLabelMethod", nonNull(apBuilderSetLabelMethod));
        p.setProperty("apBuilderSetActionMethod", nonNull(apBuilderSetActionMethod));
        p.setProperty("apBuilderPutExtraMethod", nonNull(apBuilderPutExtraMethod));
        p.setProperty("apBuilderBuildMethod", nonNull(apBuilderBuildMethod));
        p.setProperty("apManagerClass", nonNull(apManagerClass));
        p.setProperty("apManagerControllerField", nonNull(apManagerControllerField));
        p.setProperty("apManagerClosePanelMethod", nonNull(apManagerClosePanelMethod));
        p.setProperty("apControllerClass", nonNull(apControllerClass));
        p.setProperty("apControllerBarField", nonNull(apControllerBarField));
        p.setProperty("apControllerPanelField", nonNull(apControllerPanelField));
        p.setProperty("apControllerOrderField", nonNull(apControllerOrderField));
        p.setProperty("apControllerRegistryField", nonNull(apControllerRegistryField));
        p.setProperty("apControllerRegisterMethod", nonNull(apControllerRegisterMethod));
        p.setProperty("apControllerRemoveMethod", nonNull(apControllerRemoveMethod));
        p.setProperty("apControllerVisibleItemsMethod", nonNull(apControllerVisibleItemsMethod));
        p.setProperty("apControllerMoveMethod", nonNull(apControllerMoveMethod));
        p.setProperty("apControllerOpenPanelMethod", nonNull(apControllerOpenPanelMethod));
        p.setProperty("apControllerUpdateMethod", nonNull(apControllerUpdateMethod));
        p.setProperty("apOrderPrefsField", nonNull(apOrderPrefsField));
        p.setProperty("apOrderDeviceModeField", nonNull(apOrderDeviceModeField));
        p.setProperty("apBarPinnedCountMethod", nonNull(apBarPinnedCountMethod));
        p.setProperty("apPanelSetItemsMethod", nonNull(apPanelSetItemsMethod));
        return p;
    }

    public static GboardProfile fromProperties(Properties p) {
        GboardProfile out = new GboardProfile();
        out.schemaVersion = parseInt(p.getProperty("schemaVersion"), 0);
        out.versionName = nonNull(p.getProperty("versionName"));
        out.versionCode = parseLong(p.getProperty("versionCode"), 0L);
        out.lastUpdateTime = parseLong(p.getProperty("lastUpdateTime"), 0L);
        out.apkSize = parseLong(p.getProperty("apkSize"), 0L);
        out.apkMtime = parseLong(p.getProperty("apkMtime"), 0L);
        out.source = nonNull(p.getProperty("source"));
        out.resolveTimeMs = parseLong(p.getProperty("resolveTimeMs"), 0L);

        out.resScTc = parseHex(p.getProperty("resScTc"));
        out.resAccessPointsOrder = parseHex(p.getProperty("resAccessPointsOrder"));
        out.resFoldableAccessPointsOrder = parseHex(p.getProperty("resFoldableAccessPointsOrder"));
        out.resLabelTrad = parseHex(p.getProperty("resLabelTrad"));
        out.resLabelVoice = parseHex(p.getProperty("resLabelVoice"));
        out.resAccessPointIds = parseHex(p.getProperty("resAccessPointIds"));

        out.decoderFlagMethod = nonNull(p.getProperty("decoderFlagMethod"));
        out.decoderInitMethod = nonNull(p.getProperty("decoderInitMethod"));
        out.prefReadClass = nonNull(p.getProperty("prefReadClass"));
        out.prefReadBoolMethod = nonNull(p.getProperty("prefReadBoolMethod"));
        out.prefReadStringMethod = nonNull(p.getProperty("prefReadStringMethod"));
        out.prefManagerClass = nonNull(p.getProperty("prefManagerClass"));
        out.prefManagerGetMethod = nonNull(p.getProperty("prefManagerGetMethod"));
        out.prefManagerSetBoolMethod = nonNull(p.getProperty("prefManagerSetBoolMethod"));

        out.imeServiceClass = nonNull(p.getProperty("imeServiceClass"));
        out.inputConnUtilClass = nonNull(p.getProperty("inputConnUtilClass"));
        out.inputConnCommitMethod = nonNull(p.getProperty("inputConnCommitMethod"));

        out.micKeyClass = nonNull(p.getProperty("micKeyClass"));
        out.micKeySendMethod = nonNull(p.getProperty("micKeySendMethod"));
        out.voiceEventClass = nonNull(p.getProperty("voiceEventClass"));
        out.voiceEventConsumeMethod = nonNull(p.getProperty("voiceEventConsumeMethod"));
        out.voiceEventKeyCodeMethod = nonNull(p.getProperty("voiceEventKeyCodeMethod"));
        out.voiceEventKeyCodeField = nonNull(p.getProperty("voiceEventKeyCodeField"));
        out.voiceInputHandlerClass = nonNull(p.getProperty("voiceInputHandlerClass"));
        out.voiceInputHandlerMethod = nonNull(p.getProperty("voiceInputHandlerMethod"));
        out.voiceFeedModeClass = nonNull(p.getProperty("voiceFeedModeClass"));
        out.voiceFeedModeField = nonNull(p.getProperty("voiceFeedModeField"));
        out.voiceControllerClass = nonNull(p.getProperty("voiceControllerClass"));
        out.voiceControllerFeedMethod = nonNull(p.getProperty("voiceControllerFeedMethod"));
        out.voicePanelClass = nonNull(p.getProperty("voicePanelClass"));
        out.voicePanelControllerArgIndex = parseInt(p.getProperty("voicePanelControllerArgIndex"), 1);

        out.apItemClass = nonNull(p.getProperty("apItemClass"));
        out.apItemNewBuilderMethod = nonNull(p.getProperty("apItemNewBuilderMethod"));
        out.apBuilderSetIdMethod = nonNull(p.getProperty("apBuilderSetIdMethod"));
        out.apBuilderIconField = nonNull(p.getProperty("apBuilderIconField"));
        out.apBuilderSetLabelMethod = nonNull(p.getProperty("apBuilderSetLabelMethod"));
        out.apBuilderSetActionMethod = nonNull(p.getProperty("apBuilderSetActionMethod"));
        out.apBuilderPutExtraMethod = nonNull(p.getProperty("apBuilderPutExtraMethod"));
        out.apBuilderBuildMethod = nonNull(p.getProperty("apBuilderBuildMethod"));
        out.apManagerClass = nonNull(p.getProperty("apManagerClass"));
        out.apManagerControllerField = nonNull(p.getProperty("apManagerControllerField"));
        out.apManagerClosePanelMethod = nonNull(p.getProperty("apManagerClosePanelMethod"));
        out.apControllerClass = nonNull(p.getProperty("apControllerClass"));
        out.apControllerBarField = nonNull(p.getProperty("apControllerBarField"));
        out.apControllerPanelField = nonNull(p.getProperty("apControllerPanelField"));
        out.apControllerOrderField = nonNull(p.getProperty("apControllerOrderField"));
        out.apControllerRegistryField = nonNull(p.getProperty("apControllerRegistryField"));
        out.apControllerRegisterMethod = nonNull(p.getProperty("apControllerRegisterMethod"));
        out.apControllerRemoveMethod = nonNull(p.getProperty("apControllerRemoveMethod"));
        out.apControllerVisibleItemsMethod = nonNull(p.getProperty("apControllerVisibleItemsMethod"));
        out.apControllerMoveMethod = nonNull(p.getProperty("apControllerMoveMethod"));
        out.apControllerOpenPanelMethod = nonNull(p.getProperty("apControllerOpenPanelMethod"));
        out.apControllerUpdateMethod = nonNull(p.getProperty("apControllerUpdateMethod"));
        out.apOrderPrefsField = nonNull(p.getProperty("apOrderPrefsField"));
        out.apOrderDeviceModeField = nonNull(p.getProperty("apOrderDeviceModeField"));
        out.apBarPinnedCountMethod = nonNull(p.getProperty("apBarPinnedCountMethod"));
        out.apPanelSetItemsMethod = nonNull(p.getProperty("apPanelSetItemsMethod"));
        return out;
    }

    public static GboardProfile loadFromFile(File file) {
        if (file == null || !file.isFile()) {
            return null;
        }
        Properties p = new Properties();
        try (InputStreamReader reader = new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8)) {
            p.load(reader);
            return fromProperties(p);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    public void saveToFile(File file) throws IOException {
        if (file == null) {
            return;
        }
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        File tmp = new File(file.getPath() + ".tmp");
        Properties p = toProperties();
        try (OutputStreamWriter writer = new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8)) {
            p.store(writer, "Gboard_zhVoice cached profile");
        }
        if (!tmp.renameTo(file)) {
            try (OutputStreamWriter writer = new OutputStreamWriter(new FileOutputStream(file), StandardCharsets.UTF_8)) {
                p.store(writer, "Gboard_zhVoice cached profile");
            } finally {
                tmp.delete();
            }
        }
    }

    public String summary() {
        List<String> missing = missingFields();
        return "source=" + source
                + " version=" + versionName
                + " trad=" + supportsTraditional()
                + " ap=" + supportsAccessPoints()
                + " apOrder=" + supportsAccessPointsOrder()
                + " voice=" + supportsVoice()
                + " missing=" + missing.size()
                + (resolveTimeMs > 0 ? " (" + resolveTimeMs + "ms)" : "");
    }

    public static boolean has(String s) {
        return s != null && !s.isEmpty();
    }

    private static void req(List<String> missing, String name, String value) {
        if (!has(value)) {
            missing.add(name);
        }
    }

    private static String nonNull(String s) {
        return s == null ? "" : s;
    }

    private static String hex(int v) {
        return v == 0 ? "0" : "0x" + Integer.toHexString(v);
    }

    private static int parseHex(String s) {
        if (s == null) return 0;
        String t = s.trim();
        if (t.isEmpty()) return 0;
        try {
            if (t.startsWith("0x") || t.startsWith("0X")) {
                return (int) Long.parseLong(t.substring(2), 16);
            }
            return Integer.parseInt(t);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static int parseInt(String s, int def) {
        if (s == null) return def;
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static long parseLong(String s, long def) {
        if (s == null) return def;
        try {
            return Long.parseLong(s.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }
}

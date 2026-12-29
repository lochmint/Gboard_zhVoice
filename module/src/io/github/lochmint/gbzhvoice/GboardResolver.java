package io.github.lochmint.gbzhvoice;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Gboard 跨版本特征解析引擎：
 * 优先命中内置已验证 Profile -> 本地文件缓存 -> 实时解析 base.apk 的 resources.arsc + classes*.dex。
 */
public final class GboardResolver {

    public static final String DECODER_CLASS =
            "com.google.android.apps.inputmethod.libs.chinese.ime.hmm.AbstractHmmChineseDecodeProcessor";
    public static final String ACCESS_POINTS_BAR =
            "com.google.android.libraries.inputmethod.accesspoint.widget.AccessPointsBar";
    public static final String ACCESS_POINTS_PANEL_V2 =
            "com.google.android.libraries.inputmethod.accesspoint.widget.AccessPointsPanelV2";

    private static final String DESC_DECODER =
            "Lcom/google/android/apps/inputmethod/libs/chinese/ime/hmm/AbstractHmmChineseDecodeProcessor;";
    private static final String DESC_AP_BAR =
            "Lcom/google/android/libraries/inputmethod/accesspoint/widget/AccessPointsBar;";
    private static final String DESC_AP_PANEL_V2 =
            "Lcom/google/android/libraries/inputmethod/accesspoint/widget/AccessPointsPanelV2;";
    private static final String DESC_IMS = "Landroid/inputmethodservice/InputMethodService;";
    private static final String DESC_CONTEXT = "Landroid/content/Context;";
    private static final String DESC_ICON = "Landroid/graphics/drawable/Icon;";
    private static final String DESC_INPUT_CONN = "Landroid/view/inputmethod/InputConnection;";
    private static final String DESC_ENUM = "Ljava/lang/Enum;";
    private static final String DESC_STRING = "Ljava/lang/String;";
    private static final String DESC_OBJECT = "Ljava/lang/Object;";
    private static final String DESC_RUNNABLE = "Ljava/lang/Runnable;";
    private static final String DESC_LIST = "Ljava/util/List;";
    private static final String DESC_SP_EDITOR = "Landroid/content/SharedPreferences$Editor;";

    private static final int KEYCODE_LAUNCH_VOICE_IME = -10042;
    private static final int KEYCODE_OPEN_MORE_AP = -40005;
    private static final int KEYCODE_CLOSE_MORE_AP = -40006;
    private static final int KEYCODE_AP_ACTION = -40007;

    private GboardResolver() {
    }

    /**
     * 按顺序解析 GboardProfile：内置 Profile -> 本地缓存 -> 动态扫描 APK 并回写缓存。
     */
    public static GboardProfile resolve(File apkFile, String versionName, long versionCode,
                                        long lastUpdateTime, File cacheFile) throws IOException {
        if (apkFile == null || !apkFile.isFile()) {
            throw new IOException("Gboard APK not found: " + apkFile);
        }
        long apkSize = apkFile.length();
        long apkMtime = apkFile.lastModified();

        String vName = versionName;
        long vCode = versionCode;
        if (!GboardProfile.has(vName)) {
            try (ZipFile zip = new ZipFile(apkFile)) {
                ArscScanner.ManifestInfo mi = ArscScanner.readApkManifestInfo(zip);
                if (GboardProfile.has(mi.versionName)) vName = mi.versionName;
                if (vCode <= 0 && mi.versionCode > 0) vCode = mi.versionCode;
            }
        }

        // 1. 内置已验证快速通道
        GboardProfile builtIn = GboardProfile.findBuiltIn(vName);
        if (builtIn != null) {
            builtIn.versionCode = vCode;
            builtIn.lastUpdateTime = lastUpdateTime;
            builtIn.apkSize = apkSize;
            builtIn.apkMtime = apkMtime;
            builtIn.source = GboardProfile.SOURCE_BUILTIN;
            return builtIn;
        }

        // 2. 本地缓存快速通道
        GboardProfile cached = GboardProfile.loadFromFile(cacheFile);
        if (cached != null && cached.matchesVersion(vName, vCode, lastUpdateTime, apkSize, apkMtime)) {
            cached.source = GboardProfile.SOURCE_CACHE;
            return cached;
        }

        // 3. 动态扫描 APK
        GboardProfile resolved = resolveFromApk(apkFile, vName, vCode, lastUpdateTime);
        if (cacheFile != null && (resolved.supportsTraditional() || resolved.supportsAccessPoints() || resolved.supportsVoice())) {
            try {
                resolved.saveToFile(cacheFile);
            } catch (IOException ignored) {
            }
        }
        return resolved;
    }

    /** 直接动态解析 APK（跳过内置与缓存），供冷扫描与离线验证使用。 */
    public static GboardProfile resolveFromApk(File apkFile) throws IOException {
        return resolveFromApk(apkFile, "", 0L, 0L);
    }

    public static GboardProfile resolveFromApk(File apkFile, String versionName, long versionCode,
                                               long lastUpdateTime) throws IOException {
        long t0 = System.currentTimeMillis();
        GboardProfile profile = new GboardProfile();
        profile.schemaVersion = GboardProfile.SCHEMA_VERSION;
        profile.source = GboardProfile.SOURCE_DYNAMIC;
        profile.apkSize = apkFile.length();
        profile.apkMtime = apkFile.lastModified();
        profile.lastUpdateTime = lastUpdateTime;

        try (ZipFile zip = new ZipFile(apkFile)) {
            if (!GboardProfile.has(versionName) || versionCode <= 0) {
                ArscScanner.ManifestInfo mi = ArscScanner.readApkManifestInfo(zip);
                profile.versionName = GboardProfile.has(versionName) ? versionName : mi.versionName;
                profile.versionCode = versionCode > 0 ? versionCode : mi.versionCode;
            } else {
                profile.versionName = versionName;
                profile.versionCode = versionCode;
            }

            // 阶段 0：解析 resources.arsc
            ArscScanner.ArscResult arsc = ArscScanner.scan(zip);
            profile.resScTc = arsc.resScTc;
            profile.resAccessPointsOrder = arsc.resAccessPointsOrder;
            profile.resFoldableAccessPointsOrder = arsc.resFoldableAccessPointsOrder;
            profile.resLabelTrad = arsc.resLabelTrad;
            profile.resLabelVoice = arsc.resLabelVoice;
            profile.resAccessPointIds = arsc.resAccessPointIds;

            List<ZipEntry> dexEntries = collectDexEntries(zip);
            ScanState state = new ScanState(arsc);

            // 阶段 1：逐个 DEX 独立锚点扫描（每次仅驻留单个 DEX，避免 OOM）
            for (ZipEntry dexEntry : dexEntries) {
                byte[] dexBytes = readZipEntry(zip, dexEntry);
                DexScanner dex = new DexScanner(dexEntry.getName(), dexBytes);
                pass1(dex, profile, state);
            }

            // 汇总 Pass 1 中跨 DEX 的继承链（例如 IME Service）
            finalizePass1(profile, state);

            // 阶段 2a：依赖 Pass 1 符号的二跳解析
            for (ZipEntry dexEntry : dexEntries) {
                byte[] dexBytes = readZipEntry(zip, dexEntry);
                DexScanner dex = new DexScanner(dexEntry.getName(), dexBytes);
                pass2a(dex, profile, state);
            }

            // 阶段 2b：依赖 Pass 2a 结果的三跳解析
            if (needsPass2b(profile, state)) {
                for (ZipEntry dexEntry : dexEntries) {
                    byte[] dexBytes = readZipEntry(zip, dexEntry);
                    DexScanner dex = new DexScanner(dexEntry.getName(), dexBytes);
                    pass2b(dex, profile, state);
                }
            }
        }

        profile.resolveTimeMs = System.currentTimeMillis() - t0;
        return profile;
    }

    private static final class ScanState {
        final ArscScanner.ArscResult arsc;

        String decoderPrefTargetDesc;
        String decoderPrefTargetMethod;
        String decoderPrefTargetProto;

        final Map<String, String> superMap = new HashMap<>();
        final Set<String> gimsCandidates = new HashSet<>();
        final Set<String> onWindowHiddenClasses = new HashSet<>();

        String voiceFeedModeDesc;
        String voiceControllerDesc;
        String voiceExtDesc;
        String voiceEventParamDesc;

        String deviceModeEnumDesc;
        String apBuilderDesc;
        String apItemDesc;
        String apManagerDesc;
        String apControllerDesc;
        String apOrderDesc;
        String apBarFieldTypeDesc;

        final Set<String> barDirectInterfaces = new HashSet<>();
        final Set<String> panelDirectInterfaces = new HashSet<>();

        String prefReadDesc;
        String prefManagerDesc;
        boolean prefFromOneArgWrapper;

        ScanState(ArscScanner.ArscResult arsc) {
            this.arsc = arsc;
        }
    }

    private static void pass1(DexScanner dex, GboardProfile profile, ScanState state) {
        int strDecoder = dex.findStringIndex(DESC_DECODER);
        int strApBar = dex.findStringIndex(DESC_AP_BAR);
        int strApPanel = dex.findStringIndex(DESC_AP_PANEL_V2);
        int strIms = dex.findStringIndex(DESC_IMS);
        int strGimsPath = dex.findStringIndex("com/google/android/libraries/inputmethod/inputservice/impl/GoogleInputMethodService");
        int strGimsSimple = dex.findStringIndex("GoogleInputMethodService");
        int strOnWindowHidden = dex.findStringIndex("onWindowHidden");
        int strInputConn = dex.findStringIndex(DESC_INPUT_CONN);
        int strCommitText = dex.findStringIndex("commitText");
        int strPreemptive = dex.findStringIndex("PREEMPTIVE_WITH_SUPPRESSION");
        int strDeviceFoldable = dex.findStringIndex("DEVICE_FOLDABLE");
        int strDispatchVoice = dex.findStringIndex("dispatching LAUNCH_VOICE_IME");
        int strVoiceImeUtils = dex.findStringIndex("com/google/android/apps/inputmethod/libs/voiceime/VoiceImeUtils");
        int strVoiceImeExt = dex.findStringIndex("com/google/android/apps/inputmethod/libs/voiceime/extension/VoiceImeExtension");
        int strVoiceMgrWrapper = dex.findStringIndex("com/google/android/apps/inputmethod/libs/voiceime/VoiceInputManagerWrapper");
        int strNullStringId = dex.findStringIndex("Null stringId");
        int strMissingProps = dex.findStringIndex("Missing required properties:");
        int strLabelProp = dex.findStringIndex(" label");
        int strApManagerPath = dex.findStringIndex("com/google/android/libraries/inputmethod/accesspoint/impl/AccessPointsManager");
        int strApControllerPath = dex.findStringIndex("com/google/android/libraries/inputmethod/accesspoint/impl/AccessPointsListHolderController");
        int strApOrderPath = dex.findStringIndex("com/google/android/libraries/inputmethod/accesspoint/impl/AccessPointOrderHelper");
        int strGetStringArray = dex.findStringIndex("getStringArray");
        int strHandleApClick = dex.findStringIndex("handleAccessPointClickEvent");

        boolean anyAnchor = strDecoder >= 0 || strApBar >= 0 || strApPanel >= 0
                || strIms >= 0 || strGimsPath >= 0 || strGimsSimple >= 0
                || (strInputConn >= 0 && strCommitText >= 0)
                || strPreemptive >= 0 || strDeviceFoldable >= 0
                || strDispatchVoice >= 0 || strVoiceImeUtils >= 0
                || strVoiceImeExt >= 0 || strVoiceMgrWrapper >= 0
                || (strNullStringId >= 0 && strMissingProps >= 0)
                || strApManagerPath >= 0 || strApControllerPath >= 0 || strApOrderPath >= 0
                || strGetStringArray >= 0;
        if (!anyAnchor) {
            return;
        }

        int typeDecoder = strDecoder >= 0 ? dex.findTypeIndex(DESC_DECODER) : -1;
        int typeApBar = strApBar >= 0 ? dex.findTypeIndex(DESC_AP_BAR) : -1;
        int typeApPanel = strApPanel >= 0 ? dex.findTypeIndex(DESC_AP_PANEL_V2) : -1;
        int typeEnum = dex.findTypeIndex(DESC_ENUM);
        int typeInputConn = strInputConn >= 0 ? dex.findTypeIndex(DESC_INPUT_CONN) : -1;

        Set<Integer> commitTextMids = null;
        if (typeInputConn >= 0 && strCommitText >= 0 && !GboardProfile.has(profile.inputConnUtilClass)) {
            commitTextMids = new HashSet<>();
            for (int m = 0; m < dex.methodCount; m++) {
                if (dex.getMethodClassIdx(m) == typeInputConn && dex.getMethodNameIdx(m) == strCommitText) {
                    commitTextMids.add(m);
                }
            }
            if (commitTextMids.isEmpty()) commitTextMids = null;
        }

        for (int i = 0; i < dex.classCount; i++) {
            int cidx = dex.getClassDefTypeIdx(i);
            int sidx = dex.getClassDefSuperIdx(i);
            int cdataOff = dex.getClassDefDataOff(i);
            String desc = dex.getType(cidx);
            String superDesc = sidx == DexScanner.NO_INDEX ? null : dex.getType(sidx);

            if (strIms >= 0 && superDesc != null && !DESC_OBJECT.equals(superDesc)) {
                state.superMap.put(desc, superDesc);
            }

            if (cidx == typeDecoder && cdataOff != 0) {
                resolveDecoder(dex, cdataOff, profile, state);
            }

            if (cidx == typeApBar) {
                state.barDirectInterfaces.add(DESC_AP_BAR);
                state.barDirectInterfaces.addAll(dex.getClassInterfaces(i));
            }

            if (cidx == typeApPanel) {
                state.panelDirectInterfaces.add(DESC_AP_PANEL_V2);
                state.panelDirectInterfaces.addAll(dex.getClassInterfaces(i));
                if (cdataOff != 0 && !GboardProfile.has(profile.apPanelSetItemsMethod)) {
                    DexScanner.ClassData cd = dex.parseClassData(cdataOff);
                    for (DexScanner.EncodedMethod em : cd.virtualMethods) {
                        if ("(Ljava/util/List;)V".equals(dex.getMethodProto(em.methodIdx))) {
                            profile.apPanelSetItemsMethod = dex.getMethodName(em.methodIdx);
                            break;
                        }
                    }
                }
            }

            if (cdataOff == 0) {
                continue;
            }

            // 枚举类：PREEMPTIVE_WITH_SUPPRESSION 与 DEVICE_FOLDABLE
            if (sidx == typeEnum && typeEnum >= 0
                    && ((strPreemptive >= 0 && state.voiceFeedModeDesc == null)
                    || (strDeviceFoldable >= 0 && state.deviceModeEnumDesc == null))) {
                DexScanner.ClassData cd = dex.parseClassData(cdataOff);
                for (DexScanner.EncodedMethod em : cd.directMethods) {
                    if ("<clinit>".equals(dex.getMethodName(em.methodIdx))) {
                        if (strPreemptive >= 0 && state.voiceFeedModeDesc == null
                                && dex.methodHasString(em.codeOff, strPreemptive)) {
                            String field = dex.findEnumFieldForName(em.codeOff, cidx, strPreemptive);
                            if (field != null) {
                                state.voiceFeedModeDesc = desc;
                                profile.voiceFeedModeClass = DexScanner.descToClassName(desc);
                                profile.voiceFeedModeField = field;
                            }
                        }
                        if (strDeviceFoldable >= 0 && state.deviceModeEnumDesc == null
                                && dex.methodHasString(em.codeOff, strDeviceFoldable)) {
                            state.deviceModeEnumDesc = desc;
                        }
                        break;
                    }
                }
            }

            DexScanner.ClassData cd = null;

            // GoogleInputMethodService 候选
            if ((strGimsPath >= 0 || strGimsSimple >= 0) && !GboardProfile.has(profile.imeServiceClass)) {
                cd = dex.parseClassData(cdataOff);
                boolean hasGims = false;
                boolean hasOwh = false;
                for (DexScanner.EncodedMethod em : cd.allMethods()) {
                    if (strOnWindowHidden >= 0 && dex.getMethodNameIdx(em.methodIdx) == strOnWindowHidden) {
                        hasOwh = true;
                    }
                    if (!hasGims && em.codeOff != 0) {
                        if ((strGimsPath >= 0 && dex.methodHasString(em.codeOff, strGimsPath))
                                || (strGimsSimple >= 0 && dex.methodHasString(em.codeOff, strGimsSimple))) {
                            hasGims = true;
                        }
                    }
                }
                if (hasOwh) state.onWindowHiddenClasses.add(desc);
                if (hasGims) state.gimsCandidates.add(desc);
            }

            // InputConnection.commitText 静态工具
            if (commitTextMids != null && !GboardProfile.has(profile.inputConnUtilClass)) {
                if (cd == null) cd = dex.parseClassData(cdataOff);
                for (DexScanner.EncodedMethod em : cd.directMethods) {
                    if ((em.accessFlags & DexScanner.ACC_STATIC) == 0 || em.codeOff == 0) continue;
                    String proto = dex.getMethodProto(em.methodIdx);
                    if (proto.startsWith("(Landroid/view/inputmethod/InputConnection;Ljava/lang/CharSequence;I)")) {
                        for (int invoked : dex.getMethodInvokes(em.codeOff)) {
                            if (commitTextMids.contains(invoked)) {
                                profile.inputConnUtilClass = DexScanner.descToClassName(desc);
                                profile.inputConnCommitMethod = dex.getMethodName(em.methodIdx);
                                break;
                            }
                        }
                    }
                    if (GboardProfile.has(profile.inputConnUtilClass)) break;
                }
            }

            // MicKey（优先 "dispatching LAUNCH_VOICE_IME"，兜底 VoiceImeUtils + -10042）
            if ((strDispatchVoice >= 0 || strVoiceImeUtils >= 0) && !GboardProfile.has(profile.micKeyClass)) {
                if (cd == null) cd = dex.parseClassData(cdataOff);
                boolean isVoiceImeUtils = false;
                for (DexScanner.EncodedMethod em : cd.allMethods()) {
                    if (em.codeOff == 0) continue;
                    if (strVoiceImeUtils >= 0 && dex.methodHasString(em.codeOff, strVoiceImeUtils)) {
                        isVoiceImeUtils = true;
                    }
                    if (strDispatchVoice >= 0 && dex.methodHasString(em.codeOff, strDispatchVoice)) {
                        int pidx = dex.getMethodProtoIdx(em.methodIdx);
                        if (dex.getProtoParamCount(pidx) == 2
                                && DESC_STRING.equals(dex.getProtoParamType(pidx, 0))) {
                            profile.micKeyClass = DexScanner.descToClassName(desc);
                            profile.micKeySendMethod = dex.getMethodName(em.methodIdx);
                            break;
                        }
                    }
                }
                if (isVoiceImeUtils && !GboardProfile.has(profile.micKeyClass)) {
                    for (DexScanner.EncodedMethod em : cd.allMethods()) {
                        if (em.codeOff == 0) continue;
                        int pidx = dex.getMethodProtoIdx(em.methodIdx);
                        if (dex.getProtoParamCount(pidx) == 2
                                && DESC_STRING.equals(dex.getProtoParamType(pidx, 0))
                                && "V".equals(dex.getProtoReturnType(pidx))
                                && dex.methodHasIntConst(em.codeOff, KEYCODE_LAUNCH_VOICE_IME)) {
                            profile.micKeyClass = DexScanner.descToClassName(desc);
                            profile.micKeySendMethod = dex.getMethodName(em.methodIdx);
                            break;
                        }
                    }
                }
            }

            // VoiceImeExtension & VoiceInputManagerWrapper
            if (strVoiceImeExt >= 0 && state.voiceExtDesc == null) {
                if (cd == null) cd = dex.parseClassData(cdataOff);
                boolean hasExt = false;
                for (DexScanner.EncodedMethod em : cd.directMethods) {
                    if (em.codeOff != 0 && dex.methodHasString(em.codeOff, strVoiceImeExt)) {
                        hasExt = true;
                        break;
                    }
                }
                if (hasExt) {
                    state.voiceExtDesc = desc;
                    for (DexScanner.EncodedMethod em : cd.virtualMethods) {
                        if (em.codeOff == 0) continue;
                        int pidx = dex.getMethodProtoIdx(em.methodIdx);
                        if (dex.getProtoParamCount(pidx) == 1
                                && "Z".equals(dex.getProtoReturnType(pidx))
                                && dex.methodHasIntConst(em.codeOff, KEYCODE_LAUNCH_VOICE_IME)) {
                            String evDesc = dex.getProtoParamType(pidx, 0);
                            if (evDesc != null && evDesc.startsWith("L")) {
                                profile.voiceEventClass = DexScanner.descToClassName(desc);
                                profile.voiceEventConsumeMethod = dex.getMethodName(em.methodIdx);
                                state.voiceEventParamDesc = evDesc;
                                resolveEventKeyCodeFromCaller(dex, em.codeOff, evDesc, profile);
                                break;
                            }
                        }
                    }
                }
            }

            if (strVoiceMgrWrapper >= 0 && !GboardProfile.has(profile.voiceInputHandlerClass)) {
                if (cd == null) cd = dex.parseClassData(cdataOff);
                for (DexScanner.EncodedMethod em : cd.virtualMethods) {
                    if (em.codeOff == 0) continue;
                    int pidx = dex.getMethodProtoIdx(em.methodIdx);
                    if (dex.getProtoParamCount(pidx) == 1
                            && "Z".equals(dex.getProtoReturnType(pidx))
                            && dex.methodHasString(em.codeOff, strVoiceMgrWrapper)
                            && dex.methodHasIntConst(em.codeOff, KEYCODE_LAUNCH_VOICE_IME)) {
                        String evDesc = dex.getProtoParamType(pidx, 0);
                        if (evDesc != null && evDesc.startsWith("L")) {
                            profile.voiceInputHandlerClass = DexScanner.descToClassName(desc);
                            profile.voiceInputHandlerMethod = dex.getMethodName(em.methodIdx);
                            if (state.voiceEventParamDesc == null) {
                                state.voiceEventParamDesc = evDesc;
                            }
                            break;
                        }
                    }
                }
            }

            // AccessPointDef.Builder
            if (strNullStringId >= 0 && strMissingProps >= 0 && state.apBuilderDesc == null) {
                if (cd == null) cd = dex.parseClassData(cdataOff);
                resolveApBuilder(dex, desc, cd, strNullStringId, strMissingProps, strLabelProp, profile, state);
            }

            // AccessPointsManager
            if (strApManagerPath >= 0 && state.apManagerDesc == null) {
                if (cd == null) cd = dex.parseClassData(cdataOff);
                boolean isManager = false;
                for (DexScanner.EncodedMethod em : cd.directMethods) {
                    if (em.codeOff != 0 && dex.methodHasString(em.codeOff, strApManagerPath)) {
                        isManager = true;
                        break;
                    }
                }
                if (isManager) {
                    resolveApManager(dex, desc, cd, strHandleApClick, profile, state);
                }
            }

            // AccessPointsListHolderController
            if (strApControllerPath >= 0 && state.apControllerDesc == null) {
                if (cd == null) cd = dex.parseClassData(cdataOff);
                for (DexScanner.EncodedMethod em : cd.directMethods) {
                    if (em.codeOff != 0 && dex.methodHasString(em.codeOff, strApControllerPath)) {
                        state.apControllerDesc = desc;
                        profile.apControllerClass = DexScanner.descToClassName(desc);
                        break;
                    }
                }
            }

            // AccessPointOrderHelper
            if ((strApOrderPath >= 0 || strGetStringArray >= 0) && state.apOrderDesc == null) {
                if (cd == null) cd = dex.parseClassData(cdataOff);
                boolean matchOrder = false;
                for (DexScanner.EncodedMethod em : cd.directMethods) {
                    if (em.codeOff == 0) continue;
                    if (strApOrderPath >= 0 && "<clinit>".equals(dex.getMethodName(em.methodIdx))
                            && dex.methodHasString(em.codeOff, strApOrderPath)) {
                        matchOrder = true;
                        break;
                    }
                    if ("<init>".equals(dex.getMethodName(em.methodIdx)) && !state.arsc.accessPointIdsCandidates.isEmpty()) {
                        for (int cand : state.arsc.accessPointIdsCandidates) {
                            if (dex.methodHasIntConst(em.codeOff, cand)) {
                                for (int mid : dex.getMethodInvokes(em.codeOff)) {
                                    if ("getStringArray".equals(dex.getMethodName(mid))) {
                                        profile.resAccessPointIds = cand;
                                        matchOrder = true;
                                        break;
                                    }
                                }
                            }
                            if (matchOrder) break;
                        }
                    }
                    if (matchOrder) break;
                }
                if (matchOrder) {
                    state.apOrderDesc = desc;
                }
            }
        }
    }

    private static void resolveDecoder(DexScanner dex, int cdataOff, GboardProfile profile, ScanState state) {
        DexScanner.ClassData cd = dex.parseClassData(cdataOff);
        for (DexScanner.EncodedMethod em : cd.virtualMethods) {
            if (em.codeOff == 0) continue;
            String mname = dex.getMethodName(em.methodIdx);
            int pidx = dex.getMethodProtoIdx(em.methodIdx);
            String proto = dex.getProto(pidx);

            if (!GboardProfile.has(profile.decoderFlagMethod)
                    && "()Z".equals(proto)
                    && profile.resScTc != 0
                    && dex.methodHasIntConst(em.codeOff, profile.resScTc)) {
                profile.decoderFlagMethod = mname;
                for (int invoked : dex.getMethodInvokes(em.codeOff)) {
                    String ip = dex.getMethodProto(invoked);
                    if ("(I)Z".equals(ip) || "(IZ)Z".equals(ip)) {
                        state.decoderPrefTargetDesc = dex.getMethodClass(invoked);
                        state.decoderPrefTargetMethod = dex.getMethodName(invoked);
                        state.decoderPrefTargetProto = ip;
                        if ("(IZ)Z".equals(ip)) {
                            state.prefReadDesc = state.decoderPrefTargetDesc;
                            profile.prefReadClass = DexScanner.descToClassName(state.prefReadDesc);
                            profile.prefReadBoolMethod = state.decoderPrefTargetMethod;
                        } else {
                            state.prefManagerDesc = state.decoderPrefTargetDesc;
                            profile.prefManagerClass = DexScanner.descToClassName(state.prefManagerDesc);
                            state.prefFromOneArgWrapper = true;
                        }
                        break;
                    }
                }
            }

            if (!GboardProfile.has(profile.decoderInitMethod)
                    && dex.getProtoParamCount(pidx) == 3
                    && "V".equals(dex.getProtoReturnType(pidx))
                    && DESC_CONTEXT.equals(dex.getProtoParamType(pidx, 0))) {
                boolean callsSuperSame = false;
                for (int invoked : dex.getMethodInvokes(em.codeOff)) {
                    if (mname.equals(dex.getMethodName(invoked))
                            && proto.equals(dex.getMethodProto(invoked))) {
                        callsSuperSame = true;
                        break;
                    }
                }
                if (callsSuperSame) {
                    profile.decoderInitMethod = mname;
                }
            }
        }
    }

    private static void resolveApBuilder(DexScanner dex, String desc, DexScanner.ClassData cd,
                                         int strNullStringId, int strMissingProps, int strLabelProp,
                                         GboardProfile profile, ScanState state) {
        String setId = null;
        String setAction = null;
        String buildMethod = null;
        String itemDesc = null;
        String putExtra = null;
        int buildCodeOff = 0;

        for (DexScanner.EncodedMethod em : cd.virtualMethods) {
            if (em.codeOff == 0) continue;
            int pidx = dex.getMethodProtoIdx(em.methodIdx);
            int pcnt = dex.getProtoParamCount(pidx);
            String mname = dex.getMethodName(em.methodIdx);

            if (setId == null && pcnt == 1 && DESC_STRING.equals(dex.getProtoParamType(pidx, 0))
                    && dex.methodHasString(em.codeOff, strNullStringId)) {
                setId = mname;
            } else if (setAction == null && pcnt == 1 && DESC_RUNNABLE.equals(dex.getProtoParamType(pidx, 0))
                    && dex.methodHasIntConst(em.codeOff, KEYCODE_AP_ACTION)) {
                setAction = mname;
            } else if (buildMethod == null && pcnt == 0
                    && dex.methodHasString(em.codeOff, strMissingProps)
                    && (strLabelProp < 0 || dex.methodHasString(em.codeOff, strLabelProp))) {
                String ret = dex.getProtoReturnType(pidx);
                if (ret != null && ret.startsWith("L")) {
                    buildMethod = mname;
                    itemDesc = ret;
                    buildCodeOff = em.codeOff;
                }
            } else if (putExtra == null && pcnt == 2
                    && DESC_STRING.equals(dex.getProtoParamType(pidx, 0))
                    && DESC_OBJECT.equals(dex.getProtoParamType(pidx, 1))) {
                putExtra = mname;
            }
        }

        if (setId == null || setAction == null || buildMethod == null || itemDesc == null) {
            return;
        }

        state.apBuilderDesc = desc;
        state.apItemDesc = itemDesc;
        profile.apItemClass = DexScanner.descToClassName(itemDesc);
        profile.apBuilderSetIdMethod = setId;
        profile.apBuilderSetActionMethod = setAction;
        profile.apBuilderBuildMethod = buildMethod;
        if (putExtra != null) {
            profile.apBuilderPutExtraMethod = putExtra;
        }

        for (DexScanner.EncodedField ef : cd.instanceFields) {
            if (DESC_ICON.equals(dex.getFieldType(ef.fieldIdx))) {
                profile.apBuilderIconField = dex.getFieldName(ef.fieldIdx);
                break;
            }
        }

        int labelMask = strLabelProp >= 0
                ? dex.findAutoValueBitmaskBeforeString(buildCodeOff, strLabelProp) : 0;
        if (labelMask != 0) {
            for (DexScanner.EncodedMethod em : cd.virtualMethods) {
                if (em.codeOff == 0) continue;
                int pidx = dex.getMethodProtoIdx(em.methodIdx);
                if (dex.getProtoParamCount(pidx) == 1 && "I".equals(dex.getProtoParamType(pidx, 0))) {
                    if (dex.findSetterOrBitmask(em.codeOff) == labelMask) {
                        profile.apBuilderSetLabelMethod = dex.getMethodName(em.methodIdx);
                        break;
                    }
                }
            }
        }
    }

    private static void resolveApManager(DexScanner dex, String desc, DexScanner.ClassData cd,
                                         int strHandleApClick, GboardProfile profile, ScanState state) {
        state.apManagerDesc = desc;
        profile.apManagerClass = DexScanner.descToClassName(desc);

        for (DexScanner.EncodedMethod em : cd.virtualMethods) {
            if (em.codeOff == 0) continue;
            int pidx = dex.getMethodProtoIdx(em.methodIdx);
            if (dex.getProtoParamCount(pidx) == 1 && "Z".equals(dex.getProtoReturnType(pidx))) {
                boolean hasSwitch = dex.methodHasIntConst(em.codeOff, KEYCODE_CLOSE_MORE_AP)
                        || (strHandleApClick >= 0 && dex.methodHasString(em.codeOff, strHandleApClick));
                if (!hasSwitch) continue;

                for (int mid : dex.findSwitchCaseCalls(em.codeOff, KEYCODE_CLOSE_MORE_AP)) {
                    if (desc.equals(dex.getMethodClass(mid)) && "(ZZ)V".equals(dex.getMethodProto(mid))) {
                        profile.apManagerClosePanelMethod = dex.getMethodName(mid);
                        break;
                    }
                }
                for (int mid : dex.findSwitchCaseCalls(em.codeOff, KEYCODE_OPEN_MORE_AP)) {
                    String mc = dex.getMethodClass(mid);
                    if (!desc.equals(mc) && "()V".equals(dex.getMethodProto(mid))) {
                        for (DexScanner.EncodedField ef : cd.instanceFields) {
                            if (mc.equals(dex.getFieldType(ef.fieldIdx))) {
                                if (state.apControllerDesc == null) {
                                    state.apControllerDesc = mc;
                                    profile.apControllerClass = DexScanner.descToClassName(mc);
                                }
                                profile.apManagerControllerField = dex.getFieldName(ef.fieldIdx);
                                profile.apControllerOpenPanelMethod = dex.getMethodName(mid);
                                break;
                            }
                        }
                        if (GboardProfile.has(profile.apControllerOpenPanelMethod)) break;
                    }
                }
            }
        }
    }

    private static void finalizePass1(GboardProfile profile, ScanState state) {
        if (!GboardProfile.has(profile.imeServiceClass)) {
            String best = null;
            int bestScore = Integer.MAX_VALUE;
            for (String cand : state.gimsCandidates) {
                int depth = inheritanceDepth(cand, DESC_IMS, state.superMap);
                if (depth > 0) {
                    int score = depth + (state.onWindowHiddenClasses.contains(cand) ? 0 : 100);
                    if (score < bestScore) {
                        bestScore = score;
                        best = cand;
                    }
                }
            }
            if (best == null) {
                for (String cand : state.onWindowHiddenClasses) {
                    if (inheritanceDepth(cand, DESC_IMS, state.superMap) == 1) {
                        best = cand;
                        break;
                    }
                }
            }
            if (best != null) {
                profile.imeServiceClass = DexScanner.descToClassName(best);
            }
        }
    }

    private static void pass2a(DexScanner dex, GboardProfile profile, ScanState state) {
        if (state.prefManagerDesc != null && state.prefFromOneArgWrapper) {
            int tid = dex.findTypeIndex(state.prefManagerDesc);
            int cdef = dex.findClassDefByTypeIdx(tid);
            if (cdef >= 0) {
                resolvePrefManagerClass(dex, cdef, state.prefManagerDesc, profile, state);
            }
        }

        if (state.prefReadDesc != null && !GboardProfile.has(profile.prefReadStringMethod)) {
            int tid = dex.findTypeIndex(state.prefReadDesc);
            int cdef = dex.findClassDefByTypeIdx(tid);
            if (cdef >= 0) {
                resolvePrefReadString(dex, cdef, profile);
            }
        }

        if (state.prefReadDesc != null && state.prefManagerDesc == null) {
            int rTid = dex.findTypeIndex(state.prefReadDesc);
            if (rTid >= 0) {
                for (int i = 0; i < dex.classCount; i++) {
                    if (dex.getClassDefSuperIdx(i) == rTid) {
                        String subDesc = dex.getType(dex.getClassDefTypeIdx(i));
                        if (tryResolvePrefManagerSubclass(dex, i, subDesc, profile, state)) {
                            break;
                        }
                    }
                }
            }
        }

        // voiceControllerClass：查找具体类中参数为 (String/CharSequence, voiceFeedMode, Z)V 的方法
        if (state.voiceFeedModeDesc != null && state.voiceControllerDesc == null) {
            int fmTid = dex.findTypeIndex(state.voiceFeedModeDesc);
            if (fmTid >= 0) {
                String targetProtoStr = "(Ljava/lang/String;" + state.voiceFeedModeDesc + "Z)V";
                String targetProtoCs = "(Ljava/lang/CharSequence;" + state.voiceFeedModeDesc + "Z)V";
                for (int i = 0; i < dex.classCount; i++) {
                    int acc = dex.getClassDefAccess(i);
                    if ((acc & (DexScanner.ACC_INTERFACE | DexScanner.ACC_ABSTRACT)) != 0) continue;
                    int cdataOff = dex.getClassDefDataOff(i);
                    if (cdataOff == 0) continue;
                    DexScanner.ClassData cd = dex.parseClassData(cdataOff);
                    for (DexScanner.EncodedMethod em : cd.virtualMethods) {
                        if (em.codeOff == 0) continue;
                        String proto = dex.getMethodProto(em.methodIdx);
                        if (targetProtoStr.equals(proto) || targetProtoCs.equals(proto)) {
                            String cDesc = dex.getType(dex.getClassDefTypeIdx(i));
                            state.voiceControllerDesc = cDesc;
                            profile.voiceControllerClass = DexScanner.descToClassName(cDesc);
                            profile.voiceControllerFeedMethod = dex.getMethodName(em.methodIdx);
                            break;
                        }
                    }
                    if (state.voiceControllerDesc != null) break;
                }
            }
        }

        // voiceEventClass 内部类
        if (state.voiceExtDesc != null && !GboardProfile.has(profile.voiceEventClass)) {
            int extTid = dex.findTypeIndex(state.voiceExtDesc);
            if (extTid >= 0) {
                for (int i = 0; i < dex.classCount; i++) {
                    int cdataOff = dex.getClassDefDataOff(i);
                    if (cdataOff == 0) continue;
                    DexScanner.ClassData cd = dex.parseClassData(cdataOff);
                    boolean holdsExt = false;
                    for (DexScanner.EncodedField ef : cd.instanceFields) {
                        if (dex.getFieldTypeIdx(ef.fieldIdx) == extTid) {
                            holdsExt = true;
                            break;
                        }
                    }
                    if (!holdsExt) continue;
                    for (DexScanner.EncodedMethod em : cd.virtualMethods) {
                        if (em.codeOff == 0) continue;
                        int pidx = dex.getMethodProtoIdx(em.methodIdx);
                        if (dex.getProtoParamCount(pidx) == 1
                                && "Z".equals(dex.getProtoReturnType(pidx))
                                && dex.methodHasIntConst(em.codeOff, KEYCODE_LAUNCH_VOICE_IME)) {
                            String evDesc = dex.getProtoParamType(pidx, 0);
                            if (evDesc != null && evDesc.startsWith("L")) {
                                String cDesc = dex.getType(dex.getClassDefTypeIdx(i));
                                profile.voiceEventClass = DexScanner.descToClassName(cDesc);
                                profile.voiceEventConsumeMethod = dex.getMethodName(em.methodIdx);
                                state.voiceEventParamDesc = evDesc;
                                resolveEventKeyCodeFromCaller(dex, em.codeOff, evDesc, profile);
                                break;
                            }
                        }
                    }
                    if (GboardProfile.has(profile.voiceEventClass)) break;
                }
            }
        }

        // apItemClass -> static ()L<apBuilder>;
        if (state.apItemDesc != null && state.apBuilderDesc != null && !GboardProfile.has(profile.apItemNewBuilderMethod)) {
            int tid = dex.findTypeIndex(state.apItemDesc);
            int cdef = dex.findClassDefByTypeIdx(tid);
            if (cdef >= 0) {
                DexScanner.ClassData cd = dex.parseClassData(dex.getClassDefDataOff(cdef));
                String targetProto = "()" + state.apBuilderDesc;
                for (DexScanner.EncodedMethod em : cd.directMethods) {
                    if ((em.accessFlags & DexScanner.ACC_STATIC) != 0
                            && targetProto.equals(dex.getMethodProto(em.methodIdx))) {
                        profile.apItemNewBuilderMethod = dex.getMethodName(em.methodIdx);
                        break;
                    }
                }
            }
        }

        // apManagerControllerField
        if (state.apManagerDesc != null && state.apControllerDesc != null
                && !GboardProfile.has(profile.apManagerControllerField)) {
            int tid = dex.findTypeIndex(state.apManagerDesc);
            int cdef = dex.findClassDefByTypeIdx(tid);
            if (cdef >= 0) {
                DexScanner.ClassData cd = dex.parseClassData(dex.getClassDefDataOff(cdef));
                for (DexScanner.EncodedField ef : cd.instanceFields) {
                    if (state.apControllerDesc.equals(dex.getFieldType(ef.fieldIdx))) {
                        profile.apManagerControllerField = dex.getFieldName(ef.fieldIdx);
                        break;
                    }
                }
            }
        }

        // apControllerClass 全部字段与方法
        if (state.apControllerDesc != null && !GboardProfile.has(profile.apControllerMoveMethod)) {
            int tid = dex.findTypeIndex(state.apControllerDesc);
            int cdef = dex.findClassDefByTypeIdx(tid);
            if (cdef >= 0) {
                resolveApController(dex, cdef, state.apControllerDesc, profile, state);
            }
        }

        // apOrderClass 字段
        if (state.apOrderDesc != null
                && (!GboardProfile.has(profile.apOrderPrefsField) || !GboardProfile.has(profile.apOrderDeviceModeField))) {
            int tid = dex.findTypeIndex(state.apOrderDesc);
            int cdef = dex.findClassDefByTypeIdx(tid);
            if (cdef >= 0) {
                resolveApOrderFields(dex, cdef, profile, state);
            }
        }
    }

    private static boolean needsPass2b(GboardProfile profile, ScanState state) {
        return (state.voiceControllerDesc != null && !GboardProfile.has(profile.voicePanelClass))
                || (state.prefReadDesc != null && !GboardProfile.has(profile.prefReadStringMethod))
                || (state.apOrderDesc != null && !GboardProfile.has(profile.apOrderPrefsField))
                || (state.voiceEventParamDesc != null && !GboardProfile.has(profile.voiceEventKeyCodeMethod))
                || (state.apManagerDesc != null && !GboardProfile.has(profile.apManagerClosePanelMethod));
    }

    private static void pass2b(DexScanner dex, GboardProfile profile, ScanState state) {
        if (state.prefReadDesc != null && !GboardProfile.has(profile.prefReadStringMethod)) {
            int tid = dex.findTypeIndex(state.prefReadDesc);
            int cdef = dex.findClassDefByTypeIdx(tid);
            if (cdef >= 0) {
                resolvePrefReadString(dex, cdef, profile);
            }
        }

        if (state.apOrderDesc != null
                && (!GboardProfile.has(profile.apOrderPrefsField) || !GboardProfile.has(profile.apOrderDeviceModeField))) {
            int tid = dex.findTypeIndex(state.apOrderDesc);
            int cdef = dex.findClassDefByTypeIdx(tid);
            if (cdef >= 0) {
                resolveApOrderFields(dex, cdef, profile, state);
            }
        }

        // voicePanelClass
        if (state.voiceControllerDesc != null && !GboardProfile.has(profile.voicePanelClass)) {
            int vcTid = dex.findTypeIndex(state.voiceControllerDesc);
            if (vcTid >= 0) {
                for (int i = 0; i < dex.classCount; i++) {
                    int cdataOff = dex.getClassDefDataOff(i);
                    if (cdataOff == 0) continue;
                    DexScanner.ClassData cd = dex.parseClassData(cdataOff);
                    for (DexScanner.EncodedMethod em : cd.directMethods) {
                        if (!"<init>".equals(dex.getMethodName(em.methodIdx))) continue;
                        int pidx = dex.getMethodProtoIdx(em.methodIdx);
                        int pcnt = dex.getProtoParamCount(pidx);
                        if (pcnt < 2) continue;
                        boolean hasCtx = false;
                        int ctrlIdx = -1;
                        for (int k = 0; k < pcnt; k++) {
                            String pt = dex.getProtoParamType(pidx, k);
                            if (DESC_CONTEXT.equals(pt)) hasCtx = true;
                            if (state.voiceControllerDesc.equals(pt)) ctrlIdx = k;
                        }
                        if (hasCtx && ctrlIdx >= 0) {
                            profile.voicePanelClass = DexScanner.descToClassName(dex.getType(dex.getClassDefTypeIdx(i)));
                            profile.voicePanelControllerArgIndex = ctrlIdx;
                            break;
                        }
                    }
                    if (GboardProfile.has(profile.voicePanelClass)) break;
                }
            }
        }

        // Event keyCode 方法兜底
        if (state.voiceEventParamDesc != null && !GboardProfile.has(profile.voiceEventKeyCodeMethod)) {
            int evTid = dex.findTypeIndex(state.voiceEventParamDesc);
            int cdef = dex.findClassDefByTypeIdx(evTid);
            if (cdef >= 0) {
                DexScanner.ClassData cd = dex.parseClassData(dex.getClassDefDataOff(cdef));
                for (DexScanner.EncodedMethod em : cd.virtualMethods) {
                    if (em.codeOff == 0 || !"()I".equals(dex.getMethodProto(em.methodIdx))) continue;
                    boolean readsArrayField = false;
                    boolean readsOtherIntField = false;
                    for (int fid : dex.getMethodFields(em.codeOff)) {
                        String fc = dex.getFieldClass(fid);
                        String ft = dex.getFieldType(fid);
                        if (state.voiceEventParamDesc.equals(fc) && ft != null && ft.startsWith("[L")) {
                            readsArrayField = true;
                        } else if (!state.voiceEventParamDesc.equals(fc) && "I".equals(ft)) {
                            readsOtherIntField = true;
                        }
                    }
                    if (readsArrayField && readsOtherIntField) {
                        profile.voiceEventKeyCodeMethod = dex.getMethodName(em.methodIdx);
                        profile.voiceEventKeyCodeField = "";
                        break;
                    }
                }
            }
        }

        // apManagerClosePanelMethod 兜底：找 (ZZ)V 中调用 apController.(Z)V 的方法
        if (state.apManagerDesc != null && state.apControllerDesc != null
                && !GboardProfile.has(profile.apManagerClosePanelMethod)) {
            int tid = dex.findTypeIndex(state.apManagerDesc);
            int cdef = dex.findClassDefByTypeIdx(tid);
            if (cdef >= 0) {
                DexScanner.ClassData cd = dex.parseClassData(dex.getClassDefDataOff(cdef));
                for (DexScanner.EncodedMethod em : cd.virtualMethods) {
                    if (em.codeOff == 0 || !"(ZZ)V".equals(dex.getMethodProto(em.methodIdx))) continue;
                    for (int mid : dex.getMethodInvokes(em.codeOff)) {
                        if (state.apControllerDesc.equals(dex.getMethodClass(mid))
                                && "(Z)V".equals(dex.getMethodProto(mid))) {
                            profile.apManagerClosePanelMethod = dex.getMethodName(em.methodIdx);
                            break;
                        }
                    }
                    if (GboardProfile.has(profile.apManagerClosePanelMethod)) break;
                }
            }
        }
    }

    private static void resolvePrefManagerClass(DexScanner dex, int cdef, String mgrDesc,
                                                GboardProfile profile, ScanState state) {
        DexScanner.ClassData cd = dex.parseClassData(dex.getClassDefDataOff(cdef));
        int superIdx = dex.getClassDefSuperIdx(cdef);
        String superDesc = superIdx == DexScanner.NO_INDEX ? null : dex.getType(superIdx);

        String factoryProto = "(" + DESC_CONTEXT + ")" + mgrDesc;
        for (DexScanner.EncodedMethod em : cd.directMethods) {
            if ((em.accessFlags & DexScanner.ACC_STATIC) != 0 && factoryProto.equals(dex.getMethodProto(em.methodIdx))) {
                profile.prefManagerGetMethod = dex.getMethodName(em.methodIdx);
                break;
            }
        }

        for (DexScanner.EncodedMethod em : cd.virtualMethods) {
            if ("(Ljava/lang/String;Z)V".equals(dex.getMethodProto(em.methodIdx))) {
                boolean callsPutBool = false;
                for (int mid : dex.getMethodInvokes(em.codeOff)) {
                    if (DESC_SP_EDITOR.equals(dex.getMethodClass(mid))
                            && "putBoolean".equals(dex.getMethodName(mid))) {
                        callsPutBool = true;
                        break;
                    }
                }
                if (callsPutBool || !GboardProfile.has(profile.prefManagerSetBoolMethod)) {
                    profile.prefManagerSetBoolMethod = dex.getMethodName(em.methodIdx);
                    if (callsPutBool) break;
                }
            }
        }

        if (state.decoderPrefTargetMethod != null && !GboardProfile.has(profile.prefReadBoolMethod)) {
            for (DexScanner.EncodedMethod em : cd.virtualMethods) {
                if (state.decoderPrefTargetMethod.equals(dex.getMethodName(em.methodIdx))
                        && "(I)Z".equals(dex.getMethodProto(em.methodIdx))) {
                    for (int mid : dex.getMethodInvokes(em.codeOff)) {
                        if ("(IZ)Z".equals(dex.getMethodProto(mid))) {
                            state.prefReadDesc = dex.getMethodClass(mid);
                            profile.prefReadClass = DexScanner.descToClassName(state.prefReadDesc);
                            profile.prefReadBoolMethod = dex.getMethodName(mid);
                            break;
                        }
                    }
                    break;
                }
            }
            if (state.prefReadDesc == null && superDesc != null && !DESC_OBJECT.equals(superDesc)) {
                state.prefReadDesc = superDesc;
                profile.prefReadClass = DexScanner.descToClassName(superDesc);
            }
        }
    }

    private static boolean tryResolvePrefManagerSubclass(DexScanner dex, int cdef, String subDesc,
                                                         GboardProfile profile, ScanState state) {
        DexScanner.ClassData cd = dex.parseClassData(dex.getClassDefDataOff(cdef));
        String factoryProto = "(" + DESC_CONTEXT + ")" + subDesc;
        String getMethod = null;
        for (DexScanner.EncodedMethod em : cd.directMethods) {
            if ((em.accessFlags & DexScanner.ACC_STATIC) != 0 && factoryProto.equals(dex.getMethodProto(em.methodIdx))) {
                getMethod = dex.getMethodName(em.methodIdx);
                break;
            }
        }
        if (getMethod == null) return false;
        state.prefManagerDesc = subDesc;
        profile.prefManagerClass = DexScanner.descToClassName(subDesc);
        profile.prefManagerGetMethod = getMethod;
        for (DexScanner.EncodedMethod em : cd.virtualMethods) {
            if ("(Ljava/lang/String;Z)V".equals(dex.getMethodProto(em.methodIdx))) {
                profile.prefManagerSetBoolMethod = dex.getMethodName(em.methodIdx);
                for (int mid : dex.getMethodInvokes(em.codeOff)) {
                    if (DESC_SP_EDITOR.equals(dex.getMethodClass(mid))
                            && "putBoolean".equals(dex.getMethodName(mid))) {
                        return true;
                    }
                }
            }
        }
        return GboardProfile.has(profile.prefManagerSetBoolMethod);
    }

    private static void resolvePrefReadString(DexScanner dex, int cdef, GboardProfile profile) {
        DexScanner.ClassData cd = dex.parseClassData(dex.getClassDefDataOff(cdef));
        for (DexScanner.EncodedMethod em : cd.virtualMethods) {
            if ("(ILjava/lang/String;)Ljava/lang/String;".equals(dex.getMethodProto(em.methodIdx))) {
                profile.prefReadStringMethod = dex.getMethodName(em.methodIdx);
                break;
            }
        }
    }

    private static void resolveEventKeyCodeFromCaller(DexScanner dex, int codeOff, String evDesc, GboardProfile profile) {
        for (int mid : dex.getMethodInvokes(codeOff)) {
            if (evDesc.equals(dex.getMethodClass(mid)) && "()I".equals(dex.getMethodProto(mid))) {
                profile.voiceEventKeyCodeMethod = dex.getMethodName(mid);
                profile.voiceEventKeyCodeField = "";
                return;
            }
        }
        for (int mid : dex.getMethodInvokes(codeOff)) {
            if (evDesc.equals(dex.getMethodClass(mid)) && dex.getProtoParamCount(dex.getMethodProtoIdx(mid)) == 0) {
                String ret = dex.getProtoReturnType(dex.getMethodProtoIdx(mid));
                if (ret != null && ret.startsWith("L")) {
                    for (int fid : dex.getMethodFields(codeOff)) {
                        if (ret.equals(dex.getFieldClass(fid)) && "I".equals(dex.getFieldType(fid))) {
                            profile.voiceEventKeyCodeMethod = dex.getMethodName(mid);
                            profile.voiceEventKeyCodeField = dex.getFieldName(fid);
                            return;
                        }
                    }
                }
            }
        }
    }

    private static void resolveApController(DexScanner dex, int cdef, String ctrlDesc,
                                            GboardProfile profile, ScanState state) {
        DexScanner.ClassData cd = dex.parseClassData(dex.getClassDefDataOff(cdef));

        for (DexScanner.EncodedField ef : cd.instanceFields) {
            String ftype = dex.getFieldType(ef.fieldIdx);
            String fname = dex.getFieldName(ef.fieldIdx);
            if (!GboardProfile.has(profile.apControllerBarField) && state.barDirectInterfaces.contains(ftype)) {
                profile.apControllerBarField = fname;
                state.apBarFieldTypeDesc = ftype;
            } else if (!GboardProfile.has(profile.apControllerPanelField) && state.panelDirectInterfaces.contains(ftype)) {
                profile.apControllerPanelField = fname;
            } else if (!GboardProfile.has(profile.apControllerOrderField)
                    && state.apOrderDesc != null && state.apOrderDesc.equals(ftype)) {
                profile.apControllerOrderField = fname;
            }
        }

        String registerProto = state.apItemDesc != null ? "(" + state.apItemDesc + "Z)V" : null;
        int strRemoveAp = dex.findStringIndex("removeAccessPoint");
        Set<String> registerCalledVoidMethods = new HashSet<>();

        for (DexScanner.EncodedMethod em : cd.virtualMethods) {
            if (em.codeOff == 0) continue;
            String mname = dex.getMethodName(em.methodIdx);
            String proto = dex.getMethodProto(em.methodIdx);

            if (registerProto != null && registerProto.equals(proto)) {
                profile.apControllerRegisterMethod = mname;
                List<Integer> fields = dex.getMethodFields(em.codeOff);
                List<Integer> calls = dex.getMethodInvokes(em.codeOff);
                for (int mid : calls) {
                    if ("put".equals(dex.getMethodName(mid))
                            && "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;".equals(dex.getMethodProto(mid))) {
                        String mapType = dex.getMethodClass(mid);
                        for (int fid : fields) {
                            if (ctrlDesc.equals(dex.getFieldClass(fid)) && mapType.equals(dex.getFieldType(fid))) {
                                profile.apControllerRegistryField = dex.getFieldName(fid);
                                break;
                            }
                        }
                    } else if (ctrlDesc.equals(dex.getMethodClass(mid)) && "()V".equals(dex.getMethodProto(mid))) {
                        registerCalledVoidMethods.add(dex.getMethodName(mid));
                    }
                }
            }

            if ("(Ljava/lang/String;IZ)V".equals(proto)) {
                profile.apControllerMoveMethod = mname;
                for (int mid : dex.getMethodInvokes(em.codeOff)) {
                    if ("()I".equals(dex.getMethodProto(mid))) {
                        String mc = dex.getMethodClass(mid);
                        if ((state.apBarFieldTypeDesc != null && state.apBarFieldTypeDesc.equals(mc))
                                || state.barDirectInterfaces.contains(mc)) {
                            profile.apBarPinnedCountMethod = dex.getMethodName(mid);
                            break;
                        }
                    }
                }
            }

            if (proto.startsWith("(Ljava/lang/String;)")) {
                boolean isRemoveRet = state.apItemDesc != null && proto.equals("(Ljava/lang/String;)" + state.apItemDesc);
                boolean hasRemoveStr = strRemoveAp >= 0 && dex.methodHasString(em.codeOff, strRemoveAp);
                if (isRemoveRet || hasRemoveStr) {
                    profile.apControllerRemoveMethod = mname;
                }
            }
        }

        if (!GboardProfile.has(profile.apControllerRemoveMethod) && GboardProfile.has(profile.apControllerRegistryField)) {
            for (DexScanner.EncodedMethod em : cd.virtualMethods) {
                if (em.codeOff == 0 || !dex.getMethodProto(em.methodIdx).startsWith("(Ljava/lang/String;)")) continue;
                boolean touchesReg = false;
                boolean touchesOrder = false;
                boolean callsRemove = false;
                for (int fid : dex.getMethodFields(em.codeOff)) {
                    if (ctrlDesc.equals(dex.getFieldClass(fid))) {
                        String fn = dex.getFieldName(fid);
                        if (fn.equals(profile.apControllerRegistryField)) touchesReg = true;
                        if (fn.equals(profile.apControllerOrderField)) touchesOrder = true;
                    }
                }
                for (int mid : dex.getMethodInvokes(em.codeOff)) {
                    if ("remove".equals(dex.getMethodName(mid))) callsRemove = true;
                }
                if (touchesReg && callsRemove && !touchesOrder) {
                    profile.apControllerRemoveMethod = dex.getMethodName(em.methodIdx);
                    break;
                }
            }
        }

        for (DexScanner.EncodedMethod em : cd.virtualMethods) {
            if (em.codeOff == 0 || !("()" + DESC_LIST).equals(dex.getMethodProto(em.methodIdx))) continue;
            boolean touchesOrder = false;
            boolean touchesReg = false;
            for (int fid : dex.getMethodFields(em.codeOff)) {
                if (ctrlDesc.equals(dex.getFieldClass(fid))) {
                    String fn = dex.getFieldName(fid);
                    if (fn.equals(profile.apControllerOrderField)) touchesOrder = true;
                    if (fn.equals(profile.apControllerRegistryField)) touchesReg = true;
                }
            }
            if (touchesOrder && touchesReg) {
                profile.apControllerVisibleItemsMethod = dex.getMethodName(em.methodIdx);
                break;
            }
        }

        for (DexScanner.EncodedMethod em : cd.virtualMethods) {
            if (em.codeOff == 0 || !"()V".equals(dex.getMethodProto(em.methodIdx))) continue;
            String mname = dex.getMethodName(em.methodIdx);
            if (!GboardProfile.has(profile.apControllerUpdateMethod)
                    && (registerCalledVoidMethods.isEmpty() || registerCalledVoidMethods.contains(mname))) {
                for (int mid : dex.getMethodInvokes(em.codeOff)) {
                    if (ctrlDesc.equals(dex.getMethodClass(mid))
                            && dex.getMethodName(mid).equals(profile.apControllerVisibleItemsMethod)) {
                        profile.apControllerUpdateMethod = mname;
                        break;
                    }
                }
            }
            if (!GboardProfile.has(profile.apControllerOpenPanelMethod)
                    && GboardProfile.has(profile.apPanelSetItemsMethod)
                    && !mname.equals(profile.apControllerUpdateMethod)) {
                for (int mid : dex.getMethodInvokes(em.codeOff)) {
                    if (state.panelDirectInterfaces.contains(dex.getMethodClass(mid))
                            && profile.apPanelSetItemsMethod.equals(dex.getMethodName(mid))
                            && "(Ljava/util/List;)V".equals(dex.getMethodProto(mid))) {
                        profile.apControllerOpenPanelMethod = mname;
                        break;
                    }
                }
            }
        }
    }

    private static void resolveApOrderFields(DexScanner dex, int cdef, GboardProfile profile, ScanState state) {
        DexScanner.ClassData cd = dex.parseClassData(dex.getClassDefDataOff(cdef));
        for (DexScanner.EncodedField ef : cd.instanceFields) {
            String ft = dex.getFieldType(ef.fieldIdx);
            String fn = dex.getFieldName(ef.fieldIdx);
            if (!GboardProfile.has(profile.apOrderPrefsField)
                    && ((state.prefManagerDesc != null && state.prefManagerDesc.equals(ft))
                    || (state.prefReadDesc != null && state.prefReadDesc.equals(ft)))) {
                profile.apOrderPrefsField = fn;
            }
            if (!GboardProfile.has(profile.apOrderDeviceModeField)
                    && state.deviceModeEnumDesc != null && state.deviceModeEnumDesc.equals(ft)) {
                profile.apOrderDeviceModeField = fn;
            }
        }
    }

    private static int inheritanceDepth(String cls, String targetSuper, Map<String, String> superMap) {
        String cur = superMap.get(cls);
        int depth = 1;
        while (cur != null && depth <= 10) {
            if (targetSuper.equals(cur)) return depth;
            cur = superMap.get(cur);
            depth++;
        }
        return -1;
    }

    private static List<ZipEntry> collectDexEntries(ZipFile zip) {
        List<ZipEntry> list = new ArrayList<>();
        Enumeration<? extends ZipEntry> entries = zip.entries();
        while (entries.hasMoreElements()) {
            ZipEntry e = entries.nextElement();
            String n = e.getName();
            if (!n.contains("/") && n.startsWith("classes") && n.endsWith(".dex")) {
                list.add(e);
            }
        }
        Collections.sort(list, new Comparator<ZipEntry>() {
            @Override
            public int compare(ZipEntry a, ZipEntry b) {
                return dexOrdinal(a.getName()) - dexOrdinal(b.getName());
            }
        });
        return list;
    }

    private static int dexOrdinal(String name) {
        if ("classes.dex".equals(name)) return 1;
        String num = name.substring("classes".length(), name.length() - ".dex".length());
        try {
            return Integer.parseInt(num);
        } catch (NumberFormatException e) {
            return 9999;
        }
    }

    private static byte[] readZipEntry(ZipFile zip, ZipEntry entry) throws IOException {
        long size = entry.getSize();
        int cap = (size > 0 && size < Integer.MAX_VALUE) ? (int) size : 65536;
        byte[] buf = new byte[cap];
        int len = 0;
        try (InputStream is = zip.getInputStream(entry)) {
            int n;
            while ((n = is.read(buf, len, buf.length - len)) != -1) {
                len += n;
                if (len == buf.length) {
                    byte[] next = new byte[buf.length * 2];
                    System.arraycopy(buf, 0, next, 0, len);
                    buf = next;
                }
            }
        }
        if (len == buf.length) return buf;
        byte[] exact = new byte[len];
        System.arraycopy(buf, 0, exact, 0, len);
        return exact;
    }
}

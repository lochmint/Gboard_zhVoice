package io.github.lochmint.gbzhvoice;

import java.io.BufferedInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 纯 Java 解析 APK 中的 {@code resources.arsc} 与 {@code AndroidManifest.xml}：
 * 按资源值（而非被混淆的资源名）定位 6 个目标资源 ID，支持 UTF-8/UTF-16 字符串池、
 * Android 12+ {@code FLAG_SPARSE}、{@code FLAG_OFFSET16} 与 {@code FLAG_COMPACT} 条目。
 */
public final class ArscScanner {

    private static final int RES_STRING_POOL_TYPE = 0x0001;
    private static final int RES_TABLE_TYPE = 0x0002;
    private static final int RES_XML_TYPE = 0x0003;
    private static final int RES_XML_START_ELEMENT_TYPE = 0x0102;
    private static final int RES_XML_RESOURCE_MAP_TYPE = 0x0180;
    private static final int RES_TABLE_PACKAGE_TYPE = 0x0200;
    private static final int RES_TABLE_TYPE_TYPE = 0x0201;

    private static final int FLAG_UTF8 = 0x0100;
    private static final int TYPE_FLAG_SPARSE = 0x01;
    private static final int TYPE_FLAG_OFFSET16 = 0x02;
    private static final int ENTRY_FLAG_COMPLEX = 0x0001;
    private static final int ENTRY_FLAG_COMPACT = 0x0008;

    private static final int VALUE_TYPE_REFERENCE = 0x01;
    private static final int VALUE_TYPE_STRING = 0x03;

    private static final int ATTR_VERSION_CODE = 0x0101021b;
    private static final int ATTR_VERSION_NAME = 0x0101021c;

    public static final class ArscResult {
        public int resScTc;
        public int resAccessPointsOrder;
        public int resFoldableAccessPointsOrder;
        public int resLabelTrad;
        public int resLabelVoice;
        public int resAccessPointIds;
        public final List<Integer> accessPointIdsCandidates = new ArrayList<>();
    }

    public static final class ManifestInfo {
        public String versionName = "";
        public long versionCode = 0L;
    }

    private ArscScanner() {
    }

    /** 流式扫描 resources.arsc，仅在内存中保留全局字符串池与默认配置的 string/array 块。 */
    public static ArscResult scan(ZipFile apk) throws IOException {
        ArscResult result = new ArscResult();
        ZipEntry entry = apk.getEntry("resources.arsc");
        if (entry == null) {
            return result;
        }

        StringPool globalPool = null;
        Map<Integer, String> defaultStrings = new HashMap<>(16384);
        Map<Integer, Integer> stringRefs = new HashMap<>();
        Map<Integer, List<long[]>> bagArrays = new HashMap<>();
        int fallbackLabelTrad = 0;
        int fallbackLabelVoice = 0;

        try (InputStream raw = new BufferedInputStream(apk.getInputStream(entry), 65536)) {
            byte[] hdr = new byte[8];
            if (!readFullyOrEof(raw, hdr, 0, 8)) {
                return result;
            }
            int rootType = u16(hdr, 0);
            int rootHdrSize = u16(hdr, 2);
            int rootSize = i32(hdr, 4);
            if (rootType != RES_TABLE_TYPE || rootHdrSize < 12) {
                return result;
            }
            skipFully(raw, rootHdrSize - 8);
            long rootPos = rootHdrSize;

            while (rootPos + 8 <= rootSize) {
                if (!readFullyOrEof(raw, hdr, 0, 8)) {
                    break;
                }
                int chunkType = u16(hdr, 0);
                int chunkHdrSize = u16(hdr, 2);
                int chunkSize = i32(hdr, 4);
                if (chunkSize < 8 || rootPos + chunkSize > rootSize) {
                    break;
                }

                if (chunkType == RES_STRING_POOL_TYPE && globalPool == null) {
                    byte[] chunk = readRestOfChunk(raw, hdr, chunkSize);
                    globalPool = new StringPool(chunk, 0);
                } else if (chunkType == RES_TABLE_PACKAGE_TYPE && globalPool != null) {
                    byte[] pkgHdr = new byte[chunkHdrSize];
                    System.arraycopy(hdr, 0, pkgHdr, 0, 8);
                    readFully(raw, pkgHdr, 8, chunkHdrSize - 8);
                    int pkgId = i32(pkgHdr, 8);
                    int typeStringsOff = i32(pkgHdr, 268);

                    StringPool typeNames = null;
                    int stringTypeId = -1;
                    int arrayTypeId = -1;

                    long pkgPos = chunkHdrSize;
                    while (pkgPos + 8 <= chunkSize) {
                        if (!readFullyOrEof(raw, hdr, 0, 8)) {
                            break;
                        }
                        int subType = u16(hdr, 0);
                        int subHdrSize = u16(hdr, 2);
                        int subSize = i32(hdr, 4);
                        if (subSize < 8 || pkgPos + subSize > chunkSize) {
                            break;
                        }

                        if (subType == RES_STRING_POOL_TYPE && typeNames == null && pkgPos == typeStringsOff) {
                            byte[] subChunk = readRestOfChunk(raw, hdr, subSize);
                            typeNames = new StringPool(subChunk, 0);
                            for (int i = 0; i < typeNames.stringCount; i++) {
                                String tn = typeNames.get(i);
                                if ("string".equals(tn)) {
                                    stringTypeId = i + 1;
                                } else if ("array".equals(tn)) {
                                    arrayTypeId = i + 1;
                                }
                            }
                        } else if (subType == RES_TABLE_TYPE_TYPE && pkgId == 0x7f) {
                            // 先只读 ResTable_type header 判断是否需要该 chunk
                            byte[] typeHdr = new byte[subHdrSize];
                            System.arraycopy(hdr, 0, typeHdr, 0, 8);
                            readFully(raw, typeHdr, 8, subHdrSize - 8);
                            int typeId = typeHdr[8] & 0xff;
                            int cfgKind = classifyConfig(typeHdr, 20, subHdrSize);
                            boolean wantString = (stringTypeId < 0 || typeId == stringTypeId) && cfgKind != CFG_OTHER;
                            boolean wantArray = (arrayTypeId < 0 || typeId == arrayTypeId) && cfgKind == CFG_DEFAULT;

                            if (wantString || wantArray) {
                                byte[] body = new byte[subSize];
                                System.arraycopy(typeHdr, 0, body, 0, subHdrSize);
                                readFully(raw, body, subHdrSize, subSize - subHdrSize);
                                int[] fb = parseTypeChunk(
                                        body, pkgId, typeId, cfgKind, wantString, wantArray,
                                        globalPool, defaultStrings, stringRefs, bagArrays, result);
                                if (fb[0] != 0 && fallbackLabelTrad == 0) fallbackLabelTrad = fb[0];
                                if (fb[1] != 0 && fallbackLabelVoice == 0) fallbackLabelVoice = fb[1];
                            } else {
                                skipFully(raw, subSize - subHdrSize);
                            }
                        } else {
                            skipFully(raw, subSize - 8);
                        }
                        pkgPos += subSize;
                    }
                    if (pkgPos < chunkSize) {
                        skipFully(raw, chunkSize - pkgPos);
                    }
                } else {
                    skipFully(raw, chunkSize - 8);
                }
                rootPos += chunkSize;
            }
        }

        if (result.resLabelTrad == 0) {
            result.resLabelTrad = fallbackLabelTrad;
        }
        if (result.resLabelVoice == 0) {
            result.resLabelVoice = fallbackLabelVoice;
        }

        // 解析间接字符串引用（若有）
        for (Map.Entry<Integer, Integer> e : stringRefs.entrySet()) {
            int rid = e.getKey();
            if (!defaultStrings.containsKey(rid)) {
                String resolved = resolveStringRef(e.getValue(), defaultStrings, stringRefs, 0);
                if (resolved != null) {
                    defaultStrings.put(rid, resolved);
                    matchTargetString(rid, resolved, result);
                }
            }
        }

        // 匹配 access_point_ids string-array
        if (globalPool != null) {
            Set<String> seen = new HashSet<>();
            for (Map.Entry<Integer, List<long[]>> e : bagArrays.entrySet()) {
                List<long[]> items = e.getValue();
                if (items.size() < 4) {
                    continue;
                }
                seen.clear();
                for (long[] pair : items) {
                    int dtype = (int) pair[0];
                    int dval = (int) pair[1];
                    String val = null;
                    if (dtype == VALUE_TYPE_STRING && dval >= 0 && dval < globalPool.stringCount) {
                        val = globalPool.get(dval);
                    } else if (dtype == VALUE_TYPE_REFERENCE) {
                        val = resolveStringRef(dval, defaultStrings, stringRefs, 0);
                    }
                    if (val != null) {
                        if ("sticker".equals(val) || "gif_search".equals(val)
                                || "translate".equals(val) || "clipboard".equals(val)) {
                            seen.add(val);
                            if (seen.size() == 4) {
                                break;
                            }
                        }
                    }
                }
                if (seen.size() == 4) {
                    int rid = e.getKey();
                    result.accessPointIdsCandidates.add(rid);
                    if (result.resAccessPointIds == 0) {
                        result.resAccessPointIds = rid;
                    }
                }
            }
        }

        return result;
    }

    /** 从 APK 的二进制 AndroidManifest.xml 直接读取 versionName 与 versionCode（无 IPC）。 */
    public static ManifestInfo readApkManifestInfo(ZipFile apk) {
        ManifestInfo info = new ManifestInfo();
        ZipEntry entry = apk.getEntry("AndroidManifest.xml");
        if (entry == null) {
            return info;
        }
        try (InputStream is = apk.getInputStream(entry)) {
            byte[] data = readAllBytes(is, (int) Math.min(entry.getSize(), 2 * 1024 * 1024));
            if (data.length < 8 || u16(data, 0) != RES_XML_TYPE) {
                return info;
            }
            int pos = u16(data, 2);
            StringPool pool = null;
            int[] resIds = null;
            while (pos + 8 <= data.length) {
                int ctype = u16(data, pos);
                int chsz = u16(data, pos + 2);
                int csz = i32(data, pos + 4);
                if (csz < 8 || pos + csz > data.length) {
                    break;
                }
                if (ctype == RES_STRING_POOL_TYPE && pool == null) {
                    pool = new StringPool(data, pos);
                } else if (ctype == RES_XML_RESOURCE_MAP_TYPE) {
                    int count = (csz - chsz) / 4;
                    resIds = new int[count];
                    for (int i = 0; i < count; i++) {
                        resIds[i] = i32(data, pos + chsz + i * 4);
                    }
                } else if (ctype == RES_XML_START_ELEMENT_TYPE && pool != null) {
                    int ext = pos + chsz;
                    if (ext + 20 > pos + csz) {
                        break;
                    }
                    int nameIdx = i32(data, ext + 4);
                    int attrStart = u16(data, ext + 8);
                    int attrSize = u16(data, ext + 10);
                    int attrCount = u16(data, ext + 12);
                    String tag = nameIdx >= 0 && nameIdx < pool.stringCount ? pool.get(nameIdx) : "";
                    if ("manifest".equals(tag)) {
                        int aBase = ext + attrStart;
                        for (int i = 0; i < attrCount; i++) {
                            int ap = aBase + i * attrSize;
                            if (ap + 20 > pos + csz) break;
                            int attrNameIdx = i32(data, ap + 4);
                            int rawStrIdx = i32(data, ap + 8);
                            int valType = data[ap + 15] & 0xff;
                            int valData = i32(data, ap + 16);
                            int attrResId = (resIds != null && attrNameIdx >= 0 && attrNameIdx < resIds.length)
                                    ? resIds[attrNameIdx] : 0;
                            String attrName = (attrNameIdx >= 0 && attrNameIdx < pool.stringCount)
                                    ? pool.get(attrNameIdx) : "";
                            if (attrResId == ATTR_VERSION_NAME || "versionName".equals(attrName)) {
                                if (rawStrIdx >= 0 && rawStrIdx < pool.stringCount) {
                                    info.versionName = pool.get(rawStrIdx);
                                } else if (valType == VALUE_TYPE_STRING && valData >= 0 && valData < pool.stringCount) {
                                    info.versionName = pool.get(valData);
                                }
                            } else if (attrResId == ATTR_VERSION_CODE || "versionCode".equals(attrName)) {
                                info.versionCode = valData & 0xffffffffL;
                            }
                        }
                        break;
                    }
                }
                pos += csz;
            }
        } catch (IOException | RuntimeException ignored) {
        }
        return info;
    }

    private static final int CFG_OTHER = 0;
    private static final int CFG_DEFAULT = 1;
    private static final int CFG_EN = 2;

    private static int classifyConfig(byte[] typeHdr, int cfgOff, int hdrSize) {
        if (cfgOff + 4 > hdrSize) return CFG_OTHER;
        int cfgSize = i32(typeHdr, cfgOff);
        int end = Math.min(hdrSize, cfgOff + cfgSize);
        boolean allZero = true;
        boolean onlyEnLang = true;
        for (int i = cfgOff + 4; i < end; i++) {
            int b = typeHdr[i] & 0xff;
            if (b != 0) {
                allZero = false;
                if (i == cfgOff + 8) {
                    if (b != 'e') onlyEnLang = false;
                } else if (i == cfgOff + 9) {
                    if (b != 'n') onlyEnLang = false;
                } else {
                    onlyEnLang = false;
                    break;
                }
            }
        }
        if (allZero) return CFG_DEFAULT;
        if (onlyEnLang && end >= cfgOff + 10 && typeHdr[cfgOff + 8] == 'e' && typeHdr[cfgOff + 9] == 'n') {
            return CFG_EN;
        }
        return CFG_OTHER;
    }

    private static int[] parseTypeChunk(
            byte[] buf, int pkgId, int typeId, int cfgKind,
            boolean wantString, boolean wantArray,
            StringPool globalPool,
            Map<Integer, String> defaultStrings,
            Map<Integer, Integer> stringRefs,
            Map<Integer, List<long[]>> bagArrays,
            ArscResult result) {
        int[] fallbackLabels = new int[2];
        int hdrSize = u16(buf, 2);
        int flags = buf[9] & 0xff;
        int entryCount = i32(buf, 12);
        int entriesStart = i32(buf, 16);
        boolean sparse = (flags & TYPE_FLAG_SPARSE) != 0;
        boolean offset16 = (flags & TYPE_FLAG_OFFSET16) != 0;

        for (int i = 0; i < entryCount; i++) {
            int entryIdx;
            int relOff;
            if (sparse) {
                int p = hdrSize + i * 4;
                if (p + 4 > buf.length) break;
                entryIdx = u16(buf, p);
                relOff = u16(buf, p + 2) * 4;
            } else if (offset16) {
                int p = hdrSize + i * 2;
                if (p + 2 > buf.length) break;
                int raw = u16(buf, p);
                if (raw == 0xffff) continue;
                entryIdx = i;
                relOff = raw * 4;
            } else {
                int p = hdrSize + i * 4;
                if (p + 4 > buf.length) break;
                int raw = i32(buf, p);
                if (raw == -1) continue;
                entryIdx = i;
                relOff = raw;
            }

            int epos = entriesStart + relOff;
            if (epos < 0 || epos + 8 > buf.length) continue;

            int f0 = u16(buf, epos);
            int eflags = u16(buf, epos + 2);
            int resId = (pkgId << 24) | (typeId << 16) | entryIdx;

            if ((eflags & ENTRY_FLAG_COMPACT) != 0) {
                if (!wantString) continue;
                int dtype = (eflags >>> 8) & 0xff;
                int dval = i32(buf, epos + 4);
                handleSimpleStringEntry(resId, cfgKind, dtype, dval, globalPool,
                        defaultStrings, stringRefs, result, fallbackLabels);
            } else if ((eflags & ENTRY_FLAG_COMPLEX) != 0) {
                if (!wantArray || epos + 16 > buf.length) continue;
                int esize = f0;
                int count = i32(buf, epos + 12);
                if (count < 4 || count > 2048) continue;
                int mpos = epos + esize;
                List<long[]> items = new ArrayList<>(count);
                for (int k = 0; k < count; k++) {
                    if (mpos + 12 > buf.length) break;
                    int vsize = u16(buf, mpos + 4);
                    if (vsize < 8 || mpos + 4 + vsize > buf.length) break;
                    int dtype = buf[mpos + 7] & 0xff;
                    int dval = i32(buf, mpos + 8);
                    items.add(new long[]{dtype, dval});
                    mpos += 4 + vsize;
                }
                if (items.size() >= 4) {
                    bagArrays.put(resId, items);
                }
            } else {
                if (!wantString) continue;
                int esize = f0;
                if (epos + esize + 8 > buf.length) continue;
                int dtype = buf[epos + esize + 3] & 0xff;
                int dval = i32(buf, epos + esize + 4);
                handleSimpleStringEntry(resId, cfgKind, dtype, dval, globalPool,
                        defaultStrings, stringRefs, result, fallbackLabels);
            }
        }
        return fallbackLabels;
    }

    private static void handleSimpleStringEntry(
            int resId, int cfgKind, int dtype, int dval,
            StringPool globalPool,
            Map<Integer, String> defaultStrings,
            Map<Integer, Integer> stringRefs,
            ArscResult result,
            int[] fallbackLabels) {
        if (dtype == VALUE_TYPE_STRING) {
            if (dval < 0 || dval >= globalPool.stringCount) return;
            String val = globalPool.get(dval);
            if (cfgKind == CFG_DEFAULT) {
                defaultStrings.put(resId, val);
                matchTargetString(resId, val, result);
            } else if (cfgKind == CFG_EN) {
                if ("Traditional Chinese".equals(val) && fallbackLabels[0] == 0) {
                    fallbackLabels[0] = resId;
                } else if ("Voice typing".equals(val) && fallbackLabels[1] == 0) {
                    fallbackLabels[1] = resId;
                }
            }
        } else if (dtype == VALUE_TYPE_REFERENCE && cfgKind == CFG_DEFAULT) {
            stringRefs.put(resId, dval);
        }
    }

    private static void matchTargetString(int resId, String val, ArscResult result) {
        if ("enable_sc_tc_conversion".equals(val)) {
            if (result.resScTc == 0) result.resScTc = resId;
        } else if ("access_points_showing_order".equals(val)) {
            if (result.resAccessPointsOrder == 0) result.resAccessPointsOrder = resId;
        } else if ("foldable_access_points_showing_order".equals(val)) {
            if (result.resFoldableAccessPointsOrder == 0) result.resFoldableAccessPointsOrder = resId;
        } else if ("Traditional Chinese".equals(val)) {
            if (result.resLabelTrad == 0) result.resLabelTrad = resId;
        } else if ("Voice typing".equals(val)) {
            if (result.resLabelVoice == 0) result.resLabelVoice = resId;
        }
    }

    private static String resolveStringRef(int resId, Map<Integer, String> strings,
                                           Map<Integer, Integer> refs, int depth) {
        if (depth > 3) return null;
        String direct = strings.get(resId);
        if (direct != null) return direct;
        Integer next = refs.get(resId);
        if (next != null && next != resId) {
            return resolveStringRef(next, strings, refs, depth + 1);
        }
        return null;
    }

    /** 懒解码 ResStringPool，仅按需将单个条目转为 Java String。 */
    private static final class StringPool {
        final byte[] buf;
        final int baseOff;
        final int stringCount;
        final boolean isUtf8;
        final int offsetsBase;
        final int stringsBase;

        StringPool(byte[] buf, int off) {
            this.buf = buf;
            this.baseOff = off;
            int hdrSize = u16(buf, off + 2);
            this.stringCount = i32(buf, off + 8);
            int flags = i32(buf, off + 16);
            this.isUtf8 = (flags & FLAG_UTF8) != 0;
            this.offsetsBase = off + hdrSize;
            this.stringsBase = off + i32(buf, off + 20);
        }

        String get(int index) {
            if (index < 0 || index >= stringCount) return "";
            int strOff = i32(buf, offsetsBase + index * 4);
            int p = stringsBase + strOff;
            if (p < 0 || p >= buf.length) return "";
            if (isUtf8) {
                int c = buf[p++] & 0xff;
                if ((c & 0x80) != 0) p++;
                int bLen = buf[p++] & 0xff;
                if ((bLen & 0x80) != 0) {
                    bLen = ((bLen & 0x7f) << 8) | (buf[p++] & 0xff);
                }
                if (p + bLen > buf.length) bLen = Math.max(0, buf.length - p);
                return new String(buf, p, bLen, StandardCharsets.UTF_8);
            } else {
                int cLen = u16(buf, p);
                p += 2;
                if ((cLen & 0x8000) != 0) {
                    cLen = ((cLen & 0x7fff) << 16) | u16(buf, p);
                    p += 2;
                }
                int bLen = cLen * 2;
                if (p + bLen > buf.length) bLen = Math.max(0, buf.length - p);
                return new String(buf, p, bLen, StandardCharsets.UTF_16LE);
            }
        }
    }

    private static byte[] readRestOfChunk(InputStream is, byte[] hdr8, int totalSize) throws IOException {
        byte[] chunk = new byte[totalSize];
        System.arraycopy(hdr8, 0, chunk, 0, 8);
        readFully(is, chunk, 8, totalSize - 8);
        return chunk;
    }

    private static byte[] readAllBytes(InputStream is, int hint) throws IOException {
        int cap = Math.max(4096, hint);
        byte[] buf = new byte[cap];
        int len = 0;
        int n;
        while ((n = is.read(buf, len, buf.length - len)) != -1) {
            len += n;
            if (len == buf.length) {
                byte[] next = new byte[buf.length * 2];
                System.arraycopy(buf, 0, next, 0, len);
                buf = next;
            }
        }
        if (len == buf.length) return buf;
        byte[] exact = new byte[len];
        System.arraycopy(buf, 0, exact, 0, len);
        return exact;
    }

    private static boolean readFullyOrEof(InputStream is, byte[] buf, int off, int len) throws IOException {
        int total = 0;
        while (total < len) {
            int n = is.read(buf, off + total, len - total);
            if (n < 0) return false;
            total += n;
        }
        return true;
    }

    private static void readFully(InputStream is, byte[] buf, int off, int len) throws IOException {
        if (!readFullyOrEof(is, buf, off, len)) {
            throw new EOFException("Unexpected EOF in resources.arsc");
        }
    }

    private static void skipFully(InputStream is, long bytes) throws IOException {
        long rem = bytes;
        while (rem > 0) {
            long skipped = is.skip(rem);
            if (skipped > 0) {
                rem -= skipped;
            } else {
                if (is.read() < 0) {
                    throw new EOFException("Unexpected EOF while skipping resources.arsc");
                }
                rem--;
            }
        }
    }

    private static int u16(byte[] b, int off) {
        return (b[off] & 0xff) | ((b[off + 1] & 0xff) << 8);
    }

    private static int i32(byte[] b, int off) {
        return (b[off] & 0xff)
                | ((b[off + 1] & 0xff) << 8)
                | ((b[off + 2] & 0xff) << 16)
                | ((b[off + 3] & 0xff) << 24);
    }
}

package io.github.lochmint.gbzhvoice;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 纯 Java 轻量 DEX 字节码解析器（支持 DEX 035–041 与 multi-dex 逐片扫描）。
 * 提供二分字符串/类型查找、类定义/字段/方法解码与 Dalvik 指令级扫描。
 */
public final class DexScanner {

    public static final int ACC_STATIC = 0x0008;
    public static final int ACC_INTERFACE = 0x0200;
    public static final int ACC_ABSTRACT = 0x0400;
    public static final int NO_INDEX = -1;

    private static final int[] OP_WIDTH = {
            1, 1, 2, 3, 1, 2, 3, 1, 2, 3, 1, 1, 1, 1, 1, 1, // 00..0f
            1, 1, 1, 2, 3, 2, 2, 3, 5, 2, 2, 3, 2, 1, 1, 2, // 10..1f
            2, 1, 2, 2, 3, 3, 3, 1, 1, 2, 3, 3, 3, 2, 2, 2, // 20..2f
            2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 1, 1, // 30..3f
            1, 1, 1, 1, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, // 40..4f
            2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, // 50..5f
            2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 3, 3, // 60..6f
            3, 3, 3, 1, 3, 3, 3, 3, 3, 1, 1, 1, 1, 1, 1, 1, // 70..7f
            1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, // 80..8f
            2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, // 90..9f
            2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, // a0..af
            1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, // b0..bf
            1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, // c0..cf
            2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, // d0..df
            2, 2, 2, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, // e0..ef
            1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 4, 4, 3, 3, 2, 2  // f0..ff
    };

    public final String name;
    private final byte[] data;
    public final int stringCount;
    private final int stringOff;
    public final int typeCount;
    private final int typeOff;
    public final int protoCount;
    private final int protoOff;
    public final int fieldCount;
    private final int fieldOff;
    public final int methodCount;
    private final int methodOff;
    public final int classCount;
    private final int classOff;

    private final String[] stringCache;
    private final String[] protoCache;

    public DexScanner(String name, byte[] data) {
        if (data == null || data.length < 112
                || data[0] != 'd' || data[1] != 'e' || data[2] != 'x' || data[3] != '\n'
                || data[7] != 0) {
            throw new IllegalArgumentException("Invalid DEX header in " + name);
        }
        this.name = name;
        this.data = data;
        this.stringCount = i32(56);
        this.stringOff = i32(60);
        this.typeCount = i32(64);
        this.typeOff = i32(68);
        this.protoCount = i32(72);
        this.protoOff = i32(76);
        this.fieldCount = i32(80);
        this.fieldOff = i32(84);
        this.methodCount = i32(88);
        this.methodOff = i32(92);
        this.classCount = i32(96);
        this.classOff = i32(100);
        this.stringCache = new String[stringCount];
        this.protoCache = new String[protoCount];
    }

    public String getString(int idx) {
        if (idx < 0 || idx >= stringCount) return null;
        String s = stringCache[idx];
        if (s != null) return s;
        int off = i32(stringOff + idx * 4);
        int p = skipUleb128(off);
        int end = p;
        while (end < data.length && data[end] != 0) {
            end++;
        }
        s = new String(data, p, end - p, StandardCharsets.UTF_8);
        stringCache[idx] = s;
        return s;
    }

    public String getType(int typeIdx) {
        if (typeIdx < 0 || typeIdx >= typeCount) return null;
        int strIdx = i32(typeOff + typeIdx * 4);
        return getString(strIdx);
    }

    public int getTypeStringIdx(int typeIdx) {
        if (typeIdx < 0 || typeIdx >= typeCount) return -1;
        return i32(typeOff + typeIdx * 4);
    }

    public String getProto(int protoIdx) {
        if (protoIdx < 0 || protoIdx >= protoCount) return null;
        String cached = protoCache[protoIdx];
        if (cached != null) return cached;
        int off = protoOff + protoIdx * 12;
        int retTypeIdx = i32(off + 4);
        int paramsOff = i32(off + 8);
        StringBuilder sb = new StringBuilder();
        sb.append('(');
        if (paramsOff != 0) {
            int sz = i32(paramsOff);
            for (int i = 0; i < sz; i++) {
                int tid = u16(paramsOff + 4 + i * 2);
                sb.append(getType(tid));
            }
        }
        sb.append(')').append(getType(retTypeIdx));
        String res = sb.toString();
        protoCache[protoIdx] = res;
        return res;
    }

    public int getProtoParamCount(int protoIdx) {
        int paramsOff = i32(protoOff + protoIdx * 12 + 8);
        return paramsOff == 0 ? 0 : i32(paramsOff);
    }

    public String getProtoParamType(int protoIdx, int paramIndex) {
        int paramsOff = i32(protoOff + protoIdx * 12 + 8);
        if (paramsOff == 0) return null;
        int sz = i32(paramsOff);
        if (paramIndex < 0 || paramIndex >= sz) return null;
        return getType(u16(paramsOff + 4 + paramIndex * 2));
    }

    public String getProtoReturnType(int protoIdx) {
        int retTypeIdx = i32(protoOff + protoIdx * 12 + 4);
        return getType(retTypeIdx);
    }

    public int getMethodClassIdx(int methodIdx) {
        return u16(methodOff + methodIdx * 8);
    }

    public int getMethodProtoIdx(int methodIdx) {
        return u16(methodOff + methodIdx * 8 + 2);
    }

    public int getMethodNameIdx(int methodIdx) {
        return i32(methodOff + methodIdx * 8 + 4);
    }

    public String getMethodClass(int methodIdx) {
        return getType(getMethodClassIdx(methodIdx));
    }

    public String getMethodName(int methodIdx) {
        return getString(getMethodNameIdx(methodIdx));
    }

    public String getMethodProto(int methodIdx) {
        return getProto(getMethodProtoIdx(methodIdx));
    }

    public int getFieldClassIdx(int fieldIdx) {
        return u16(fieldOff + fieldIdx * 8);
    }

    public int getFieldTypeIdx(int fieldIdx) {
        return u16(fieldOff + fieldIdx * 8 + 2);
    }

    public int getFieldNameIdx(int fieldIdx) {
        return i32(fieldOff + fieldIdx * 8 + 4);
    }

    public String getFieldClass(int fieldIdx) {
        return getType(getFieldClassIdx(fieldIdx));
    }

    public String getFieldType(int fieldIdx) {
        return getType(getFieldTypeIdx(fieldIdx));
    }

    public String getFieldName(int fieldIdx) {
        return getString(getFieldNameIdx(fieldIdx));
    }

    /** 二分查找精确字符串索引（DEX 字符串池按 UTF-16 码元升序排列）。 */
    public int findStringIndex(String target) {
        int lo = 0;
        int hi = stringCount - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            String s = getString(mid);
            int cmp = s.compareTo(target);
            if (cmp == 0) return mid;
            if (cmp < 0) lo = mid + 1;
            else hi = mid - 1;
        }
        return -1;
    }

    /** 二分查找类型索引（DEX type_ids 按 descriptor_idx 升序排列）。 */
    public int findTypeIndex(String desc) {
        int sIdx = findStringIndex(desc);
        if (sIdx < 0) return -1;
        int lo = 0;
        int hi = typeCount - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            int tStr = i32(typeOff + mid * 4);
            if (tStr == sIdx) return mid;
            if (tStr < sIdx) lo = mid + 1;
            else hi = mid - 1;
        }
        return -1;
    }

    public int getClassDefTypeIdx(int i) {
        return i32(classOff + i * 32);
    }

    public int getClassDefAccess(int i) {
        return i32(classOff + i * 32 + 4);
    }

    public int getClassDefSuperIdx(int i) {
        return i32(classOff + i * 32 + 8);
    }

    public int getClassDefInterfacesOff(int i) {
        return i32(classOff + i * 32 + 12);
    }

    public int getClassDefDataOff(int i) {
        return i32(classOff + i * 32 + 24);
    }

    public int findClassDefByTypeIdx(int typeIdx) {
        if (typeIdx < 0) return -1;
        for (int i = 0; i < classCount; i++) {
            if (getClassDefTypeIdx(i) == typeIdx) {
                return i;
            }
        }
        return -1;
    }

    public List<String> getClassInterfaces(int classDefIndex) {
        int off = getClassDefInterfacesOff(classDefIndex);
        List<String> out = new ArrayList<>();
        if (off == 0) return out;
        int cnt = i32(off);
        for (int i = 0; i < cnt; i++) {
            String t = getType(u16(off + 4 + i * 2));
            if (t != null) out.add(t);
        }
        return out;
    }

    public static final class EncodedField {
        public final int fieldIdx;
        public final int accessFlags;

        EncodedField(int fieldIdx, int accessFlags) {
            this.fieldIdx = fieldIdx;
            this.accessFlags = accessFlags;
        }
    }

    public static final class EncodedMethod {
        public final int methodIdx;
        public final int accessFlags;
        public final int codeOff;

        EncodedMethod(int methodIdx, int accessFlags, int codeOff) {
            this.methodIdx = methodIdx;
            this.accessFlags = accessFlags;
            this.codeOff = codeOff;
        }
    }

    public static final class ClassData {
        public final List<EncodedField> staticFields;
        public final List<EncodedField> instanceFields;
        public final List<EncodedMethod> directMethods;
        public final List<EncodedMethod> virtualMethods;

        ClassData(List<EncodedField> sf, List<EncodedField> inf,
                  List<EncodedMethod> dm, List<EncodedMethod> vm) {
            this.staticFields = sf;
            this.instanceFields = inf;
            this.directMethods = dm;
            this.virtualMethods = vm;
        }

        public List<EncodedMethod> allMethods() {
            List<EncodedMethod> all = new ArrayList<>(directMethods.size() + virtualMethods.size());
            all.addAll(directMethods);
            all.addAll(virtualMethods);
            return all;
        }
    }

    public ClassData parseClassData(int classDataOff) {
        if (classDataOff == 0) {
            return new ClassData(new ArrayList<>(), new ArrayList<>(),
                    new ArrayList<>(), new ArrayList<>());
        }
        int[] p = {classDataOff};
        int sfCnt = readUleb128(p);
        int ifCnt = readUleb128(p);
        int dmCnt = readUleb128(p);
        int vmCnt = readUleb128(p);
        List<EncodedField> sfs = readFields(sfCnt, p);
        List<EncodedField> ifs = readFields(ifCnt, p);
        List<EncodedMethod> dms = readMethods(dmCnt, p);
        List<EncodedMethod> vms = readMethods(vmCnt, p);
        return new ClassData(sfs, ifs, dms, vms);
    }

    private List<EncodedField> readFields(int cnt, int[] p) {
        List<EncodedField> list = new ArrayList<>(cnt);
        int idx = 0;
        for (int i = 0; i < cnt; i++) {
            idx += readUleb128(p);
            int acc = readUleb128(p);
            list.add(new EncodedField(idx, acc));
        }
        return list;
    }

    private List<EncodedMethod> readMethods(int cnt, int[] p) {
        List<EncodedMethod> list = new ArrayList<>(cnt);
        int idx = 0;
        for (int i = 0; i < cnt; i++) {
            idx += readUleb128(p);
            int acc = readUleb128(p);
            int coff = readUleb128(p);
            list.add(new EncodedMethod(idx, acc, coff));
        }
        return list;
    }

    public interface InsnVisitor {
        void visit(int pc, int op, int unit0, int insnsOff, int insnsSize);
    }

    /** 检查方法字节码中是否出现指定字符串索引。 */
    public boolean methodHasString(int codeOff, int targetStrIdx) {
        if (codeOff == 0 || targetStrIdx < 0) return false;
        int insnsSize = i32(codeOff + 12);
        int base = codeOff + 16;
        int pc = 0;
        while (pc < insnsSize) {
            int w = u16(base + pc * 2);
            int op = w & 0xff;
            if (op == 0x1a) {
                if (u16(base + (pc + 1) * 2) == targetStrIdx) return true;
            } else if (op == 0x1b) {
                int s = u16(base + (pc + 1) * 2) | (u16(base + (pc + 2) * 2) << 16);
                if (s == targetStrIdx) return true;
            }
            pc += insnWidth(base, pc, w);
        }
        return false;
    }

    /** 检查方法字节码中是否包含指定整数常量（含 const/16、const 与 switch 键）。 */
    public boolean methodHasIntConst(int codeOff, int target) {
        if (codeOff == 0) return false;
        int insnsSize = i32(codeOff + 12);
        int base = codeOff + 16;
        int pc = 0;
        while (pc < insnsSize) {
            int w = u16(base + pc * 2);
            int op = w & 0xff;
            if (op == 0x13) {
                int v = (short) u16(base + (pc + 1) * 2);
                if (v == target) return true;
            } else if (op == 0x14) {
                int v = i32(base + (pc + 1) * 2);
                if (v == target) return true;
            } else if (op == 0x15) {
                int v = u16(base + (pc + 1) * 2) << 16;
                if (v == target) return true;
            } else if (op == 0x2b) {
                int tpc = pc + i32(base + (pc + 1) * 2);
                if (tpc >= 0 && tpc + 4 <= insnsSize && u16(base + tpc * 2) == 0x0100) {
                    int cnt = u16(base + (tpc + 1) * 2);
                    int first = i32(base + (tpc + 2) * 2);
                    if (target >= first && target < first + cnt) return true;
                }
            } else if (op == 0x2c) {
                int tpc = pc + i32(base + (pc + 1) * 2);
                if (tpc >= 0 && tpc + 2 <= insnsSize && u16(base + tpc * 2) == 0x0200) {
                    int cnt = u16(base + (tpc + 1) * 2);
                    for (int k = 0; k < cnt; k++) {
                        if (i32(base + (tpc + 2 + k * 2) * 2) == target) return true;
                    }
                }
            }
            pc += insnWidth(base, pc, w);
        }
        return false;
    }

    /** 收集方法字节码中所有 invoke-* 调用的 methodIdx。 */
    public List<Integer> getMethodInvokes(int codeOff) {
        List<Integer> out = new ArrayList<>();
        if (codeOff == 0) return out;
        int insnsSize = i32(codeOff + 12);
        int base = codeOff + 16;
        int pc = 0;
        while (pc < insnsSize) {
            int w = u16(base + pc * 2);
            int op = w & 0xff;
            if ((op >= 0x6e && op <= 0x72) || (op >= 0x74 && op <= 0x78)) {
                out.add(u16(base + (pc + 1) * 2));
            }
            pc += insnWidth(base, pc, w);
        }
        return out;
    }

    /** 收集方法字节码中所有字段读写（iget/iput/sget/sput）的 fieldIdx。 */
    public List<Integer> getMethodFields(int codeOff) {
        List<Integer> out = new ArrayList<>();
        if (codeOff == 0) return out;
        int insnsSize = i32(codeOff + 12);
        int base = codeOff + 16;
        int pc = 0;
        while (pc < insnsSize) {
            int w = u16(base + pc * 2);
            int op = w & 0xff;
            if (op >= 0x52 && op <= 0x6d) {
                out.add(u16(base + (pc + 1) * 2));
            }
            pc += insnWidth(base, pc, w);
        }
        return out;
    }

    /**
     * 在枚举类的 &lt;clinit&gt; 中定位初始化自 targetName 的静态枚举字段名
     * （例如 "PREEMPTIVE_WITH_SUPPRESSION" -&gt; "c"）。
     */
    public String findEnumFieldForName(int clinitCodeOff, int enumTypeIdx, int targetStrIdx) {
        if (clinitCodeOff == 0 || targetStrIdx < 0) return null;
        int insnsSize = i32(clinitCodeOff + 12);
        int base = clinitCodeOff + 16;
        int pc = 0;
        boolean matchedStr = false;
        while (pc < insnsSize) {
            int w = u16(base + pc * 2);
            int op = w & 0xff;
            if (op == 0x1a) {
                int s = u16(base + (pc + 1) * 2);
                matchedStr = (s == targetStrIdx);
            } else if (op == 0x1b) {
                int s = i32(base + (pc + 1) * 2);
                matchedStr = (s == targetStrIdx);
            } else if (op == 0x69 && matchedStr) { // sput-object
                int fidx = u16(base + (pc + 1) * 2);
                if (getFieldClassIdx(fidx) == enumTypeIdx && getFieldTypeIdx(fidx) == enumTypeIdx) {
                    return getFieldName(fidx);
                }
            }
            pc += insnWidth(base, pc, w);
        }
        return null;
    }

    /**
     * 在 AutoValue.Builder.build() 中查找某个属性名字符串（如 " label"）之前最近一次
     * and-int/lit8 (0xdd) 或 and-int/lit16 (0xd5) 的位掩码常量。
     */
    public int findAutoValueBitmaskBeforeString(int buildCodeOff, int targetStrIdx) {
        if (buildCodeOff == 0 || targetStrIdx < 0) return 0;
        int insnsSize = i32(buildCodeOff + 12);
        int base = buildCodeOff + 16;
        int pc = 0;
        int lastAndMask = 0;
        while (pc < insnsSize) {
            int w = u16(base + pc * 2);
            int op = w & 0xff;
            if (op == 0xdd) { // and-int/lit8 vAA, vBB, #+CC
                lastAndMask = (byte) (u16(base + (pc + 1) * 2) >>> 8);
            } else if (op == 0xd5) { // and-int/lit16 vA, vB, #+CCCC
                lastAndMask = (short) u16(base + (pc + 1) * 2);
            } else if (op == 0x1a) {
                if (u16(base + (pc + 1) * 2) == targetStrIdx) {
                    return lastAndMask;
                }
            } else if (op == 0x1b) {
                if (i32(base + (pc + 1) * 2) == targetStrIdx) {
                    return lastAndMask;
                }
            }
            pc += insnWidth(base, pc, w);
        }
        return 0;
    }

    /** 在 AutoValue.Builder 的 (I) setter 中提取 or-int/lit8 (0xde) 或 or-int/lit16 (0xd6) 的位掩码。 */
    public int findSetterOrBitmask(int setterCodeOff) {
        if (setterCodeOff == 0) return 0;
        int insnsSize = i32(setterCodeOff + 12);
        int base = setterCodeOff + 16;
        int pc = 0;
        while (pc < insnsSize) {
            int w = u16(base + pc * 2);
            int op = w & 0xff;
            if (op == 0xde) { // or-int/lit8
                return (byte) (u16(base + (pc + 1) * 2) >>> 8);
            } else if (op == 0xd6) { // or-int/lit16
                return (short) u16(base + (pc + 1) * 2);
            }
            pc += insnWidth(base, pc, w);
        }
        return 0;
    }

    /**
     * 在包含 packed-switch/sparse-switch 的方法中，定位 case targetCaseKey 的跳转分支，
     * 并收集该分支开头连续指令块内调用的 methodIdx 列表。
     */
    public List<Integer> findSwitchCaseCalls(int codeOff, int targetCaseKey) {
        List<Integer> calls = new ArrayList<>();
        if (codeOff == 0) return calls;
        int insnsSize = i32(codeOff + 12);
        int base = codeOff + 16;
        int pc = 0;
        int targetPc = -1;
        while (pc < insnsSize) {
            int w = u16(base + pc * 2);
            int op = w & 0xff;
            if (op == 0x2b) { // packed-switch
                int tpc = pc + i32(base + (pc + 1) * 2);
                if (tpc >= 0 && tpc + 4 <= insnsSize && u16(base + tpc * 2) == 0x0100) {
                    int cnt = u16(base + (tpc + 1) * 2);
                    int first = i32(base + (tpc + 2) * 2);
                    if (targetCaseKey >= first && targetCaseKey < first + cnt) {
                        int k = targetCaseKey - first;
                        targetPc = pc + i32(base + (tpc + 4 + k * 2) * 2);
                        break;
                    }
                }
            } else if (op == 0x2c) { // sparse-switch
                int tpc = pc + i32(base + (pc + 1) * 2);
                if (tpc >= 0 && tpc + 2 <= insnsSize && u16(base + tpc * 2) == 0x0200) {
                    int cnt = u16(base + (tpc + 1) * 2);
                    for (int k = 0; k < cnt; k++) {
                        if (i32(base + (tpc + 2 + k * 2) * 2) == targetCaseKey) {
                            targetPc = pc + i32(base + (tpc + 2 + cnt * 2 + k * 2) * 2);
                            break;
                        }
                    }
                    if (targetPc >= 0) break;
                }
            }
            pc += insnWidth(base, pc, w);
        }
        if (targetPc < 0 || targetPc >= insnsSize) {
            return calls;
        }
        int cur = targetPc;
        for (int step = 0; step < 32 && cur < insnsSize; step++) {
            int w = u16(base + cur * 2);
            int op = w & 0xff;
            if ((op >= 0x6e && op <= 0x72) || (op >= 0x74 && op <= 0x78)) {
                calls.add(u16(base + (cur + 1) * 2));
            }
            if (op == 0x0e || op == 0x0f || op == 0x10 || op == 0x11 || op == 0x27
                    || op == 0x28 || op == 0x29 || op == 0x2a) {
                break;
            }
            cur += insnWidth(base, cur, w);
        }
        return calls;
    }

    /** 将 DEX 描述符 "Lcom/foo/Bar;" 转为 Java 类名 "com.foo.Bar"。 */
    public static String descToClassName(String desc) {
        if (desc == null || desc.length() < 3 || desc.charAt(0) != 'L' || desc.charAt(desc.length() - 1) != ';') {
            return desc;
        }
        return desc.substring(1, desc.length() - 1).replace('/', '.');
    }

    private int insnWidth(int base, int pc, int w) {
        int op = w & 0xff;
        if (op == 0x00) {
            if (w == 0x0100) { // packed-switch-payload
                int sz = u16(base + (pc + 1) * 2);
                return 4 + sz * 2;
            } else if (w == 0x0200) { // sparse-switch-payload
                int sz = u16(base + (pc + 1) * 2);
                return 2 + sz * 4;
            } else if (w == 0x0300) { // fill-array-data-payload
                int elemWidth = u16(base + (pc + 1) * 2);
                int sz = i32(base + (pc + 2) * 2);
                return 4 + ((sz * elemWidth + 1) >>> 1);
            }
            return 1;
        }
        return OP_WIDTH[op];
    }

    private int skipUleb128(int off) {
        int p = off;
        while ((data[p++] & 0x80) != 0) {
            // continue
        }
        return p;
    }

    private int readUleb128(int[] pos) {
        int p = pos[0];
        int res = 0;
        int shift = 0;
        while (true) {
            int b = data[p++] & 0xff;
            res |= (b & 0x7f) << shift;
            if ((b & 0x80) == 0) break;
            shift += 7;
        }
        pos[0] = p;
        return res;
    }

    private int u16(int off) {
        return (data[off] & 0xff) | ((data[off + 1] & 0xff) << 8);
    }

    private int i32(int off) {
        return (data[off] & 0xff)
                | ((data[off + 1] & 0xff) << 8)
                | ((data[off + 2] & 0xff) << 16)
                | ((data[off + 3] & 0xff) << 24);
    }
}

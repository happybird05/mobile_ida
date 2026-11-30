// JNI bridge between Kotlin and Capstone.
//
// Kotlin side: com.mobileasm.disasm.NativeDisassembler / Instruction.

#include <jni.h>
#include <cxxabi.h>

#include <algorithm>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>
#include <vector>

#include <capstone/capstone.h>

namespace {

// Must match com.mobileasm.disasm.Arch ids.
enum ArchId : jint {
    ARCH_ARM = 0,
    ARCH_THUMB = 1,
    ARCH_ARM64 = 2,
    ARCH_X86 = 3,
    ARCH_X86_64 = 4,
    ARCH_MIPS32 = 5,
    ARCH_MIPS64 = 6,
    ARCH_PPC32 = 7,
    ARCH_PPC64 = 8,
    ARCH_RISCV32 = 9,
    ARCH_RISCV64 = 10,
};

constexpr jint SYNTAX_ATT = 1;

struct Row {
    uint64_t address;
    uint16_t size;
    uint8_t bytes[24];
    char mnemonic[CS_MNEMONIC_SIZE];
    char opStr[160];
};

bool resolveArch(jint id, bool bigEndian, cs_arch &arch, unsigned &mode) {
    mode = 0;
    switch (id) {
        case ARCH_ARM:     arch = CS_ARCH_ARM;   mode = CS_MODE_ARM; break;
        case ARCH_THUMB:   arch = CS_ARCH_ARM;   mode = CS_MODE_THUMB; break;
        case ARCH_ARM64:   arch = CS_ARCH_ARM64; mode = CS_MODE_ARM; break;
        case ARCH_X86:     arch = CS_ARCH_X86;   mode = CS_MODE_32; break;
        case ARCH_X86_64:  arch = CS_ARCH_X86;   mode = CS_MODE_64; break;
        case ARCH_MIPS32:  arch = CS_ARCH_MIPS;  mode = CS_MODE_MIPS32; break;
        case ARCH_MIPS64:  arch = CS_ARCH_MIPS;  mode = CS_MODE_MIPS64; break;
        case ARCH_PPC32:   arch = CS_ARCH_PPC;   mode = CS_MODE_32; break;
        case ARCH_PPC64:   arch = CS_ARCH_PPC;   mode = CS_MODE_64; break;
        case ARCH_RISCV32: arch = CS_ARCH_RISCV; mode = CS_MODE_RISCV32 | CS_MODE_RISCVC; break;
        case ARCH_RISCV64: arch = CS_ARCH_RISCV; mode = CS_MODE_RISCV64 | CS_MODE_RISCVC; break;
        default: return false;
    }
    // RISC-V has no big-endian variant in Capstone.
    if (bigEndian && arch != CS_ARCH_RISCV) {
        mode |= CS_MODE_BIG_ENDIAN;
    }
    return true;
}

void throwJava(JNIEnv *env, const char *cls, const char *msg) {
    jclass c = env->FindClass(cls);
    if (c != nullptr) {
        env->ThrowNew(c, msg);
        env->DeleteLocalRef(c);
    }
}

// NewStringUTF aborts under CheckJNI on malformed input; keep output 7-bit clean.
void sanitize(char *s) {
    for (; *s != '\0'; ++s) {
        if (static_cast<unsigned char>(*s) >= 0x80) *s = '?';
    }
}

void appendByteRow(std::vector<Row> &rows, uint64_t address, uint8_t value) {
    Row row{};
    row.address = address;
    row.size = 1;
    row.bytes[0] = value;
    std::snprintf(row.mnemonic, sizeof(row.mnemonic), ".byte");
    std::snprintf(row.opStr, sizeof(row.opStr), "0x%02x", value);
    rows.push_back(row);
}

}  // namespace

extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_mobileasm_disasm_NativeDisassembler_disassemble(
        JNIEnv *env, jobject /*thiz*/, jint archId, jboolean bigEndian, jint syntax,
        jbyteArray code, jlong address, jint maxCount) {
    cs_arch arch;
    unsigned mode;
    if (!resolveArch(archId, bigEndian == JNI_TRUE, arch, mode)) {
        throwJava(env, "java/lang/IllegalArgumentException", "Unsupported architecture id");
        return nullptr;
    }
    if (code == nullptr) {
        throwJava(env, "java/lang/NullPointerException", "code is null");
        return nullptr;
    }

    const jsize length = env->GetArrayLength(code);
    std::vector<uint8_t> buffer(static_cast<size_t>(length));
    if (length > 0) {
        env->GetByteArrayRegion(code, 0, length, reinterpret_cast<jbyte *>(buffer.data()));
    }

    const size_t limit = maxCount > 0 ? static_cast<size_t>(maxCount) : 0;
    std::vector<Row> rows;
    rows.reserve(std::min<size_t>(limit, 4096));

    if (limit > 0 && length > 0) {
        csh handle = 0;
        const cs_err err = cs_open(arch, static_cast<cs_mode>(mode), &handle);
        if (err != CS_ERR_OK) {
            throwJava(env, "java/lang/IllegalStateException", cs_strerror(err));
            return nullptr;
        }
        cs_option(handle, CS_OPT_DETAIL, CS_OPT_OFF);
        // Emit ".byte" for undecodable data instead of stopping.
        cs_option(handle, CS_OPT_SKIPDATA, CS_OPT_ON);
        if (syntax == SYNTAX_ATT && arch == CS_ARCH_X86) {
            cs_option(handle, CS_OPT_SYNTAX, CS_OPT_SYNTAX_ATT);
        }

        cs_insn *insn = cs_malloc(handle);
        if (insn == nullptr) {
            cs_close(&handle);
            throwJava(env, "java/lang/OutOfMemoryError", "cs_malloc failed");
            return nullptr;
        }

        const uint8_t *p = buffer.data();
        size_t remaining = buffer.size();
        uint64_t addr = static_cast<uint64_t>(address);

        while (rows.size() < limit && remaining > 0 &&
               cs_disasm_iter(handle, &p, &remaining, &addr, insn)) {
            Row row{};
            row.address = insn->address;
            row.size = insn->size;
            std::memcpy(row.bytes, insn->bytes, std::min<size_t>(insn->size, sizeof(row.bytes)));
            std::snprintf(row.mnemonic, sizeof(row.mnemonic), "%s", insn->mnemonic);
            std::snprintf(row.opStr, sizeof(row.opStr), "%s", insn->op_str);
            sanitize(row.mnemonic);
            sanitize(row.opStr);
            rows.push_back(row);
        }

        // Trailing bytes Capstone could not consume (e.g. a truncated final instruction).
        while (rows.size() < limit && remaining > 0) {
            appendByteRow(rows, addr, *p);
            ++p;
            --remaining;
            ++addr;
        }

        cs_free(insn, 1);
        cs_close(&handle);
    }

    jclass cls = env->FindClass("com/mobileasm/disasm/Instruction");
    if (cls == nullptr) return nullptr;  // NoClassDefFoundError already pending
    jmethodID ctor = env->GetMethodID(cls, "<init>", "(JI[BLjava/lang/String;Ljava/lang/String;)V");
    if (ctor == nullptr) {
        env->DeleteLocalRef(cls);
        return nullptr;
    }

    jobjectArray result = env->NewObjectArray(static_cast<jsize>(rows.size()), cls, nullptr);
    if (result != nullptr) {
        for (size_t i = 0; i < rows.size(); ++i) {
            const Row &row = rows[i];
            jbyteArray bytes = env->NewByteArray(row.size);
            jstring mnemonic = env->NewStringUTF(row.mnemonic);
            jstring operands = env->NewStringUTF(row.opStr);
            if (bytes == nullptr || mnemonic == nullptr || operands == nullptr) break;
            env->SetByteArrayRegion(bytes, 0, row.size, reinterpret_cast<const jbyte *>(row.bytes));
            jobject obj = env->NewObject(cls, ctor, static_cast<jlong>(row.address),
                                         static_cast<jint>(row.size), bytes, mnemonic, operands);
            if (obj == nullptr) break;
            env->SetObjectArrayElement(result, static_cast<jsize>(i), obj);
            // Keep the local reference table small for large pages.
            env->DeleteLocalRef(obj);
            env->DeleteLocalRef(bytes);
            env->DeleteLocalRef(mnemonic);
            env->DeleteLocalRef(operands);
        }
    }
    env->DeleteLocalRef(cls);
    return result;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_mobileasm_disasm_NativeDisassembler_capstoneVersion(JNIEnv *env, jobject /*thiz*/) {
    int major = 0;
    int minor = 0;
    cs_version(&major, &minor);
    char text[32];
    std::snprintf(text, sizeof(text), "%d.%d", major, minor);
    return env->NewStringUTF(text);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_mobileasm_disasm_NativeDisassembler_demangle(JNIEnv *env, jobject /*thiz*/, jstring symbol) {
    if (symbol == nullptr) return nullptr;
    const char *utf = env->GetStringUTFChars(symbol, nullptr);
    if (utf == nullptr) return nullptr;

    jstring out = nullptr;
    if (utf[0] == '_' && utf[1] == 'Z') {
        int status = 0;
        char *demangled = abi::__cxa_demangle(utf, nullptr, nullptr, &status);
        if (status == 0 && demangled != nullptr) {
            sanitize(demangled);
            out = env->NewStringUTF(demangled);
        }
        std::free(demangled);
    }
    env->ReleaseStringUTFChars(symbol, utf);
    return out;
}

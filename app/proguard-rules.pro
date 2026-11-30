# JNI constructs Instruction objects by constructor signature from native code.
-keep class com.mobileasm.disasm.Instruction {
    <init>(long, int, byte[], java.lang.String, java.lang.String);
}
-keep class com.mobileasm.disasm.NativeDisassembler {
    native <methods>;
}

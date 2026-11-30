package com.mobileasm.decomp

import com.mobileasm.disasm.Instruction
import com.mobileasm.elf.ElfFile
import com.mobileasm.elf.ElfParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * End-to-end decompiler tests on real gcc output.
 *
 * The fixtures in src/test/resources/decomp are `sample.c` compiled with -O0 and -O2, plus the
 * instruction streams Capstone produced for every function (see gen_fixtures.py).
 */
class DecompilerTest {

    private class Fixture(val elf: ElfFile, val functions: Map<String, List<Instruction>>) {
        fun resolver() = ArityResolver(elf) { region ->
            functions.values.firstOrNull { it.first().address == region.vaddr } ?: emptyList()
        }

        fun decompile(name: String): String {
            val insns = functions[name] ?: error("no function $name")
            return Decompiler.decompile(elf, name, insns, resolver()).code
        }

        /** Decompiled text without the address header comment. */
        fun body(name: String): String = decompile(name).lines().drop(1).joinToString("\n").trimEnd()
    }

    private fun load(name: String): Fixture {
        val bytes = javaClass.getResourceAsStream("/decomp/$name")!!.readBytes()
        val elf = ElfParser.parse(name, bytes)
        val asm = javaClass.getResourceAsStream("/decomp/$name.asm")!!.bufferedReader().readLines()
        val map = LinkedHashMap<String, MutableList<Instruction>>()
        var current: MutableList<Instruction>? = null
        for (line in asm) {
            if (line.startsWith("@@ ")) {
                current = ArrayList()
                map[line.split(' ')[1]] = current
            } else if (line.isNotBlank()) {
                val p = line.split('\t')
                val b = p[1].chunked(2).map { it.toInt(16).toByte() }.toByteArray()
                current!! += Instruction(p[0].toLong(16), b.size, b, p[2], p.getOrElse(3) { "" })
            }
        }
        return Fixture(elf, map)
    }

    private val o0 by lazy { load("sample_O0") }
    private val o2 by lazy { load("sample_O2") }

    @Test
    fun pltStubsAreResolvedToImportNames() {
        val names = o0.elf.pltNames.values
        assertTrue(names.toString(), "puts" in names)
        assertTrue(names.toString(), "printf" in names)
        assertTrue("strlen" in names)
        assertTrue("__printf_chk" in o2.elf.pltNames.values)
    }

    @Test
    fun countingLoopBecomesWhile() {
        assertEquals(
            """
            int32_t sum_to(int32_t edi)
            {
                int32_t local_1c, local_10, local_c;

                local_1c = edi;
                local_10 = 0;
                local_c = 1;
                while (local_c <= local_1c) {
                    local_10 += local_c;
                    local_c += 1;
                }
                return local_10;
            }
            """.trimIndent(),
            o0.body("sum_to"),
        )
    }

    @Test
    fun optimisedLoopBecomesDoWhileBehindAGuard() {
        val code = o2.body("sum_to")
        assertTrue(code, "if (edi <= 0) {" in code)
        assertTrue(code, "do {" in code)
        assertTrue(code, "} while (eax != edi);" in code)
        assertFalse(code, "goto" in code)
    }

    @Test
    fun ifChainsAndTemporariesAreFolded() {
        val code = o0.body("max3")
        assertTrue(code, "if (local_20 > local_c) {" in code)
        assertTrue(code, "local_c = local_20;" in code)
        assertTrue(code, "return local_c;" in code)
        assertFalse("eax" in code)
    }

    @Test
    fun recursiveCallUsesResolvedName() {
        val code = o0.body("fact")
        assertTrue(code, "eax = fact(local_c - 1) * local_c;" in code)
    }

    @Test
    fun divisionAndModulo() {
        val code = o0.body("divmod")
        assertTrue(code, "eax = local_c % local_10 + local_c / local_10;" in code)
        assertTrue(code, "eax = -1;" in code)
    }

    @Test
    fun voidFunctionHasNoReturnValue() {
        val code = o0.body("fill")
        assertTrue(code, code.startsWith("void fill("))
        assertTrue(code, "((int32_t *)local_20)[local_c] = " in code)
        assertFalse(code, "return" in code)
    }

    @Test
    fun stackProtectorIsHidden() {
        val code = o0.body("use_buf")
        assertFalse(code, "__stack_chk" in code)
        assertTrue(code, "strncpy(&local_38, local_40, 0x1f);" in code)
    }

    @Test
    fun denseSwitchBecomesSwitchStatement() {
        for (fixture in listOf(o0, o2)) {
            val code = fixture.body("name_of")
            assertTrue(code, "switch (" in code)
            assertTrue(code, "case 4:" in code)
            assertTrue(code, "\"three\"" in code)
            assertTrue(code, "default:" in code)
            assertFalse(code, "goto" in code)
        }
        val code = o0.body("dayval")
        assertTrue(code, "switch (local_c) {" in code)
        assertTrue(code, "case 0:\n    default:" in code.replace("        ", "    "))
        assertFalse(code, "goto" in code)
    }

    @Test
    fun switchInsideLoopKeepsLoopStructure() {
        val code = o0.body("vm_run")
        assertTrue(code, "while (local_c < local_24) {" in code)
        assertTrue(code, "switch (" in code)
        assertTrue(code, "local_c += 1;" in code)
        assertFalse(code, "goto" in code)
    }

    @Test
    fun callArgumentsComeFromCalleeArity() {
        val code = o2.body("main")
        assertTrue(code, "greet(((uint64_t *)rsi)[1]);" in code)
        assertTrue(code, "__printf_chk(1, \"%d %d %d\\n\", sum_to(0xa), fact(5), add(2, 3));" in code)
        assertTrue(code, "puts(\"usage: prog <name>\");" in code)
    }

    @Test
    fun mainKeepsIntReturnType() {
        assertTrue(o0.body("main").startsWith("int32_t main("))
        assertTrue(o2.body("main").startsWith("int32_t main("))
    }

    @Test
    fun everyFunctionDecompilesWithoutErrors() {
        for (fixture in listOf(o0, o2)) {
            for ((name, insns) in fixture.functions) {
                val result = Decompiler.decompile(fixture.elf, name, insns, fixture.resolver())
                assertNotNull(name, result.code)
                assertTrue("$name: ${result.code}", result.code.contains("$name(") && result.code.trimEnd().endsWith("}"))
            }
        }
    }
}

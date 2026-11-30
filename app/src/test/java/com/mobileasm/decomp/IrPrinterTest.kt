package com.mobileasm.decomp

import org.junit.Assert.assertEquals
import org.junit.Test

class IrPrinterTest {
    private val p = CPrinter()

    @Test
    fun precedenceAddsOnlyNeededParentheses() {
        val e = Bin("*", Bin("+", Var("a"), Var("b")), Var("c"))
        assertEquals("(a + b) * c", p.expr(e))
        assertEquals("a + b * c", p.expr(Bin("+", Var("a"), Bin("*", Var("b"), Var("c")))))
        assertEquals("a - (b - c)", p.expr(Bin("-", Var("a"), Bin("-", Var("b"), Var("c")))))
    }

    @Test
    fun negativeConstantAddendPrintsAsSubtraction() {
        assertEquals("x - 8", p.expr(Ex.add(Var("x"), Const(8L.unaryMinus() and -1L, 64))))
    }

    @Test
    fun compoundAssignmentsAndIncrements() {
        val x = Var("x")
        assertEquals("    x += y;\n", p.statements(listOf(Assign(x, Bin("+", x, Var("y"))))))
        assertEquals("    x += 1;\n", p.statements(listOf(Assign(x, Bin("+", x, Const(1, 32))))))
        assertEquals("    x -= 4;\n", p.statements(listOf(Assign(x, Bin("+", x, Const(-4L, 64))))))
        assertEquals("    x = y;\n", p.statements(listOf(Assign(x, Var("y")))))
    }

    @Test
    fun dereferencesAndArrays() {
        assertEquals("*(uint32_t *)rax", p.expr(Deref("uint32_t", Var("rax"))))
        assertEquals("*(uint32_t *)(rax + 3)", p.expr(Deref("uint32_t", Ex.add(Var("rax"), Const(3, 64)))))
        assertEquals("((uint64_t *)rsi)[1]", p.expr(Deref("uint64_t", Ex.add(Var("rsi"), Const(8, 64)))))
        assertEquals(
            "((int32_t *)rdi)[rax]",
            p.expr(Deref("int32_t", Ex.add(Var("rdi"), Ex.mul(Var("rax"), Const(4, 64))))),
        )
    }

    @Test
    fun constantsAndStrings() {
        assertEquals("7", p.expr(Const(7, 32)))
        assertEquals("0x10", p.expr(Const(16, 32)))
        assertEquals("-1", p.expr(Const(0xffffffffL, 32)))
        assertEquals("\"a\\nb\\\"c\"", p.expr(Str("a\nb\"c")))
    }

    @Test
    fun negationFoldsIntoComparisons() {
        assertEquals(Bin(">=", Var("a"), Var("b")), Ex.not(Bin("<", Var("a"), Var("b"))))
        assertEquals(Bin("!=", Var("a"), Const(0, 32)), Ex.not(Bin("==", Var("a"), Const(0, 32))))
        assertEquals(Var("c"), Ex.not(Un("!", Var("c"))))
    }

    @Test
    fun elseIfChainsArePrintedFlat() {
        val s = If(
            Bin("<", Var("a"), Const(0, 32)), listOf(Return(Const(1, 32))),
            listOf(If(Bin("==", Var("a"), Const(0, 32)), listOf(Return(Const(2, 32))), listOf(Return(Const(3, 32))))),
        )
        assertEquals(
            "    if (a < 0) {\n        return 1;\n    } else if (a == 0) {\n        return 2;\n    } else {\n        return 3;\n    }\n",
            p.statements(listOf(s)),
        )
    }
}

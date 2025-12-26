import kotlin.math.min

object OPERATORS {
    val OPCODES: Map<String, Int> = mapOf(
        "NOPE"  to 0x00,
        "HALT"  to 0x01,   // остановка программы
        "PUSH0" to 0x02,   // положить 0 в стек
        "PUSH1" to 0x03,   // положить 1 в стек
        "ADD"   to 0x04,   // сложение двух верхних элементов стека
        "SUB"   to 0x05,   // вычитание
        "MUL"   to 0x06,   // умножение
        "DUP"   to 0x07,   // дублировать верхний элемент стека
        "SWAP"  to 0x08,   // поменять местами два верхних элемента
        "POP"   to 0x09,   // убрать верхний элемент стека
        "NEXT"  to 0x0A,   // считать следующий элемент из памяти данных
        "SETIP" to 0x0B,   // установить IP
        "JZ"    to 0x0C,   // переход, если ноль (1 байт смещения со знаком)
        "JMP"   to 0x0D,   // безусловный переход (1 байт смещения со знаком)
        "LT"    to 0x0E,   // сравнение "меньше"
        "OUT"   to 0x0F,   // вывод значения
        "PUSH"  to 0x10,   // пуш произвольного числа (1 байт imm со знаком)
        "LOAD"  to 0x11,   // загрузка произвольных данных: addr на стеке -> push(data[addr])
        "STORE" to 0x12,   // сохранить: addr и val на стеке -> data[addr] = val
    )

    fun toSignedByte(n: Int): Int {
        if (n !in -128..127) {
            throw IllegalArgumentException("Смещение перехода вне диапазона (-128..127): $n")
        }
        return n and 0xFF
    }

    fun byteToSignedInt(b: Int): Int {
        val x = b and 0xFF
        return if (x >= 128) x - 256 else x
    }
}

// -----------------------------
// Assembler
// -----------------------------
class Assembler {
    private val labels: MutableMap<String, Int> = mutableMapOf()
    private var code: MutableList<Int> = mutableListOf()

    private fun clean(line: String): String {
        var s = line
        val cut1 = s.indexOf(';').takeIf { it >= 0 }
        val cut2 = s.indexOf('#').takeIf { it >= 0 }
        val cut = listOfNotNull(cut1, cut2).minOrNull()
        if (cut != null) s = s.substring(0, cut)
        return s.trim()
    }

    fun assemble(src: String): List<Int> {
        val lines = src.lineSequence().map { clean(it) }.toList()

        // Pass 1: collect labels and compute addresses
        labels.clear()
        var pc = 0
        for (line in lines) {
            if (line.isBlank()) continue
            if (line.endsWith(":")) {
                val label = line.dropLast(1).trim()
                if (label.isEmpty()) throw IllegalArgumentException("Пустая метка")
                if (labels.containsKey(label)) throw IllegalArgumentException("Дублирование метки: $label")
                labels[label] = pc
                continue
            }
            val parts = line.split(Regex("\\s+"))
            val mnem = parts[0].uppercase()

            if (mnem == "PUSH") pc += 2
            if (mnem in setOf("JZ", "JMP")) pc += 2
            else {
                if (!OPERATORS.OPCODES.containsKey(mnem)) throw IllegalArgumentException("Неизвестная мнемоника $mnem")
                pc += 1
            }
        }

        // Pass 2: emit machine code
        code = mutableListOf()
        pc = 0
        for (line in lines) {
            if (line.isBlank() || line.endsWith(":")) continue
            val parts = line.split(Regex("\\s+"))
            val mnem = parts[0].uppercase()

            when {
                mnem in setOf("JZ", "JMP") -> {
                    if (parts.size != 2) throw IllegalArgumentException("$mnem требует указания метки")
                    val target = parts[1]
                    val targetPc = labels[target] ?: throw IllegalArgumentException("Неизвестная метка: $target")
                    val nextPc = pc + 2
                    val off = targetPc - nextPc
                    code.add(OPERATORS.OPCODES.getValue(mnem))
                    code.add(OPERATORS.toSignedByte(off))
                    pc += 2
                }

                mnem == "PUSH" -> {
                    if (parts.size != 2) throw IllegalArgumentException("PUSH требует аргумент")
                    val imm = parts[1].toInt()
                    if (imm !in -128..127) throw IllegalArgumentException("Число вне диапазона байта")
                    code.add(OPERATORS.OPCODES.getValue("PUSH"))
                    code.add(imm and 0xFF)
                    pc += 2
                }

                else -> {
                    code.add(OPERATORS.OPCODES.getValue(mnem))
                    pc += 1
                }
            }
        }

        return code.toList()
    }
}

// -----------------------------
// CPU
// -----------------------------
data class CPUState(
    var pc: Int = 0,                 // счётчик команд
    var ip: Int = 0,                 // указатель данных
    var acc: Int = 0,                // аккумулятор
    val stack: MutableList<Int> = mutableListOf() // стек
)

class MiniCPU(
    code: List<Int>,
    data: List<Int>,
    private val trace: Boolean = true
) {
    private val codeMem: MutableList<Int> = code.toMutableList() // память инструкций (байты)
    private val dataMem: MutableList<Int> = data.toMutableList() // память данных (целые числа)
    val state: CPUState = CPUState()
    var cycles: Int = 0
        private set

    private fun push(v: Int) {
        state.stack.add(v)
    }

    private fun pop(): Int {
        if (state.stack.isEmpty()) throw RuntimeException("Переполнение стека (stack underflow)")
        return state.stack.removeAt(state.stack.lastIndex)
    }

    private fun fetch(): Int {
        if (state.pc < 0 || state.pc >= codeMem.size) {
            throw RuntimeException("PC вышел за границы кода: ${state.pc}")
        }
        val opcode = codeMem[state.pc] and 0xFF
        state.pc += 1
        return opcode
    }

    fun step(): Boolean {
        val pcBefore = state.pc
        val opcode = fetch()

        fun dbg(extra: String = "") {
            if (trace) {
                println(
                    "PC=${pcBefore.toString(16).uppercase().padStart(2, '0')} " +
                            "OP=${opcode.toString(16).uppercase().padStart(2, '0')} $extra | " +
                            "IP=${state.ip} ACC=${state.acc} STACK=${state.stack}"
                )
            }
        }

        when (opcode) {
            OPERATORS.OPCODES.getValue("NOPE") -> dbg("NOPE")

            OPERATORS.OPCODES.getValue("HALT") -> {
                dbg("HALT")
                return false
            }

            OPERATORS.OPCODES.getValue("PUSH0") -> { push(0); dbg("PUSH0") }
            OPERATORS.OPCODES.getValue("PUSH1") -> { push(1); dbg("PUSH1") }

            OPERATORS.OPCODES.getValue("ADD") -> {
                val b = pop(); val a = pop()
                push(a + b); dbg("ADD -> ${a + b}")
            }

            OPERATORS.OPCODES.getValue("SUB") -> {
                val b = pop(); val a = pop()
                push(a - b); dbg("SUB -> ${a - b}")
            }

            OPERATORS.OPCODES.getValue("MUL") -> {
                val b = pop(); val a = pop()
                push(a * b); dbg("MUL -> ${a * b}")
            }

            OPERATORS.OPCODES.getValue("DUP") -> {
                val v = pop()
                push(v); push(v)
                dbg("DUP $v")
            }

            OPERATORS.OPCODES.getValue("SWAP") -> {
                val b = pop(); val a = pop()
                push(b); push(a)
                dbg("SWAP")
            }

            OPERATORS.OPCODES.getValue("POP") -> {
                pop()
                dbg("POP")
            }

            OPERATORS.OPCODES.getValue("NEXT") -> {
                if (state.ip !in 0 until dataMem.size) throw RuntimeException("IP вне диапазона данных: ${state.ip}")
                val v = dataMem[state.ip]
                state.ip += 1
                push(v)
                dbg("NEXT -> push $v")
            }

            OPERATORS.OPCODES.getValue("SETIP") -> {
                val v = pop()
                if (v !in 0..dataMem.size) throw RuntimeException("SETIP в неверный индекс $v")
                state.ip = v
                dbg("SETIP $v")
            }

            OPERATORS.OPCODES.getValue("JZ") -> {
                val off = OPERATORS.byteToSignedInt(fetch())
                val cond = pop()
                if (cond == 0) {
                    state.pc += off
                    dbg("JZ выполнен, смещение=$off")
                } else {
                    dbg("JZ не выполнен, смещение=$off")
                }
            }

            OPERATORS.OPCODES.getValue("JMP") -> {
                val off = OPERATORS.byteToSignedInt(fetch())
                state.pc += off
                dbg("JMP смещение=$off")
            }

            OPERATORS.OPCODES.getValue("LT") -> {
                val b = pop(); val a = pop()
                val r = if (a < b) 1 else 0
                push(r)
                dbg("LT -> $r")
            }

            OPERATORS.OPCODES.getValue("OUT") -> {
                val v = pop()
                state.acc = v
                dbg("OUT $v")
                println("[IO] OUT = $v")
            }

            OPERATORS.OPCODES.getValue("LOAD") -> {
                val addr = pop()
                if (addr !in 0 until dataMem.size) throw RuntimeException("LOAD: wrong address($addr)")
                val v = dataMem[addr]
                push(v)
                dbg("LOAD addr=$addr -> $v")
            }

            OPERATORS.OPCODES.getValue("PUSH") -> {
                val imm = OPERATORS.byteToSignedInt(fetch())
                push(imm)
                dbg("PUSH $imm")
            }

            OPERATORS.OPCODES.getValue("STORE") -> {
                val valToStore = pop()
                val addr = pop()
                if (addr !in 0 until dataMem.size) throw RuntimeException("STORE: wrong address($addr)")
                dataMem[addr] = valToStore
                dbg("STORE addr=$addr <- $valToStore")
            }

            else -> throw RuntimeException("Неизвестный код операции 0x${opcode.toString(16)} по адресу PC $pcBefore")
        }

        cycles += 1
        return true
    }

    fun run(): CPUState {
        while (step()) { /* keep running */ }
        return state
    }
}

// -----------------------------
// Demo program (same structure as Python)
// -----------------------------
const val DEMO_ASM: String = """
PUSH0
SETIP

NEXT       ; получить N — количество элементов
PUSH0      ; sum = 0
SWAP       ; привести стек к виду [sum, N]

loop:
DUP
JZ end     ; если N == 0 → переход к метке end

; x = NEXT, sum = sum + x
SWAP       ; -> [N, sum]
NEXT       ; -> [N, sum, x]
ADD        ; -> [N, sum+x]

; N = N - 1
SWAP        ; переставить -> [sum+x, N]
PUSH1
SUB         ; уменьшить N на 1 -> [sum+x, N-1]  (инвариант [sum, N])
JMP loop    ; перейти к началу цикла

end:
POP         ; удалить N из стека
OUT         ; вывести сумму
HALT        ; остановка программы
"""

fun expectedDemoSum(data: List<Int>): Int {
    if (data.isEmpty()) return 0
    val n = data[0]
    if (n <= 0) return 0

    val endExclusive = min(1 + n, data.size)
    var sum = 0
    for (i in 1..< endExclusive) {
        sum += data[i]
    }
    return sum
}



fun assembleAndRunDemo(array: List<Int>, trace: Boolean = true, program: String = DEMO_ASM): Pair<List<Int>, CPUState> {
    val data = array.toList()

    val expected = expectedDemoSum(data)
    println("Input dataMem: $data")
    println("Expected result (DEMO_ASM sum): $expected")
    println()
    val asm = Assembler()
    val code = asm.assemble(program)
    val cpu = MiniCPU(code, data, trace = trace)
    val finalState = cpu.run()
    val actual = finalState.acc
    println()
    println("Actual result: $actual")
    println("Match: ${actual == expected}")
    return code to finalState
}

fun main() {
    val (program, state) = assembleAndRunDemo(
        array = listOf(4, -5, 5, -5, 5),
        trace = true,
        program = DEMO_ASM
    )

    println("\n--- Machine code (hex) ---")
    println(program.joinToString(" ") { (it and 0xFF).toString(16).uppercase().padStart(2, '0') })

    println("\n--- Final CPU state ---")
    println(state)
}

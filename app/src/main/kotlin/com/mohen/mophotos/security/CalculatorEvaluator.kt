package com.mohen.mophotos.security

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

object CalculatorEvaluator {

    sealed interface EvalResult {
        data class Value(val formatted: String) : EvalResult
        data object DivideByZero : EvalResult
        data object Invalid : EvalResult
    }

    fun isOperator(ch: Char): Boolean = ch == '+' || ch == '−' || ch == '-' || ch == '×' || ch == '*' || ch == '÷' || ch == '/'

    /**
     * 计算标准四则运算与百分号表达式（使用 BigDecimal 消除浮点误差，如 0.1 + 0.2 = 0.3）。
     */
    fun evaluate(rawExpr: String): EvalResult {
        val cleaned = rawExpr
            .replace(" ", "")
            .replace('−', '-')
            .replace('×', '*')
            .replace('÷', '/')
            .trimEnd('+', '-', '*', '/')

        if (cleaned.isEmpty()) return EvalResult.Invalid

        val values = ArrayDeque<BigDecimal>()
        val ops = ArrayDeque<Char>()
        var i = 0

        fun applyTopOp(): EvalResult? {
            if (ops.isEmpty() || values.size < 2) return EvalResult.Invalid
            val op = ops.removeLast()
            val right = values.removeLast()
            val left = values.removeLast()
            val res = when (op) {
                '+' -> left.add(right, MathContext.DECIMAL64)
                '-' -> left.subtract(right, MathContext.DECIMAL64)
                '*' -> left.multiply(right, MathContext.DECIMAL64)
                '/' -> {
                    if (right.compareTo(BigDecimal.ZERO) == 0) {
                        return EvalResult.DivideByZero
                    }
                    left.divide(right, 12, RoundingMode.HALF_UP)
                }
                else -> return EvalResult.Invalid
            }
            values.addLast(res)
            return null
        }

        fun precedence(op: Char): Int = when (op) {
            '+', '-' -> 1
            '*', '/' -> 2
            else -> 0
        }

        while (i < cleaned.length) {
            val ch = cleaned[i]
            val isUnarySign = (ch == '-' || ch == '+') && (i == 0 || isOperator(cleaned[i - 1]))
            if (ch.isDigit() || ch == '.' || isUnarySign) {
                val start = i
                if (isUnarySign) i++
                var dotCount = 0
                var digitCount = 0
                while (i < cleaned.length && (cleaned[i].isDigit() || cleaned[i] == '.')) {
                    if (cleaned[i] == '.') dotCount++ else digitCount++
                    i++
                }
                if (dotCount > 1 || digitCount == 0) return EvalResult.Invalid
                var num = cleaned.substring(start, i).toBigDecimalOrNull() ?: return EvalResult.Invalid
                while (i < cleaned.length && cleaned[i] == '%') {
                    num = num.divide(BigDecimal(100), 12, RoundingMode.HALF_UP)
                    i++
                }
                values.addLast(num)
            } else if (isOperator(ch)) {
                while (ops.isNotEmpty() && precedence(ops.last()) >= precedence(ch)) {
                    val err = applyTopOp()
                    if (err != null) return err
                }
                ops.addLast(ch)
                i++
            } else {
                return EvalResult.Invalid
            }
        }

        while (ops.isNotEmpty()) {
            val err = applyTopOp()
            if (err != null) return err
        }

        val finalVal = values.singleOrNull() ?: return EvalResult.Invalid
        return EvalResult.Value(formatBigDecimal(finalVal))
    }

    fun formatBigDecimal(value: BigDecimal): String {
        val normalized = if (value.compareTo(BigDecimal.ZERO) == 0) {
            BigDecimal.ZERO
        } else {
            value.round(MathContext(12, RoundingMode.HALF_UP)).stripTrailingZeros()
        }
        val plain = normalized.toPlainString()
        return if (plain.replace("-", "").replace(".", "").length > 14) {
            normalized.toString()
        } else {
            plain
        }
    }
}

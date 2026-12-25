package com.mohen.mophotos

import com.mohen.mophotos.security.CalculatorEvaluator
import org.junit.Assert.assertEquals
import org.junit.Test

class CalculatorEvaluatorTest {

    @Test
    fun avoidsFloatingPointArtifacts() {
        assertEquals(
            CalculatorEvaluator.EvalResult.Value("0.3"),
            CalculatorEvaluator.evaluate("0.1+0.2")
        )
    }

    @Test
    fun respectsOperatorPrecedenceAndPercentages() {
        assertEquals(
            CalculatorEvaluator.EvalResult.Value("80"),
            CalculatorEvaluator.evaluate("12+34×2")
        )
        assertEquals(
            CalculatorEvaluator.EvalResult.Value("30"),
            CalculatorEvaluator.evaluate("200×15%")
        )
        assertEquals(
            CalculatorEvaluator.EvalResult.Value("-5"),
            CalculatorEvaluator.evaluate("−10+5")
        )
    }

    @Test
    fun handlesDivideByZeroGracefully() {
        assertEquals(
            CalculatorEvaluator.EvalResult.DivideByZero,
            CalculatorEvaluator.evaluate("99÷0")
        )
    }

    @Test
    fun supportsEulerConstantAndImplicitMultiplication() {
        assertEquals(
            CalculatorEvaluator.EvalResult.Value("2.71828182846"),
            CalculatorEvaluator.evaluate("e")
        )
        assertEquals(
            CalculatorEvaluator.EvalResult.Value("5.43656365692"),
            CalculatorEvaluator.evaluate("2e")
        )
        assertEquals(
            CalculatorEvaluator.EvalResult.Value("3.71828182846"),
            CalculatorEvaluator.evaluate("1+e")
        )
    }
}

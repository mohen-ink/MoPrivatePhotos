package com.mohen.mophotos.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mohen.mophotos.security.CalculatorEvaluator

private val CalcAccentOrange = Color(0xFFFF7A00)

@Composable
fun CalculatorDecoyOverlay(
    secretPin: String,
    onSecretPinMatched: () -> Unit,
    onExitApp: () -> Unit
) {
    BackHandler {
        onExitApp()
    }

    var expression by remember { mutableStateOf("") }
    var historyLine by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var justEvaluated by remember { mutableStateOf(false) }

    val livePreview by remember {
        derivedStateOf {
            if (justEvaluated || expression.isEmpty()) {
                ""
            } else {
                val showPreview = expression.contains('e') ||
                    expression.drop(1).any { CalculatorEvaluator.isOperator(it) || it == '%' }
                if (!showPreview) {
                    ""
                } else {
                    when (val res = CalculatorEvaluator.evaluate(expression)) {
                        is CalculatorEvaluator.EvalResult.Value -> res.formatted
                        else -> ""
                    }
                }
            }
        }
    }

    fun appendDigit(digit: String) {
        errorMessage = null
        if (justEvaluated) {
            historyLine = ""
            expression = digit
            justEvaluated = false
            return
        }
        val currentSegment = expression.takeLastWhile { !CalculatorEvaluator.isOperator(it) }
        if (currentSegment == "0") {
            expression = if (digit == "0") {
                expression
            } else {
                expression.dropLast(1) + digit
            }
            return
        }
        if (currentSegment.endsWith("%") || currentSegment.endsWith("e")) {
            expression += "×$digit"
            return
        }
        if (currentSegment.replace(".", "").length >= 15) return
        expression += digit
    }

    fun appendConstantE() {
        errorMessage = null
        if (justEvaluated) {
            historyLine = ""
            expression = "e"
            justEvaluated = false
            return
        }
        expression += "e"
    }

    fun appendDecimal() {
        errorMessage = null
        if (justEvaluated) {
            historyLine = ""
            expression = "0."
            justEvaluated = false
            return
        }
        val currentSegment = expression.takeLastWhile { !CalculatorEvaluator.isOperator(it) }
        if (currentSegment.endsWith("e") || currentSegment.endsWith("%")) {
            expression += "×0."
            return
        }
        if (currentSegment.contains('.')) return
        expression += if (currentSegment.isEmpty()) "0." else "."
    }

    fun appendOperator(op: Char) {
        errorMessage = null
        if (expression.isEmpty()) {
            if (op == '−') {
                expression = "−"
            }
            return
        }
        justEvaluated = false
        val last = expression.last()
        if (CalculatorEvaluator.isOperator(last)) {
            if (expression.length == 1 && last == '−') return
            expression = expression.dropLast(1) + op
        } else {
            expression += op
        }
    }

    fun appendPercent() {
        errorMessage = null
        if (expression.isEmpty()) return
        val last = expression.last()
        if (last.isDigit() || last == 'e') {
            justEvaluated = false
            expression += "%"
        }
    }

    fun handleBackspace() {
        errorMessage = null
        if (justEvaluated) {
            justEvaluated = false
        }
        if (expression.isNotEmpty()) {
            expression = expression.dropLast(1)
        }
    }

    fun handleClear() {
        expression = ""
        historyLine = ""
        errorMessage = null
        justEvaluated = false
    }

    fun handleEquals() {
        errorMessage = null
        if (secretPin.isNotBlank() && expression == secretPin) {
            expression = ""
            historyLine = ""
            justEvaluated = false
            onSecretPinMatched()
            return
        }
        if (expression.isEmpty()) return
        when (val res = CalculatorEvaluator.evaluate(expression)) {
            is CalculatorEvaluator.EvalResult.Value -> {
                historyLine = expression
                expression = res.formatted
                justEvaluated = true
            }

            CalculatorEvaluator.EvalResult.DivideByZero -> {
                errorMessage = "不能除以 0"
                justEvaluated = true
            }

            CalculatorEvaluator.EvalResult.Invalid -> Unit
        }
    }

    Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = Modifier.fillMaxSize()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            // 上半部分：算式与计算结果显示区
            Column(
                verticalArrangement = Arrangement.Bottom,
                horizontalAlignment = Alignment.End,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(0.40f)
                    .padding(horizontal = 12.dp, vertical = 16.dp)
            ) {
                if (historyLine.isNotEmpty()) {
                    Text(
                        text = historyLine,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.End,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                }

                val mainDisplay = errorMessage ?: expression.ifEmpty { "0" }
                val mainFontSize = when {
                    mainDisplay.length > 14 -> 32.sp
                    mainDisplay.length > 10 -> 40.sp
                    else -> 50.sp
                }
                Text(
                    text = mainDisplay,
                    fontSize = mainFontSize,
                    lineHeight = (mainFontSize.value + 6f).sp,
                    fontWeight = FontWeight.Medium,
                    color = if (errorMessage != null) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onBackground
                    },
                    textAlign = TextAlign.End,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = if (livePreview.isNotEmpty()) "= $livePreview" else " ",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // 下半部分：5x4 标准计算器键盘
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(0.60f)
                    .padding(bottom = 8.dp)
            ) {
                val funcContainer = MaterialTheme.colorScheme.secondaryContainer
                val funcContent = MaterialTheme.colorScheme.onSecondaryContainer
                val numContainer = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f)
                val numContent = MaterialTheme.colorScheme.onSurface

                // 第 1 行：AC / ⌫ / % / ÷
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    CalcKeyButton(
                        label = if (expression.isEmpty() && historyLine.isEmpty()) "AC" else "C",
                        containerColor = funcContainer,
                        contentColor = CalcAccentOrange,
                        onClick = ::handleClear,
                        modifier = Modifier.weight(1f)
                    )
                    CalcKeyButton(
                        icon = Icons.AutoMirrored.Outlined.Backspace,
                        contentDescription = "退格",
                        containerColor = funcContainer,
                        contentColor = funcContent,
                        onClick = ::handleBackspace,
                        modifier = Modifier.weight(1f)
                    )
                    CalcKeyButton(
                        label = "%",
                        containerColor = funcContainer,
                        contentColor = funcContent,
                        onClick = ::appendPercent,
                        modifier = Modifier.weight(1f)
                    )
                    CalcKeyButton(
                        label = "÷",
                        containerColor = funcContainer,
                        contentColor = CalcAccentOrange,
                        fontSizeSp = 28,
                        onClick = { appendOperator('÷') },
                        modifier = Modifier.weight(1f)
                    )
                }

                // 第 2 行：7 / 8 / 9 / ×
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    CalcKeyButton("7", numContainer, numContent, onClick = { appendDigit("7") }, modifier = Modifier.weight(1f))
                    CalcKeyButton("8", numContainer, numContent, onClick = { appendDigit("8") }, modifier = Modifier.weight(1f))
                    CalcKeyButton("9", numContainer, numContent, onClick = { appendDigit("9") }, modifier = Modifier.weight(1f))
                    CalcKeyButton("×", funcContainer, CalcAccentOrange, fontSizeSp = 28, onClick = { appendOperator('×') }, modifier = Modifier.weight(1f))
                }

                // 第 3 行：4 / 5 / 6 / −
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    CalcKeyButton("4", numContainer, numContent, onClick = { appendDigit("4") }, modifier = Modifier.weight(1f))
                    CalcKeyButton("5", numContainer, numContent, onClick = { appendDigit("5") }, modifier = Modifier.weight(1f))
                    CalcKeyButton("6", numContainer, numContent, onClick = { appendDigit("6") }, modifier = Modifier.weight(1f))
                    CalcKeyButton("−", funcContainer, CalcAccentOrange, fontSizeSp = 28, onClick = { appendOperator('−') }, modifier = Modifier.weight(1f))
                }

                // 第 4 行：1 / 2 / 3 / +
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    CalcKeyButton("1", numContainer, numContent, onClick = { appendDigit("1") }, modifier = Modifier.weight(1f))
                    CalcKeyButton("2", numContainer, numContent, onClick = { appendDigit("2") }, modifier = Modifier.weight(1f))
                    CalcKeyButton("3", numContainer, numContent, onClick = { appendDigit("3") }, modifier = Modifier.weight(1f))
                    CalcKeyButton("+", funcContainer, CalcAccentOrange, fontSizeSp = 28, onClick = { appendOperator('+') }, modifier = Modifier.weight(1f))
                }

                // 第 5 行：e / 0 / . / =
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    CalcKeyButton("e", numContainer, numContent, onClick = ::appendConstantE, modifier = Modifier.weight(1f))
                    CalcKeyButton("0", numContainer, numContent, onClick = { appendDigit("0") }, modifier = Modifier.weight(1f))
                    CalcKeyButton(".", numContainer, numContent, fontSizeSp = 28, onClick = ::appendDecimal, modifier = Modifier.weight(1f))
                    CalcKeyButton("=", CalcAccentOrange, Color.White, fontSizeSp = 30, onClick = ::handleEquals, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun CalcKeyButton(
    label: String? = null,
    containerColor: Color,
    contentColor: Color,
    fontSizeSp: Int = 24,
    icon: ImageVector? = null,
    contentDescription: String? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Button(
        onClick = onClick,
        shape = RoundedCornerShape(22.dp),
        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = containerColor,
            contentColor = contentColor
        ),
        elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp),
        modifier = modifier.fillMaxSize()
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = contentDescription
                )
            } else if (label != null) {
                Text(
                    text = label,
                    fontSize = fontSizeSp.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
fun CalculatorPinSetupDialog(
    isModifyingExisting: Boolean,
    initialPin: String,
    onConfirmPin: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var pinInput by remember { mutableStateOf(initialPin) }
    var showDigits by remember { mutableStateOf(true) }
    val isValid = pinInput.length in 4..12 && pinInput.all { it.isDigit() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(if (isModifyingExisting) "修改计算器解锁密码" else "设置计算器解锁密码")
        },
        text = {
            Column {
                Text(
                    text = "桌面将显示为「计算器」，输入该数字并按 = 进入相册。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(14.dp))
                OutlinedTextField(
                    value = pinInput,
                    onValueChange = { next ->
                        val digitsOnly = next.filter { it.isDigit() }.take(12)
                        pinInput = digitsOnly
                    },
                    label = { Text("4～12 位纯数字密码") },
                    singleLine = true,
                    visualTransformation = if (showDigits) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    trailingIcon = {
                        IconButton(onClick = { showDigits = !showDigits }) {
                            Icon(
                                imageVector = if (showDigits) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = if (showDigits) "隐藏数字" else "显示数字"
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = isValid,
                onClick = { onConfirmPin(pinInput) }
            ) {
                Text(if (isModifyingExisting) "保存" else "开启伪装")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}

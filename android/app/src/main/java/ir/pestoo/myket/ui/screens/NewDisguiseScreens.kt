package ir.pestoo.myket.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.pestoo.myket.ui.LocalStrings
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

// ------------------------------------------------------------- countdown

/**
 * Countdown disguise: a plain timer that counts down from the chosen minute.
 * The way out is the same triple tap on the time as the other covers, then the
 * secret code.
 */
@Composable
fun CountdownScreen(secretCode: String, onReveal: () -> Unit) {
    val strings = LocalStrings.current
    var remainingMs by remember { mutableLongStateOf(5 * 60_000L) }
    var running by remember { mutableStateOf(false) }
    var showSecret by remember { mutableStateOf(false) }
    var finished by remember { mutableStateOf(false) }

    LaunchedEffect(running) {
        if (!running) return@LaunchedEffect
        val endsAt = System.currentTimeMillis() + remainingMs
        while (running && remainingMs > 0L) {
            remainingMs = (endsAt - System.currentTimeMillis()).coerceAtLeast(0L)
            kotlinx.coroutines.delay(100)
        }
        if (remainingMs <= 0L) {
            running = false
            finished = true
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (finished) {
            Text(
                text = strings.countdownDone,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .secretTap {
                        finished = false
                        remainingMs = 5 * 60_000L
                        showSecret = true
                    }
                    .padding(8.dp),
            )
            Spacer(Modifier.height(12.dp))
        }
        Text(
            text = formatCountdown(remainingMs),
            fontSize = 64.sp,
            fontWeight = FontWeight.Light,
            style = androidx.compose.ui.text.TextStyle(textDirection = TextDirection.Ltr),
            modifier = Modifier
                .secretTap { showSecret = true }
                .padding(vertical = 8.dp),
        )
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(1, 5, 10, 25).forEach { minutes ->
                CountdownPreset(
                    label = "$minutes",
                    selected = remainingMs == minutes * 60_000L && !running,
                    onClick = {
                        if (!running) {
                            remainingMs = minutes * 60_000L
                            finished = false
                        }
                    },
                )
            }
        }
        Spacer(Modifier.height(20.dp))
        Row(
            modifier = Modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            androidx.compose.material3.Button(
                onClick = { if (remainingMs > 0L) running = !running },
                modifier = Modifier.weight(1f),
            ) {
                Text(if (running) strings.countdownStop else strings.countdownStart)
            }
            androidx.compose.material3.OutlinedButton(
                onClick = {
                    running = false
                    finished = false
                    remainingMs = 5 * 60_000L
                },
                modifier = Modifier.weight(1f),
            ) {
                Text(strings.countdownReset)
            }
        }
    }

    if (showSecret) {
        SecretCodeDialog(
            secretCode = secretCode,
            onDismiss = { showSecret = false },
            onCorrect = {
                showSecret = false
                onReveal()
            },
        )
    }
}

@Composable
private fun CountdownPreset(label: String, selected: Boolean, onClick: () -> Unit) {
    val color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant
    val content = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    Box(
        modifier = Modifier
            .size(46.dp)
            .clip(CircleShape)
            .background(color)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = content, style = MaterialTheme.typography.bodyMedium)
    }
}

internal fun formatCountdown(millis: Long): String {
    val totalSeconds = (millis + 999L) / 1000L
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return String.format(Locale.US, "%02d:%02d", minutes, seconds)
}

// ----------------------------------------------------------------- dialer

/**
 * Dialer disguise: a small keypad with a call button that does not actually
 * place a call (no CALL_PHONE permission, and no telephony link is opened).
 * Triple-tapping the typed number opens the secret code dialog.
 */
@Composable
fun DialerScreen(secretCode: String, onReveal: () -> Unit) {
    val strings = LocalStrings.current
    var number by remember { mutableStateOf("") }
    var showSecret by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .widthIn(max = 420.dp)
            .padding(horizontal = 20.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = if (number.isEmpty()) strings.dialerHint else number,
            fontSize = if (number.isEmpty()) 20.sp else 32.sp,
            fontWeight = FontWeight.Light,
            color = if (number.isEmpty()) {
                MaterialTheme.colorScheme.onSurfaceVariant
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            style = androidx.compose.ui.text.TextStyle(textDirection = TextDirection.Ltr),
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp)
                .secretTap { showSecret = true }
                .padding(6.dp),
        )
        Spacer(Modifier.height(12.dp))

        val keys = listOf(
            listOf("1", "2", "3"),
            listOf("4", "5", "6"),
            listOf("7", "8", "9"),
            listOf("*", "0", "#"),
        )
        // Fixed left-to-right dial pad: the app is RTL, so without this the
        // rows came out mirrored (3 2 1).
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.ui.platform.LocalLayoutDirection provides
                androidx.compose.ui.unit.LayoutDirection.Ltr,
        ) {
            Column {
                keys.forEach { line ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                    ) {
                        line.forEach { key ->
                            DialKey(label = key) {
                                if (number.length < 20) number += key
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            Box(
                modifier = Modifier
                    .size(58.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary)
                    .clickable { number = number.dropLast(1) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = strings.dialerDelete,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            }
            Box(
                modifier = Modifier
                    .size(58.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                Text("📞", fontSize = 22.sp)
            }
        }
    }

    if (showSecret) {
        SecretCodeDialog(
            secretCode = secretCode,
            onDismiss = { showSecret = false },
            onCorrect = {
                showSecret = false
                onReveal()
            },
        )
    }
}

@Composable
private fun DialKey(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(66.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = 25.sp,
            fontWeight = FontWeight.Medium,
            style = androidx.compose.ui.text.TextStyle(textDirection = TextDirection.Ltr),
        )
    }
}

// ------------------------------------------------------- scientific calculator

/**
 * Scientific calculator disguise. Keeps the same secret-code-to-lock gesture
 * as the simple calculator: type the code and press "=".
 */
@Composable
fun ScientificCalculatorScreen(secretCode: String, onReveal: () -> Unit) {
    val strings = LocalStrings.current
    var display by remember { mutableStateOf("0") }
    var expression by remember { mutableStateOf("") }
    var justEvaluated by remember { mutableStateOf(false) }

    fun fmt(value: Double): String {
        if (value.isNaN() || value.isInfinite()) return "Error"
        val rounded = Math.round(value * 1e10) / 1e10
        if (rounded == floor(rounded) && abs(rounded) < 1e12) {
            return rounded.toLong().toString()
        }
        return String.format(Locale.US, "%.10f", rounded).trimEnd('0').trimEnd('.')
    }

    fun currentValue(): Double = display.toDoubleOrNull() ?: 0.0

    fun pushDigit(char: Char) {
        if (justEvaluated) {
            display = char.toString()
            expression = ""
            justEvaluated = false
            return
        }
        display = when {
            display == "0" -> char.toString()
            display == "Error" -> char.toString()
            display.length >= 14 -> display
            else -> display + char
        }
    }

    fun appendSymbol(symbol: String) {
        if (display == "Error") return
        if (justEvaluated) {
            expression = ""
            justEvaluated = false
        }
        val base = if (display.isEmpty()) expression else expression + display
        expression = if (base.isEmpty()) {
            if (symbol == "-" || symbol == "+") symbol else "0$symbol"
        } else {
            base + symbol
        }
        display = ""
    }

    fun unary(kind: String) {
        val value = currentValue()
        val result = when (kind) {
            "sin" -> sin(Math.toRadians(value))
            "cos" -> cos(Math.toRadians(value))
            "tan" -> tan(Math.toRadians(value))
            "log" -> if (value <= 0.0) Double.NaN else ln(value) / ln(10.0)
            "sqrt" -> if (value < 0.0) Double.NaN else sqrt(value)
            else -> value
        }
        display = fmt(result)
        justEvaluated = true
    }

    fun equals() {
        val raw = expression + display
        if (raw.isEmpty()) return
        val evaluated = evaluateExpression(raw)
        display = if (evaluated == null) "Error" else fmt(evaluated)
        expression = ""
        justEvaluated = true
    }

    fun reset() {
        display = "0"
        expression = ""
        justEvaluated = false
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .widthIn(max = 430.dp)
            .padding(horizontal = 12.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.Bottom,
    ) {
        Text(
            text = expression,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .padding(end = 6.dp),
        )
        Text(
            text = display.ifEmpty { "0" },
            fontSize = 46.sp,
            fontWeight = FontWeight.Light,
            textAlign = TextAlign.End,
            style = androidx.compose.ui.text.TextStyle(textDirection = TextDirection.Ltr),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 10.dp, end = 6.dp),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf("sin", "cos", "tan", "log").forEach { label ->
                SciKey(label, Modifier.weight(1f)) { unary(label) }
            }
        }
        Spacer(Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SciKey("√", Modifier.weight(1f)) { unary("sqrt") }
            SciKey("π", Modifier.weight(1f)) {
                display = fmt(Math.PI)
                justEvaluated = true
            }
            SciKey("xʸ", Modifier.weight(1f)) { appendSymbol("^") }
            SciKey("÷", Modifier.weight(1f)) { appendSymbol("/") }
        }
        Spacer(Modifier.height(8.dp))

        val rows = listOf(
            listOf("7", "8", "9", "×"),
            listOf("4", "5", "6", "-"),
            listOf("1", "2", "3", "+"),
        )
        rows.forEach { line ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                line.forEach { label ->
                    when (label) {
                        "×" -> SciKey(label, Modifier.weight(1f)) { appendSymbol("*") }
                        "-" -> SciKey(label, Modifier.weight(1f)) { appendSymbol("-") }
                        "+" -> SciKey(label, Modifier.weight(1f)) { appendSymbol("+") }
                        else -> SciKey(label, Modifier.weight(1f)) { pushDigit(label[0]) }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SciKey("AC", Modifier.weight(1f)) { reset() }
            SciKey("0", Modifier.weight(1f)) { pushDigit('0') }
            SciKey(".", Modifier.weight(1f)) {
                if (!justEvaluated && !display.contains('.')) {
                    display = if (display.isEmpty() || display == "Error") "0." else "$display."
                }
            }
            SciKey("=", Modifier.weight(1f), primary = true) { equals() }
        }
    }

    // Typing the secret code and evaluating it is the way to the lock screen.
    LaunchedEffect(justEvaluated) {
        if (justEvaluated && ir.pestoo.myket.data.normalizeDigitsToAscii(display) == ir.pestoo.myket.data.normalizeDigitsToAscii(secretCode)) onReveal()
    }
}

@Composable
private fun SciKey(
    label: String,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    onClick: () -> Unit,
) {
    val isOperator = label in setOf("÷", "×", "-", "+", "xʸ", "=")
    val isFunction = label in setOf("sin", "cos", "tan", "log", "√", "π", "AC")
    val container = when {
        primary || label == "=" -> MaterialTheme.colorScheme.primary
        isOperator -> MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
        isFunction -> MaterialTheme.colorScheme.surfaceVariant
        else -> MaterialTheme.colorScheme.surface
    }
    val content = when {
        primary || label == "=" -> MaterialTheme.colorScheme.onPrimary
        isOperator -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurface
    }
    Box(
        modifier = modifier
            .height(52.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(container)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = if (label.length > 1) 16.sp else 21.sp,
            fontWeight = FontWeight.Medium,
            color = content,
            style = androidx.compose.ui.text.TextStyle(textDirection = TextDirection.Ltr),
        )
    }
}

/**
 * Evaluates a flat expression with + - * / ^ and precedence. Returns null when
 * the text cannot be parsed so the caller can show "Error". Internal so the
 * arithmetic can be unit-tested on the JVM.
 */
internal fun evaluateExpression(raw: String): Double? {
    val cleaned = raw.replace("×", "*").replace("÷", "/")
    if (cleaned.isBlank()) return null
    val tokens = ArrayList<Double>()
    val ops = ArrayList<Char>()
    var i = 0
    var expectNumber = true
    while (i < cleaned.length) {
        val c = cleaned[i]
        when {
            c.isDigit() || c == '.' -> {
                var j = i
                while (j < cleaned.length && (cleaned[j].isDigit() || cleaned[j] == '.')) j++
                val value = cleaned.substring(i, j).toDoubleOrNull() ?: return null
                tokens += value
                expectNumber = false
                i = j
            }
            c in "+-*/^" -> {
                if (expectNumber && c == '-') {
                    var j = i + 1
                    while (j < cleaned.length && (cleaned[j].isDigit() || cleaned[j] == '.')) j++
                    val value = cleaned.substring(i + 1, j).toDoubleOrNull() ?: return null
                    tokens += -value
                    expectNumber = false
                    i = j
                    continue
                }
                if (expectNumber) return null
                while (ops.isNotEmpty()) {
                    val top = ops.last()
                    if (precedence(top) > precedence(c) || (c != '^' && precedence(top) == precedence(c))) {
                        if (tokens.size < 2) return null
                        val b = tokens.removeAt(tokens.lastIndex)
                        val a = tokens.removeAt(tokens.lastIndex)
                        tokens += applyOp(a, top, b) ?: return null
                        ops.removeAt(ops.lastIndex)
                    } else {
                        break
                    }
                }
                ops += c
                expectNumber = true
                i++
            }
            c.isWhitespace() -> i++
            else -> return null
        }
    }
    if (expectNumber) return null
    while (ops.isNotEmpty()) {
        val top = ops.removeAt(ops.lastIndex)
        if (tokens.size < 2) return null
        val b = tokens.removeAt(tokens.lastIndex)
        val a = tokens.removeAt(tokens.lastIndex)
        tokens += applyOp(a, top, b) ?: return null
    }
    return tokens.singleOrNull()
}

private fun precedence(op: Char): Int = when (op) {
    '+', '-' -> 1
    '*', '/' -> 2
    '^' -> 3
    else -> 0
}

private fun applyOp(a: Double, op: Char, b: Double): Double? = when (op) {
    '+' -> a + b
    '-' -> a - b
    '*' -> a * b
    '/' -> if (b == 0.0) null else a / b
    '^' -> a.pow(b)
    else -> null
}

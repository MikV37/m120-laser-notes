package com.example.m120

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/** Одна строка истории: формула = результат. */
data class CalcItem(val expr: String, val result: Double)

/** История калькулятора в SharedPreferences. */
class CalcHistoryStore(context: Context) {
    private val prefs = context.getSharedPreferences("calc", Context.MODE_PRIVATE)

    fun load(): List<CalcItem> = try {
        val arr = JSONArray(prefs.getString("h", "[]"))
        (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            CalcItem(o.getString("e"), o.getDouble("r"))
        }
    } catch (e: Exception) { emptyList() }

    fun save(items: List<CalcItem>) {
        val arr = JSONArray()
        items.take(50).forEach { arr.put(JSONObject().put("e", it.expr).put("r", it.result)) }
        prefs.edit().putString("h", arr.toString()).apply()
    }
}

/** Разбор выражения: + − × ÷ ( ) и десятичные числа. */
private class ExprParser(private val s: String) {
    private var pos = 0
    private fun peek() = if (pos < s.length) s[pos] else '\u0000'

    fun parse(): Double? {
        val v = expr() ?: return null
        return if (pos == s.length && v.isFinite()) v else null
    }

    private fun number(): Double? {
        val start = pos
        while (peek().isDigit() || peek() == '.') pos++
        return s.substring(start, pos).toDoubleOrNull()
    }

    private fun factor(): Double? {
        if (peek() == '-') { pos++; return factor()?.let { -it } }
        if (peek() == '(') {
            pos++
            val v = expr()
            if (peek() != ')') return null
            pos++
            return v
        }
        return number()
    }

    private fun term(): Double? {
        var v = factor() ?: return null
        while (peek() == '*' || peek() == '/') {
            val op = s[pos++]
            val r = factor() ?: return null
            if (op == '/' && r == 0.0) return null
            v = if (op == '*') v * r else v / r
        }
        return v
    }

    private fun expr(): Double? {
        var v = term() ?: return null
        while (peek() == '+' || peek() == '-') {
            val op = s[pos++]
            val r = term() ?: return null
            v = if (op == '+') v + r else v - r
        }
        return v
    }
}

/** Возвращает null, если формула неполная или с ошибкой. */
fun evalExpr(src: String): Double? {
    val s = src.replace('×', '*').replace('÷', '/').replace('−', '-').replace(',', '.')
        .replace(" ", "")
    if (s.isEmpty()) return null
    return ExprParser(s).parse()
}

private fun fmtNum(v: Double): String =
    if (v == Math.rint(v) && abs(v) < 1e9) "%.0f".format(v)
    else "%.3f".format(v).trimEnd('0').trimEnd('.', ',')

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalcScreen(
    entries: List<Entry>,                       // журнал для вставки чисел
    history: CalcHistoryStore,
    onSaveEntry: (value: Double, kind: Int, label: String) -> Unit,
    onClose: () -> Unit
) {
    var expr by remember { mutableStateOf("") }
    val items = remember { mutableStateListOf<CalcItem>().apply { addAll(history.load()) } }
    var unitKind by remember { mutableIntStateOf(0) }    // единица для записи в журнал
    var tab by remember { mutableIntStateOf(0) }         // 0 замеры, 1 история
    val live = evalExpr(expr)

    fun put(t: String) { expr += t }
    fun putNumber(v: Double) {
        val last = expr.lastOrNull()
        if (last != null && (last.isDigit() || last == '.' || last == ')')) expr += "×"
        expr += fmtNum(v)
    }
    fun equals() {
        val r = evalExpr(expr) ?: return
        items.add(0, CalcItem(expr, r))
        history.save(items.toList())
        expr = fmtNum(r)
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Калькулятор") },
            navigationIcon = { TextButton(onClick = onClose) { Text("← Назад") } },
            actions = {
                if (tab == 1) TextButton(onClick = { items.clear(); history.save(emptyList()) }) {
                    Text("Очистить")
                }
            }
        )
    }) { pad ->
        Column(Modifier.padding(pad).padding(horizontal = 12.dp).fillMaxSize()) {
            // --- табло ---
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text(
                        expr.ifEmpty { "0" },
                        fontSize = 32.sp,
                        fontFamily = FontFamily.Monospace,
                        textAlign = TextAlign.End,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        if (live != null) "= ${fmtNum(live)}" else if (expr.isEmpty()) " " else "…",
                        fontSize = 26.sp,
                        color = MaterialTheme.colorScheme.primary,
                        textAlign = TextAlign.End,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // --- единица + запись в журнал ---
            Row(
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SingleChoiceSegmentedButtonRow(Modifier.weight(1.2f)) {
                    listOf("м", "м²", "м³").forEachIndexed { i, u ->
                        SegmentedButton(
                            selected = unitKind == i,
                            onClick = { unitKind = i },
                            shape = SegmentedButtonDefaults.itemShape(i, 3)
                        ) { Text(u, fontSize = 16.sp) }
                    }
                }
                Button(
                    enabled = live != null,
                    onClick = { live?.let { onSaveEntry(it, unitKind, expr) } },
                    modifier = Modifier.weight(1f).height(44.dp)
                ) { Text("В журнал", fontSize = 16.sp) }
            }

            // --- вкладки: замеры / история ---
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf("Замеры", "История").forEachIndexed { i, t ->
                    SegmentedButton(
                        selected = tab == i,
                        onClick = { tab = i },
                        shape = SegmentedButtonDefaults.itemShape(i, 2)
                    ) { Text(t) }
                }
            }
            LazyColumn(Modifier.fillMaxWidth().weight(1f).padding(vertical = 4.dp)) {
                if (tab == 0) {
                    items(entries.filter { it.meters > 0 }) { e ->
                        Row(
                            Modifier.fillMaxWidth().clickable { putNumber(e.meters) }.padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(e.display(), fontSize = 18.sp, modifier = Modifier.weight(1f))
                            if (e.label.isNotBlank())
                                Text(e.label, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                        }
                    }
                } else {
                    items(items) { h ->
                        Row(
                            Modifier.fillMaxWidth().clickable { putNumber(h.result) }.padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(h.expr, style = MaterialTheme.typography.bodyMedium, maxLines = 1,
                                modifier = Modifier.weight(1f))
                            Text("= ${fmtNum(h.result)}", fontSize = 18.sp, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }

            // --- клавиатура во всю ширину ---
            val keys = listOf(
                listOf("C", "(", ")", "÷"),
                listOf("7", "8", "9", "×"),
                listOf("4", "5", "6", "−"),
                listOf("1", "2", "3", "+"),
                listOf("0", ".", "←", "=")
            )
            Column(
                Modifier.fillMaxWidth().padding(bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                keys.forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.forEach { k ->
                            val accent = k in listOf("=", "÷", "×", "−", "+", "C")
                            val mod = Modifier.weight(1f).height(60.dp)
                            val shape = RoundedCornerShape(14.dp)
                            val onClick = {
                                when (k) {
                                    "C" -> expr = ""
                                    "←" -> expr = expr.dropLast(1)
                                    "=" -> equals()
                                    else -> put(k)
                                }
                            }
                            if (accent) Button(
                                onClick = onClick, modifier = mod, shape = shape,
                                contentPadding = PaddingValues(0.dp)
                            ) { Text(k, fontSize = 26.sp) }
                            else FilledTonalButton(
                                onClick = onClick, modifier = mod, shape = shape,
                                contentPadding = PaddingValues(0.dp)
                            ) { Text(k, fontSize = 26.sp) }
                        }
                    }
                }
            }
        }
    }
}